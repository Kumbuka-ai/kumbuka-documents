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

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The rules of the domain service for the outline and the full document of a
 * document against mocked repositories (REA-0001 S8): the document's fields,
 * the rows of the page, the sums, the rest and the cursor of the next page;
 * the bodies read for the full document alone; a cursor of another document
 * at the same address refused as foreign, and one whose token is no longer
 * the document's refused with the document as it stands. The paths through
 * the store, the aggregate among them, are the integration tests'.
 */
class OutlineServiceModuleTest {

    private static final Instant LAID = Instant.parse("2026-12-14T05:00:00.000001Z");
    private static final UUID TENANT = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final UUID SCOPE_ID = UUID.fromString("00000000-0000-4000-8000-000000000010");
    private static final String SCOPE = "probe-documents";

    private final DocumentRepository documents = mock(DocumentRepository.class);
    private final SectionRepository sections = mock(SectionRepository.class);
    private final TenantContext tenants = mock(TenantContext.class);
    private final DocumentService service = new DocumentService(documents, sections,
        mock(EdgeRepository.class), mock(IdempotencyRepository.class), mock(ScopeAccessRepository.class),
        mock(TagAttachmentRepository.class),
            mock(MachineFieldRepository.class), mock(FolderRepository.class), mock(SchemaRepository.class),
        CommunityFieldValues.of(), tenants,
        Clock.fixed(LAID, ZoneOffset.UTC));
    private final Document document = new Document(UUID.randomUUID(), SCOPE_ID,
        new DocumentDraft("default", "guide", "The guide", "How to begin", "en"), new Stamp("probe-writer", LAID));

    @BeforeEach
    void aDocumentOfThreeSections() {
        when(tenants.current()).thenReturn(TENANT);
        when(documents.share(SCOPE_ID, "default", "guide")).thenReturn(Optional.of(document));
        when(sections.totals(document.id())).thenReturn(new OutlineTotals(3, 13));
    }

    @Test
    void the_outline_carries_the_document_the_rows_the_totals_and_no_cursor_on_its_last_page() {
        List<SectionLine> rows = lines(1, 3);
        when(sections.lines(document.id(), 0, Projection.MAXIMUM_SECTIONS)).thenReturn(rows);
        when(sections.countAfter(document.id(), 3)).thenReturn(0L);

        Outline outline = outline(Projection.OUTLINE, Optional.empty());

        Map<String, Object> fields = outline.fields();
        assertThat(fields).containsEntry("title", "The guide").containsEntry("purpose", "How to begin")
            .containsEntry("remaining", 0L).doesNotContainKey("next_cursor");
        assertThat(fields.get("totals")).isEqualTo(Map.of("section_count", 3L, "size", 13L,
            "tokens_estimated", 4L));
        assertThat(outline.sections()).extracting(row -> row.get("slug")).containsExactly("part-1", "part-2",
            "part-3");
        assertThat(outline.sections().get(0)).containsOnlyKeys("slug", "title", "size", "availability", "version",
            "tags", "values");
        assertThat(outline.sections().get(0)).containsEntry("tags", List.of()).containsEntry("values", Map.of());
        verify(sections, never()).bodies(document.id(), 1, 3);
    }

    @Test
    void a_page_with_more_after_it_names_the_rest_and_a_cursor_bound_to_the_document_and_its_token() {
        when(sections.lines(document.id(), 0, Projection.MAXIMUM_SECTIONS)).thenReturn(lines(1, 2));
        when(sections.countAfter(document.id(), 2)).thenReturn(1L);

        Outline outline = outline(Projection.OUTLINE, Optional.empty());

        assertThat(outline.remaining()).isEqualTo(1);
        OutlineCursor cursor = OutlineCursor.read(outline.nextCursor().orElseThrow());
        assertThat(cursor).isEqualTo(new OutlineCursor(TENANT, SCOPE, "default", "guide", document.id(),
            Projection.OUTLINE, LAID, 2, "part-2"));
        when(sections.lines(document.id(), 2, Projection.MAXIMUM_SECTIONS)).thenReturn(lines(3, 3));
        when(sections.countAfter(document.id(), 3)).thenReturn(0L);
        Outline second = outline(Projection.OUTLINE, Optional.of(cursor));
        assertThat(second.sections()).extracting(row -> row.get("slug")).containsExactly("part-3");
        assertThat(second.nextCursor()).isEmpty();
    }

