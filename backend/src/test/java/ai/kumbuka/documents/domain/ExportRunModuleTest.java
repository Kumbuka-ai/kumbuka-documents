/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import ai.kumbuka.documents.repository.AttachmentRepository;
import ai.kumbuka.documents.repository.DocumentRepository;
import ai.kumbuka.documents.repository.ExportJobRepository;
import ai.kumbuka.documents.repository.MachineFieldRepository;
import ai.kumbuka.documents.repository.SectionRepository;
import ai.kumbuka.documents.repository.TagAttachmentRepository;
import ai.kumbuka.documents.tenancy.TenantContext;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * The steps of the run of an export job (REA-0001 S13) against a mocked
 * store: no step reads or writes a table where the tenant bound on the thread
 * is not the tenant of the job, and each fails loudly instead; each
 * conditional change of the job answers whether it found the job in the state
 * it expects, a change that finds no row answering false; a document gone
 * since its page was read is no unit; and a page of sections whose tags are
 * read section by section asks the writer before every section.
 */
class ExportRunModuleTest {

    private static final UUID TENANT = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final UUID OTHER_TENANT = UUID.fromString("00000000-0000-4000-8000-000000000002");
    private static final UUID SCOPE_ID = UUID.fromString("00000000-0000-4000-8000-000000000010");
    private static final UUID JOB = UUID.fromString("0b1c2d3e-4f50-4617-8899-aabbccddeeff");
    private static final Instant NOW = Instant.parse("2026-12-24T12:00:00Z");
    private static final ExportJobView QUEUED = new ExportJobView(JOB, SCOPE_ID, "queued", Optional.empty(),
        "probe-writer", NOW, Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty());
    private static final ExportHead HEAD = new ExportHead(UUID.fromString("00000000-0000-4000-8000-0000000000d1"),
        "default", "a", NOW);

    private final ExportJobRepository jobs = mock(ExportJobRepository.class);
    private final DocumentRepository documents = mock(DocumentRepository.class);
    private final SectionRepository sections = mock(SectionRepository.class);
    private final TagAttachmentRepository tags = mock(TagAttachmentRepository.class);
    private final MachineFieldRepository machineFields = mock(MachineFieldRepository.class);
    private final TenantContext tenants = mock(TenantContext.class);
    private final ExportRun run = new ExportRun(jobs, documents, sections, tags, machineFields,
        mock(AttachmentRepository.class), CommunityFieldValues.of(), tenants);

    @Test
    void no_step_reads_without_the_tenant_of_the_job_bound_and_each_fails_loudly() {
        when(tenants.current()).thenReturn(OTHER_TENANT);

        List<Runnable> steps = List.of(() -> run.job(TENANT, JOB), () -> run.begin(TENANT, QUEUED, NOW),
            () -> run.finish(TENANT, QUEUED, "0".repeat(64), NOW),
            () -> run.fail(TENANT, QUEUED, "running", ExportFailure.UNEXPECTED_FAILURE, NOW),
            () -> run.page(TENANT, QUEUED, Optional.empty()), () -> unit(mock(ExportUnitWriter.class)));
        for (Runnable step : steps) {
            assertThatThrownBy(step::run).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("tenant of the export job");
        }
        verifyNoInteractions(jobs, documents, sections, tags, machineFields);
    }

    @Test
    void each_conditional_change_answers_whether_it_found_the_job_in_the_state_it_expects() {
        when(tenants.current()).thenReturn(TENANT);
        when(jobs.begin(SCOPE_ID, JOB, NOW)).thenReturn(false);
        when(jobs.finish(SCOPE_ID, JOB, "0".repeat(64), NOW)).thenReturn(false);
        when(jobs.fail(SCOPE_ID, JOB, "running", "DEADLINE_EXCEEDED", NOW)).thenReturn(false);
        when(jobs.fail(SCOPE_ID, JOB, "queued", "UNEXPECTED_FAILURE", NOW)).thenReturn(true);

        assertThat(run.begin(TENANT, QUEUED, NOW)).as("a begin that finds no waiting job").isFalse();
        assertThat(run.finish(TENANT, QUEUED, "0".repeat(64), NOW)).as("a finish that finds no running job").isFalse();
        assertThat(run.fail(TENANT, QUEUED, "running", ExportFailure.DEADLINE_EXCEEDED, NOW))
            .as("a failure that finds no running job").isFalse();
        assertThat(run.fail(TENANT, QUEUED, "queued", ExportFailure.UNEXPECTED_FAILURE, NOW))
            .as("a failure that finds the waiting job").isTrue();
    }

    @Test
    void a_document_gone_since_its_page_was_read_is_no_unit_and_nothing_more_of_it_is_read() {
        when(tenants.current()).thenReturn(TENANT);
        when(documents.shareById(SCOPE_ID, HEAD.id())).thenReturn(Optional.empty());

        ExportUnitWriter writer = mock(ExportUnitWriter.class);
        assertThat(unit(writer)).isEqualTo(ExportRun.UnitOutcome.GONE);
        verify(sections, never()).pageOfDocument(any(), any(), anyLong(), anyInt());
        verifyNoInteractions(tags, machineFields, writer);
    }

    @Test
    void a_writer_that_stops_the_unit_before_a_page_of_sections_stops_its_reading() throws IOException {
        when(tenants.current()).thenReturn(TENANT);
        Document document = new Document(HEAD.id(), SCOPE_ID, new DocumentDraft("default", "a", "t", "p", "en"),
            new Stamp("probe-writer", NOW));
        when(documents.shareById(SCOPE_ID, HEAD.id())).thenReturn(Optional.of(document));
        ExportUnitWriter writer = mock(ExportUnitWriter.class);
        when(writer.begin(anyString(), anyString(), anyMap())).thenReturn(true);
        when(writer.proceed()).thenReturn(false);

        assertThat(unit(writer)).isEqualTo(ExportRun.UnitOutcome.STOPPED);
        verify(sections, never()).pageOfDocument(any(), any(), anyLong(), anyInt());
        verify(writer, never()).end();
    }

