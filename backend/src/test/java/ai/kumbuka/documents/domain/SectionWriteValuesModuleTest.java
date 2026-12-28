/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import ai.kumbuka.documents.repository.DocumentRepository;
import ai.kumbuka.documents.repository.EdgeRepository;
import ai.kumbuka.documents.repository.FieldValueRepository;
import ai.kumbuka.documents.repository.FolderRepository;
import ai.kumbuka.documents.repository.IdempotencyRepository;
import ai.kumbuka.documents.repository.MachineFieldRepository;
import ai.kumbuka.documents.repository.SchemaRepository;
import ai.kumbuka.documents.repository.ScopeAccessRepository;
import ai.kumbuka.documents.repository.SectionRepository;
import ai.kumbuka.documents.repository.TagAttachmentRepository;
import ai.kumbuka.documents.tenancy.TenantContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static ai.kumbuka.documents.domain.TwoVersions.SCOPE;
import static ai.kumbuka.documents.domain.TwoVersions.stored;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * A write of a section with the values of its declared fields, on the domain
 * service (REA-0002 S3): a changed value moves the version, the time and the
 * token of a section that stands, as a changed body does, and leaves its
 * document; a value equal to what stands moves nothing; a value checked on a
 * free address is refused before the section is laid down; and the answer of
 * a write shows the values of the section. The document carries version 1 of
 * {@link TwoVersions}, read under its lock.
 */
class SectionWriteValuesModuleTest {

    private static final Instant LAID = Instant.parse("2026-12-28T05:00:00.000001Z");
    private static final Instant NOW = Instant.parse("2026-12-28T06:00:00.123456Z");

    private final DocumentRepository documents = mock(DocumentRepository.class);
    private final SectionRepository sections = mock(SectionRepository.class);
    private final ScopeAccessRepository scopes = mock(ScopeAccessRepository.class);
    private final SchemaRepository schemas = mock(SchemaRepository.class);
    private final FieldValueRepository rows = mock(FieldValueRepository.class);
    private final Scope scope = mock(Scope.class);
    private final DocumentService service = new DocumentService(documents, sections, mock(EdgeRepository.class),
        mock(IdempotencyRepository.class), scopes, mock(TagAttachmentRepository.class),
        mock(MachineFieldRepository.class), mock(FolderRepository.class), schemas,
        CommunityFieldValues.of(schemas, rows), mock(TenantContext.class), Clock.fixed(NOW, ZoneOffset.UTC));
    private TwoVersions versions;
    private Document document;
    private Section intro;

    @BeforeEach
    void aDocumentOfVersionOneWithASection() {
        versions = new TwoVersions(schemas);
        when(scope.id()).thenReturn(SCOPE);
        when(scopes.stateNow(SCOPE)).thenReturn(ScopeState.WRITABLE);
        when(scopes.find("probe-documents")).thenReturn(Optional.of(scope));
        document = new Document(UUID.randomUUID(), SCOPE, new DocumentDraft("reports", "q4", "Q4", "p", "en"),
            new Stamp("probe-writer", LAID), Optional.of(versions.first.id()));
        intro = new Section(UUID.randomUUID(), document, "intro", 1, "Intro", "Body", new Stamp("probe-writer", LAID));
        when(documents.lock(SCOPE, "reports", "q4")).thenReturn(Optional.of(document));
        when(sections.insert(any())).thenAnswer(call -> call.getArgument(0));
    }

