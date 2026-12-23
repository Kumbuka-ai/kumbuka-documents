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
import ai.kumbuka.documents.repository.FilterClause;
import ai.kumbuka.documents.repository.FolderRepository;
import ai.kumbuka.documents.repository.IdempotencyRepository;
import ai.kumbuka.documents.repository.MachineFieldRepository;
import ai.kumbuka.documents.repository.ScopeAccessRepository;
import ai.kumbuka.documents.repository.SectionRepository;
import ai.kumbuka.documents.repository.TagAttachmentRepository;
import ai.kumbuka.documents.tenancy.TenantContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The query of both targets in the domain service (REA-0001 S8): a page of
 * sections with the object of a section -- its fields as a read shows them,
 * without {@code derived}, with the state of its machine summary and the title
 * and the purpose of its document --, the availability computed at the one
 * time of the call that the statement compares at too, the cursor of the form
 * of sections, the refusals before anything is read, and the state of the
 * machine summary on a document; against mocked repositories.
 */
class QueryServiceModuleTest {

    private static final Instant NOW = Instant.parse("2026-12-23T06:00:00.123456789Z");
    private static final Instant AT_THE_MICROSECOND = Instant.parse("2026-12-23T06:00:00.123456Z");
    private static final Instant LAID = Instant.parse("2026-12-14T05:00:00.000001Z");
    private static final UUID SCOPE_ID = UUID.fromString("00000000-0000-4000-8000-000000000010");
    private static final UUID TENANT = UUID.fromString("00000000-0000-4000-8000-000000000001");

    private final DocumentRepository documents = mock(DocumentRepository.class);
    private final SectionRepository sections = mock(SectionRepository.class);
    private final TagAttachmentRepository tags = mock(TagAttachmentRepository.class);
    private final MachineFieldRepository machineFields = mock(MachineFieldRepository.class);
    private final TenantContext tenants = mock(TenantContext.class);
    private final DocumentService service = new DocumentService(documents, sections, mock(EdgeRepository.class),
        mock(IdempotencyRepository.class), mock(ScopeAccessRepository.class), tags, machineFields,
        mock(FolderRepository.class), tenants, Clock.fixed(NOW, ZoneOffset.UTC));

    @BeforeEach
    void aTenant() {
        when(tenants.current()).thenReturn(TENANT);
    }

    @Test
    void a_section_shows_the_fields_of_a_read_without_derived_with_its_summary_state_and_its_document() {
        ListedSection row = row("intro", "handbuch", "live", "active", Optional.empty(), 3);
        PageRequest request = new PageRequest(5, SortKey.SLUG, false, Optional.empty());
        when(sections.page(eq(SCOPE_ID), eq(Optional.of("default")), eq(request), any(FilterClause.class)))
            .thenReturn(List.of(row));
        when(tags.ofSections(SCOPE_ID, List.of(row.id()))).thenReturn(Map.of(row.id(), List.of("team:b", "team:a")));
        when(machineFields.summariesOfSections(SCOPE_ID, List.of(row.id()))).thenReturn(Map.of(row.id(), 2L));

        Selection<SectionHit> selection = service.querySections("probe-documents", SCOPE_ID, Optional.of("default"),
            request, Optional.empty(), false);

        SectionHit hit = selection.page().objects().get(0);
        assertThat(hit.fields()).containsExactly(Map.entry("slug", "intro"), Map.entry("title", "Intro"),
            Map.entry("ordinal", 1L), Map.entry("size", 42L), Map.entry("language_effective", "en"),
            Map.entry("availability", "active"), Map.entry("protected", false), Map.entry("existence", "live"),
            Map.entry("version", 3L), Map.entry("created_at", LAID), Map.entry("updated_at", LAID),
            Map.entry("tags", List.of("team:a", "team:b")), Map.entry("derived_summary_state", "stale"),
            Map.entry("document", Map.of("title", "The handbook", "purpose", "What the team agreed on")));
        assertThat(hit.token()).isEqualTo(LAID.toString());
        assertThat(selection.page().nextCursor()).isEmpty();
        verify(sections, never()).count(any(), any(), any());
    }