    @Test
    void an_end_the_writer_refuses_stops_the_unit() throws IOException {
        ExportUnitWriter writer = writerThroughOneSection();
        when(writer.end()).thenReturn(false);

        assertThat(unit(writer)).isEqualTo(ExportRun.UnitOutcome.STOPPED);
        verify(writer, times(1)).end();
    }

    @Test
    void an_end_the_writer_accepts_writes_the_unit() throws IOException {
        ExportUnitWriter writer = writerThroughOneSection();
        when(writer.end()).thenReturn(true);

        assertThat(unit(writer)).isEqualTo(ExportRun.UnitOutcome.WRITTEN);
        verify(writer, times(1)).end();
    }

    @Test
    void a_page_read_section_by_section_asks_the_writer_before_every_section_and_reads_no_further_one()
            throws IOException {
        when(tenants.current()).thenReturn(TENANT);
        Document document = new Document(HEAD.id(), SCOPE_ID, new DocumentDraft("default", "a", "t", "p", "en"),
            new Stamp("probe-writer", NOW));
        when(documents.shareById(SCOPE_ID, HEAD.id())).thenReturn(Optional.of(document));
        Section first = new Section(UUID.fromString("00000000-0000-4000-8000-0000000000e1"), document, "one", 1,
            "One", "Body", new Stamp("probe-writer", NOW));
        Section second = new Section(UUID.fromString("00000000-0000-4000-8000-0000000000e2"), document, "two", 2,
            "Two", "Body", new Stamp("probe-writer", NOW));
        when(sections.pageOfDocument(eq(SCOPE_ID), eq(HEAD.id()), anyLong(), anyInt()))
            .thenReturn(List.of(first, second));
        when(tags.ofSectionsUpTo(SCOPE_ID, List.of(first.id(), second.id()), 10_001))
            .thenReturn(Map.of(first.id(), Collections.nCopies(10_001, "x")));
        ExportUnitWriter writer = mock(ExportUnitWriter.class);
        when(writer.begin(anyString(), anyString(), anyMap())).thenReturn(true);
        when(writer.proceed()).thenReturn(true, true, false);
        when(writer.section(anyMap())).thenReturn(true);

        assertThat(unit(writer)).as("the page goes on, the first section goes on, the second does not")
            .isEqualTo(ExportRun.UnitOutcome.STOPPED);
        verify(tags).ofSectionUpTo(SCOPE_ID, first.id(), 10_001);
        verify(tags, never()).ofSectionUpTo(SCOPE_ID, second.id(), 10_001);
        verify(writer, times(1)).section(anyMap());
        verify(writer, never()).end();
    }

    @Test
    void a_page_after_a_head_reads_by_keyset_after_its_slug_and_its_folder_over_every_folder() {
        when(tenants.current()).thenReturn(TENANT);
        ExportHead last = new ExportHead(UUID.fromString("00000000-0000-4000-8000-0000000000d9"), "default", "zz",
            NOW);
        org.mockito.ArgumentCaptor<PageRequest> asked = org.mockito.ArgumentCaptor.forClass(PageRequest.class);
        when(documents.page(eq(SCOPE_ID), eq(Optional.empty()), asked.capture(), any())).thenReturn(List.of());

        assertThat(run.page(TENANT, QUEUED, Optional.empty())).isEmpty();
        assertThat(run.page(TENANT, QUEUED, Optional.of(last))).isEmpty();

        PageRequest first = asked.getAllValues().get(0);
        PageRequest next = asked.getAllValues().get(1);
        assertThat(first.after()).as("the first page has no cursor").isEmpty();
        assertThat(first.size()).isEqualTo(50);
        assertThat(first.sort()).isEqualTo(SortKey.SLUG);
        assertThat(first.descending()).isFalse();
        assertThat(next.after()).hasValueSatisfying(cursor -> {
            assertThat(cursor.lastSlug()).isEqualTo("zz");
            assertThat(cursor.lastFolder()).isEqualTo("default");
        });
    }

    /**
     * A writer that takes the head of a document and its one section, the
     * only page of its sections holding that one, its end left to the test.
     */
    private ExportUnitWriter writerThroughOneSection() throws IOException {
        when(tenants.current()).thenReturn(TENANT);
        Document document = new Document(HEAD.id(), SCOPE_ID, new DocumentDraft("default", "a", "t", "p", "en"),
            new Stamp("probe-writer", NOW));
        when(documents.shareById(SCOPE_ID, HEAD.id())).thenReturn(Optional.of(document));
        Section only = new Section(UUID.fromString("00000000-0000-4000-8000-0000000000e1"), document, "intro", 1,
            "Intro", "Body", new Stamp("probe-writer", NOW));
        when(sections.pageOfDocument(eq(SCOPE_ID), eq(HEAD.id()), anyLong(), anyInt())).thenReturn(List.of(only));
        ExportUnitWriter writer = mock(ExportUnitWriter.class);
        when(writer.begin(anyString(), anyString(), anyMap())).thenReturn(true);
        when(writer.proceed()).thenReturn(true);
        when(writer.section(anyMap())).thenReturn(true);
        return writer;
    }

    private ExportRun.UnitOutcome unit(ExportUnitWriter writer) {
        try {
            return run.unit(TENANT, QUEUED, HEAD, "documents://p/", writer);
        } catch (IOException unwritten) {
            throw new IllegalStateException(unwritten);
        }
    }
}