    @Test
    void the_full_document_reads_the_bodies_of_its_page_alone() {
        when(sections.lines(document.id(), 0, Projection.MAXIMUM_SECTIONS)).thenReturn(lines(1, 3));
        when(sections.countAfter(document.id(), 3)).thenReturn(0L);
        Map<Long, String> bodies = new HashMap<>();
        for (long ordinal = 1; ordinal <= 3; ordinal++) {
            bodies.put(ordinal, "Body " + ordinal);
        }
        when(sections.bodies(document.id(), 1, 3)).thenReturn(bodies);

        Outline outline = outline(Projection.FULLDOCUMENT, Optional.empty());

        assertThat(outline.sections()).extracting(row -> row.get("body")).containsExactly("Body 1", "Body 2",
            "Body 3");
    }

    @Test
    void a_document_without_sections_answers_an_empty_page_with_totals_of_zero() {
        when(sections.totals(document.id())).thenReturn(new OutlineTotals(0, 0));
        when(sections.lines(document.id(), 0, Projection.MAXIMUM_SECTIONS)).thenReturn(List.of());

        Outline outline = outline(Projection.FULLDOCUMENT, Optional.empty());

        assertThat(outline.fields()).containsEntry("sections", List.of()).containsEntry("remaining", 0L)
            .containsEntry("totals", Map.of("section_count", 0L, "size", 0L, "tokens_estimated", 0L))
            .doesNotContainKey("next_cursor");
        verify(sections, never()).countAfter(document.id(), 0);
    }

    @Test
    void a_cursor_of_another_document_at_the_address_is_foreign_and_a_stale_one_is_answered_with_the_document() {
        OutlineCursor other = new OutlineCursor(TENANT, SCOPE, "default", "guide", UUID.randomUUID(),
            Projection.OUTLINE, LAID, 2, "part-2");
        assertThatThrownBy(() -> outline(Projection.OUTLINE, Optional.of(other)))
            .isInstanceOfSatisfying(DocumentsException.class, refused -> {
                assertThat(refused.reason()).isEqualTo(DocumentsException.Reason.CURSOR_FOREIGN);
                assertThat(refused.offenders()).containsExactly("after");
            });
        OutlineCursor stale = new OutlineCursor(TENANT, SCOPE, "default", "guide", document.id(),
            Projection.OUTLINE, LAID.minusSeconds(1), 2, "part-2");
        assertThatThrownBy(() -> outline(Projection.OUTLINE, Optional.of(stale)))
            .isInstanceOfSatisfying(DocumentsException.class, refused -> {
                assertThat(refused.reason()).isEqualTo(DocumentsException.Reason.CONFLICT_TOKEN_STALE);
                assertThat(refused.current()).map(DocumentView::slug).contains("guide");
            });
        verify(sections, never()).lines(document.id(), 2, Projection.MAXIMUM_SECTIONS);
        verify(sections, never()).countAfter(eq(document.id()), anyLong());
    }

    @Test
    void an_absent_document_is_not_found() {
        when(documents.share(SCOPE_ID, "default", "absent")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.outline(SCOPE, SCOPE_ID, "default", "absent",
            new OutlineRequest(Projection.OUTLINE, Optional.empty())))
            .isInstanceOfSatisfying(DocumentsException.class, refused ->
                assertThat(refused.reason()).isEqualTo(DocumentsException.Reason.NOT_FOUND));
    }

    private Outline outline(Projection projection, Optional<OutlineCursor> after) {
        return service.outline(SCOPE, SCOPE_ID, "default", "guide", new OutlineRequest(projection, after));
    }

    private static List<SectionLine> lines(int first, int last) {
        List<SectionLine> lines = new ArrayList<>();
        for (int i = first; i <= last; i++) {
            lines.add(new SectionLine(UUID.randomUUID(), "part-" + i, "Part " + i, i, 4 + (i == 1 ? 1 : 0), "active",
                Optional.empty(), 1));
        }
        return lines;
    }
}