    private static SectionWrite valued(Optional<String> title, Optional<String> body, Object... pairs) {
        Map<String, Optional<Object>> fields = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            fields.put((String) pairs[i], Optional.ofNullable(pairs[i + 1]));
        }
        return new SectionWrite(title, body, BodyReferences.NONE, new SentValues(fields));
    }

    private SectionWritten write(String section, Optional<String> token, SectionWrite write) {
        return service.write("probe-documents", "probe-writer", "reports", "q4", section, token, write,
            Optional.empty());
    }

    @Test
    void a_changed_value_moves_the_version_the_time_and_the_token_of_the_section_and_leaves_the_document() {
        when(sections.lock(document.id(), "intro")).thenReturn(Optional.of(intro));
        when(rows.ofSection(SCOPE, intro.id())).thenReturn(List.of(stored(versions.note, "before")));

        SectionWritten written = write("intro", Optional.of(LAID.toString()), valued(Optional.empty(),
            Optional.empty(), "note", "after"));

        assertThat(written.created()).isFalse();
        assertThat(intro.version()).isEqualTo(2);
        assertThat(intro.conflictToken()).isEqualTo(NOW);
        assertThat(intro.updatedAt()).isEqualTo(NOW);
        verify(sections).save(intro);
        assertThat(document.version()).as("the document is not touched").isEqualTo(1);
        assertThat(document.conflictToken()).isEqualTo(LAID);
        verify(documents, never()).save(any());
        assertThat(written.section().fields(false)).containsKey("values");
    }

    @Test
    void a_value_equal_to_what_stands_moves_nothing() {
        when(sections.lock(document.id(), "intro")).thenReturn(Optional.of(intro));
        when(rows.ofSection(SCOPE, intro.id())).thenReturn(List.of(stored(versions.note, "same")));

        write("intro", Optional.of(LAID.toString()), valued(Optional.of("Intro"), Optional.empty(), "note",
            "same"));

        assertThat(intro.version()).isEqualTo(1);
        assertThat(intro.conflictToken()).isEqualTo(LAID);
        verify(sections, never()).save(any());
        verify(rows, never()).insert(any());
    }

    @Test
    void a_refused_value_on_a_free_address_lays_no_section_down() {
        assertThatThrownBy(() -> write("fresh", Optional.empty(), valued(Optional.of("Fresh"), Optional.of("Body"),
            "status", "closed"))).isInstanceOfSatisfying(DocumentsException.class, refused -> {
                assertThat(refused.reason()).isEqualTo(DocumentsException.Reason.VALUE_UNDECLARED);
                assertThat(refused.offenders()).containsExactly("values.status");
            });
        verify(sections, never()).insert(any());
        verify(documents, never()).save(any());
    }

    @Test
    void a_section_laid_down_with_values_moves_its_document_as_every_section_laid_down_does() {
        SectionWritten written = write("fresh", Optional.empty(), valued(Optional.of("Fresh"), Optional.of("Body"),
            "note", "n"));

        assertThat(written.created()).isTrue();
        assertThat(written.section().version()).isEqualTo(1);
        verify(rows).insert(any(FieldValue.class));
        assertThat(document.conflictToken()).isEqualTo(NOW);
        assertThat(document.version()).isEqualTo(1);
        verify(documents).save(document);
    }

    @Test
    void the_fingerprint_of_a_write_holds_its_values_and_a_write_without_values_keeps_the_one_it_had() {
        String sent = valued(Optional.of("T"), Optional.empty(), "note", "a", "status", "open")
            .fingerprint("s", "reports", "q4", "intro", Optional.empty());
        String reordered = valued(Optional.of("T"), Optional.empty(), "status", "open", "note", "a")
            .fingerprint("s", "reports", "q4", "intro", Optional.empty());
        String other = valued(Optional.of("T"), Optional.empty(), "note", "b", "status", "open")
            .fingerprint("s", "reports", "q4", "intro", Optional.empty());
        String plain = new SectionWrite(Optional.of("T"), Optional.empty(), BodyReferences.NONE)
            .fingerprint("s", "reports", "q4", "intro", Optional.empty());

        assertThat(reordered).as("the same values in another order are the same call").isEqualTo(sent);
        assertThat(other).as("other values are another call").isNotEqualTo(sent);
        assertThat(plain).as("a write without values keeps the fingerprint of a write before values")
            .isEqualTo("5:write1:s7:reports2:q45:intro1:-2:=T1:-");
    }

    @Test
    void the_resolution_before_the_permission_reads_no_value_and_no_schema_version() {
        when(documents.find(SCOPE, "reports", "q4")).thenReturn(Optional.of(document));
        when(sections.find(document.id(), "intro")).thenReturn(Optional.of(intro));

        service.resolve("probe-documents", SCOPE, "reports", "q4", Optional.empty());
        service.resolve("probe-documents", SCOPE, "reports", "q4", Optional.of("intro"));

        verifyNoInteractions(rows);
        verify(schemas, never()).members(any(), any());
        verify(schemas, never()).definitionsOf(any(), any());
        verify(schemas, never()).choicesOf(any(), any());
        verify(schemas, never()).version(any(), any());
        assertThatThrownBy(() -> service.resolve("probe-documents", SCOPE, "reports", "absent", Optional.empty()))
            .isInstanceOfSatisfying(DocumentsException.class,
                refused -> assertThat(refused.reason()).isEqualTo(DocumentsException.Reason.NOT_FOUND));
        assertThatThrownBy(() -> service.resolve("probe-documents", SCOPE, "reports", "q4", Optional.of("absent")))
            .isInstanceOfSatisfying(DocumentsException.class,
                refused -> assertThat(refused.reason()).isEqualTo(DocumentsException.Reason.NOT_FOUND));
    }

    @Test
    void the_state_of_the_scope_is_read_again_once_the_document_and_the_section_are_locked_in_both_branches() {
        when(sections.lock(document.id(), "intro")).thenReturn(Optional.of(intro));
        when(scopes.stateNow(SCOPE)).thenReturn(ScopeState.LOCKED);

        for (String section : List.of("intro", "fresh")) {
            assertThatThrownBy(() -> write(section, section.equals("intro") ? Optional.of(LAID.toString())
                : Optional.empty(), valued(Optional.of("T"), Optional.of("B"), "note", "n")))
                .as(section).isInstanceOfSatisfying(DocumentsException.class,
                    refused -> assertThat(refused.reason()).isEqualTo(DocumentsException.Reason.SCOPE_LOCKED));
            InOrder order = inOrder(documents, sections, scopes);
            order.verify(documents).lock(SCOPE, "reports", "q4");
            order.verify(sections).lock(document.id(), section);
            order.verify(scopes).stateNow(SCOPE);
        }
        verify(sections, never()).insert(any());
        verify(sections, never()).save(any());
        verify(rows, never()).insert(any());
    }
}