    @Test
    void the_summary_state_is_absent_without_a_machine_summary_and_present_at_the_version_of_the_object() {
        ListedSection absent = row("absent", "handbuch", "live", "active", Optional.empty(), 1);
        ListedSection present = row("present", "handbuch", "live", "active", Optional.empty(), 4);
        PageRequest request = new PageRequest(5, SortKey.SLUG, false, Optional.empty());
        when(sections.page(eq(SCOPE_ID), eq(Optional.empty()), eq(request), any(FilterClause.class)))
            .thenReturn(List.of(absent, present));
        when(machineFields.summariesOfSections(SCOPE_ID, List.of(absent.id(), present.id())))
            .thenReturn(Map.of(present.id(), 4L));

        List<SectionHit> page = service.querySections("probe-documents", SCOPE_ID, Optional.empty(), request,
            Optional.empty(), false).page().objects();

        assertThat(page).extracting(hit -> hit.fields().get("derived_summary_state")).containsExactly("absent",
            "present");
    }

    @Test
    void the_availability_and_the_existence_are_those_a_read_shows_at_the_one_time_of_the_call() {
        ListedSection expired = row("expired", "handbuch", "live", "inactive", Optional.of(AT_THE_MICROSECOND), 1);
        ListedSection current = row("current", "handbuch", "live", "active",
            Optional.of(AT_THE_MICROSECOND.plusNanos(1000)), 1);
        ListedSection trashed = row("trashed", "old", "trashed", "archived", Optional.empty(), 1);
        PageRequest request = new PageRequest(5, SortKey.SLUG, false, Optional.empty());
        ArgumentCaptor<FilterClause> clause = ArgumentCaptor.forClass(FilterClause.class);
        when(sections.page(eq(SCOPE_ID), eq(Optional.empty()), eq(request), clause.capture()))
            .thenReturn(List.of(expired, current, trashed));
        Filter filter = (Filter) QueryModel.parse("availability ne 'archived' or existence eq 'trashed'",
            QueryModel.Target.SECTION);

        List<SectionHit> page = service.querySections("probe-documents", SCOPE_ID, Optional.empty(), request,
            Optional.of(filter), false).page().objects();

        assertThat(page).extracting(hit -> hit.fields().get("availability")).containsExactly("expired", "active",
            "archived");
        assertThat(page).extracting(hit -> hit.fields().get("existence")).containsExactly("live", "live", "trashed");
        assertThat(clause.getValue().namesExistence()).as("the filter names the existence").isTrue();
        assertThat(clause.getValue()).as("the statement compares at the time of the call, at the microsecond")
            .usingRecursiveComparison().isEqualTo(FilterClause.ofSections(filter, AT_THE_MICROSECOND));
        assertThat(clause.getValue()).as("and at no other time: the clock at the nanosecond is another clause")
            .usingRecursiveComparison().isNotEqualTo(FilterClause.ofSections(filter, NOW));
    }

    @Test
    void a_page_with_one_more_section_hands_out_a_cursor_of_the_form_of_sections() {
        PageRequest request = new PageRequest(1, SortKey.CREATED_AT, true, Optional.empty());
        ListedSection first = row("intro", "handbuch", "live", "active", Optional.empty(), 1);
        ListedSection second = row("intro", "guide", "live", "active", Optional.empty(), 1);
        when(sections.page(eq(SCOPE_ID), eq(Optional.empty()), eq(request), any(FilterClause.class)))
            .thenReturn(List.of(first, second));
        when(sections.count(eq(SCOPE_ID), eq(Optional.empty()), any(FilterClause.class))).thenReturn(9L);

        Selection<SectionHit> selection = service.querySections("probe-documents", SCOPE_ID, Optional.empty(),
            request, Optional.empty(), true);

        assertThat(selection.page().objects()).hasSize(1);
        assertThat(selection.page().nextCursor()).map(PageCursor::read).contains(new PageCursor(TENANT,
            "probe-documents", "*", "section", SortKey.CREATED_AT, true, PageCursor.UNFILTERED, LAID, "default",
            "handbuch", "intro"));
        assertThat(selection.count()).contains(9L);
    }

    @Test
    void a_count_over_who_trashed_the_document_and_an_unknown_field_are_refused_before_anything_is_read() {
        PageRequest request = new PageRequest(2, SortKey.SLUG, false, Optional.empty());
        for (String text : new String[] {"document/trashed_by eq 'x'", "not (document/trashed_by ne 'x')",
            "slug eq 'a' or document/trashed_by eq null"}) {
            assertThatThrownBy(() -> service.querySections("probe-documents", SCOPE_ID, Optional.empty(), request,
                    Optional.of((Filter) QueryModel.parse(text, QueryModel.Target.SECTION)), true)).as(text)
                .isInstanceOfSatisfying(DocumentsException.class, refused -> {
                    assertThat(refused.reason()).isEqualTo(DocumentsException.Reason.ARGUMENT_INVALID);
                    assertThat(refused.offenders()).containsExactly("count");
                });
        }
        assertThatThrownBy(() -> service.querySections("probe-documents", SCOPE_ID, Optional.empty(), request,
                Optional.of((Filter) QueryModel.parse("document/creator eq 'x'", QueryModel.Target.SECTION)), false))
            .isInstanceOfSatisfying(DocumentsException.class, refused -> {
                assertThat(refused.reason()).isEqualTo(DocumentsException.Reason.PREDICATE_UNKNOWN);
                assertThat(refused.offenders()).containsExactly("filter.document.creator");
            });
        verify(sections, never()).page(any(), any(), any(), any());
        verify(sections, never()).count(any(), any(), any());
    }

    @Test
    void a_document_of_a_query_carries_the_state_of_its_machine_summary_and_a_read_of_it_does_not() {
        Document stale = new Document(UUID.randomUUID(), SCOPE_ID, new DocumentDraft("default", "stale", "t", "p",
            "en"), LAID);
        Document absent = new Document(UUID.randomUUID(), SCOPE_ID, new DocumentDraft("default", "absent", "t", "p",
            "en"), LAID);
        PageRequest request = new PageRequest(5, SortKey.SLUG, false, Optional.empty());
        when(documents.page(SCOPE_ID, Optional.of("default"), request, FilterClause.none()))
            .thenReturn(List.of(stale, absent));
        when(machineFields.summariesOfDocuments(SCOPE_ID, List.of(stale.id(), absent.id())))
            .thenReturn(Map.of(stale.id(), 7L));

        List<DocumentView> page = service.query("probe-documents", SCOPE_ID, Optional.of("default"), request,
            Optional.empty(), false).page().objects();

        assertThat(page).extracting(view -> view.fields().get("derived_summary_state")).containsExactly("stale",
            "absent");
        assertThat(DocumentView.of("probe-documents", stale, List.of()).fields()).as("a read")
            .doesNotContainKey("derived_summary_state");
    }

    @Test
    void the_state_is_absent_without_an_input_version_present_at_the_version_and_stale_at_any_other() {
        assertThat(SummaryState.of(Optional.empty(), 3)).isEqualTo("absent");
        assertThat(SummaryState.of(Optional.of(3L), 3)).isEqualTo("present");
        assertThat(SummaryState.of(Optional.of(2L), 3)).isEqualTo("stale");
        assertThat(SummaryState.of(Optional.of(4L), 3)).isEqualTo("stale");
    }

    /**
     * A section {@code slug} of the document {@code document} in the folder
     * default, of version {@code version}, its document of the existence
     * {@code documentExistence}, with 42 bytes of body as the store counted
     * them.
     */
    private static ListedSection row(String slug, String document, String documentExistence, String availability,
                                     Optional<Instant> validUntil, long version) {
        return new ListedSection(UUID.randomUUID(), "default", document, "The handbook", "What the team agreed on",
            documentExistence, slug, "Intro", 1, 42, "en", availability, Optional.empty(), validUntil, false, "live",
            version, LAID, LAID, LAID);
    }
}
