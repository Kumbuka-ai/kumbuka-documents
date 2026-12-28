/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import ai.kumbuka.documents.repository.DocumentRepository;
import ai.kumbuka.documents.repository.FilterClause;
import ai.kumbuka.documents.repository.EdgeRepository;
import ai.kumbuka.documents.repository.FolderRepository;
import ai.kumbuka.documents.repository.IdempotencyRepository;
import ai.kumbuka.documents.repository.MachineFieldRepository;
import ai.kumbuka.documents.repository.KeysetClause;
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
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The rules of the domain service of the documents against mocked
 * repositories, with the clock standing still: the lock and the retirement of
 * the scope, the occupied address, the idempotency key (C10.4), the conflict
 * token and the three outcomes of an edit (REA-0001 S6, C10.1), the page and
 * its cursor (ADR-0049), the page of the catalogue, its folders, its cursor and
 * the rest it names (REA-0001 S8), and the time from the clock (C20.1). The paths
 * through the store are the integration tests'.
 */
class DocumentServiceModuleTest {

    private static final Instant NOW = Instant.parse("2026-12-14T06:00:00.123456789Z");
    private static final UUID SCOPE_ID = UUID.fromString("00000000-0000-4000-8000-000000000010");
    private static final String PREFIX = "documents://probe-documents/";
    private static final UUID TENANT = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final Instant LAID = Instant.parse("2026-12-14T05:00:00.000001Z");
    private static final DocumentDraft DRAFT = new DocumentDraft("default", "guide", "The guide", "How to begin",
        "en");

    private final DocumentRepository documents = mock(DocumentRepository.class);
    private final IdempotencyRepository keys = mock(IdempotencyRepository.class);
    private final ScopeAccessRepository scopes = mock(ScopeAccessRepository.class);
    private final TenantContext tenants = mock(TenantContext.class);
    private final FolderRepository folders = mock(FolderRepository.class);
    private final Scope scope = mock(Scope.class);
    private final DocumentService service = new DocumentService(documents, mock(SectionRepository.class),
        mock(EdgeRepository.class), keys, scopes, mock(TagAttachmentRepository.class),
        mock(MachineFieldRepository.class), folders, mock(SchemaRepository.class),
        CommunityFieldValues.of(), tenants, Clock.fixed(NOW, ZoneOffset.UTC));

    @BeforeEach
    void anOpenScope() {
        when(scope.id()).thenReturn(SCOPE_ID);
        when(scopes.stateNow(SCOPE_ID)).thenReturn(ScopeState.WRITABLE);
        when(scopes.find("probe-documents")).thenReturn(Optional.of(scope));
        when(documents.insert(any())).thenAnswer(call -> call.getArgument(0));
        when(tenants.current()).thenReturn(TENANT);
    }

    @Test
    void a_new_document_is_live_at_version_1_and_its_token_is_the_moment_of_the_clock() {
        DocumentView created = service.create("probe-documents", "probe-writer", DRAFT, Optional.empty());

        assertThat(created.existence()).isEqualTo("live");
        assertThat(created.version()).isEqualTo(1);
        assertThat(created.createdAt()).isEqualTo(Instant.parse("2026-12-14T06:00:00.123456Z"));
        assertThat(created.token()).isEqualTo("2026-12-14T06:00:00.123456Z");
        assertThat(created.fields()).containsKeys("title", "purpose", "language", "existence", "version")
            .doesNotContainKey("summary");
        verify(scopes).bindSubject("probe-writer");
    }

    @Test
    void a_scope_locked_or_gone_while_a_create_waits_for_its_locks_takes_no_document() {
        when(scopes.stateNow(SCOPE_ID)).thenReturn(ScopeState.LOCKED);
        refused(DocumentsException.Reason.SCOPE_LOCKED);
        when(scopes.stateNow(SCOPE_ID)).thenReturn(ScopeState.ABSENT);
        refused(DocumentsException.Reason.NOT_FOUND);
        verify(documents, never()).insert(any());

        when(scopes.stateNow(SCOPE_ID)).thenReturn(ScopeState.WRITABLE);
        clearInvocations(documents, scopes);
        service.create("probe-documents", "probe-writer", DRAFT, Optional.empty());
        InOrder order = inOrder(documents, scopes);
        order.verify(documents).lockAddress(SCOPE_ID, "default", "guide");
        order.verify(scopes).stateNow(SCOPE_ID);
        order.verify(documents).insert(any());
    }

    @Test
    void a_scope_locked_or_gone_while_an_edit_waits_for_the_document_takes_no_change() {
        Document standing = standing();
        when(scopes.stateNow(SCOPE_ID)).thenReturn(ScopeState.LOCKED);
        assertThatThrownBy(() -> edit(standing, Optional.of(LAID.toString()), change("New title", null, null)))
            .isInstanceOfSatisfying(DocumentsException.class, refused ->
                assertThat(refused.reason()).isEqualTo(DocumentsException.Reason.SCOPE_LOCKED));
        when(scopes.stateNow(SCOPE_ID)).thenReturn(ScopeState.ABSENT);
        assertThatThrownBy(() -> edit(standing, Optional.of(LAID.toString()), change("New title", null, null)))
            .isInstanceOfSatisfying(DocumentsException.class, refused ->
                assertThat(refused.reason()).isEqualTo(DocumentsException.Reason.NOT_FOUND));
        verify(documents, never()).save(any());

        when(scopes.stateNow(SCOPE_ID)).thenReturn(ScopeState.WRITABLE);
        clearInvocations(documents, scopes);
        edit(standing, Optional.of(LAID.toString()), change("New title", null, null));
        InOrder order = inOrder(documents, scopes);
        order.verify(documents).lock(SCOPE_ID, "default", "guide");
        order.verify(scopes).stateNow(SCOPE_ID);
        order.verify(documents).save(standing);
    }

    @Test
    void a_locked_or_a_retired_scope_takes_no_write() {
        when(scope.locked()).thenReturn(true);
        refused(DocumentsException.Reason.SCOPE_LOCKED);

        when(scope.locked()).thenReturn(false);
        when(scope.archived()).thenReturn(true);
        refused(DocumentsException.Reason.SCOPE_LOCKED);
        verify(documents, never()).insert(any());
    }

    @Test
    void an_occupied_address_is_refused_naming_its_document_and_never_numbered() {
        Document first = new Document(UUID.randomUUID(), SCOPE_ID, new DocumentDraft("default", "guide", "First", "p", "en"), new Stamp("probe-writer", NOW));
        when(documents.find(SCOPE_ID, "default", "guide")).thenReturn(Optional.of(first));

        assertThatThrownBy(() -> service.create("probe-documents", "probe-writer", DRAFT, Optional.empty()))
            .isInstanceOfSatisfying(DocumentsException.class, refused -> {
                assertThat(refused.reason()).isEqualTo(DocumentsException.Reason.ADDRESS_OCCUPIED);
                assertThat(refused.occupant()).map(DocumentView::title).contains("First");
            });
        verify(documents, never()).insert(any());
    }

    @Test
    void a_repeated_key_of_a_folder_declaration_reads_the_folder_under_the_scope_this_call_authorised() {
        FolderDraft draft = new FolderDraft("reports", "Reports", "Monthly.");
        UUID folder = UUID.fromString("00000000-0000-4000-8000-0000000000f1");
        Optional<CallFacts> direct = Optional.of(new CallFacts(false, true));
        Folder row = row("reports", false);
        when(keys.spent("probe-writer", "key-f")).thenReturn(Optional.of(new IdempotencyKey(SCOPE_ID,
            "probe-writer", "key-f", draft.fingerprint("probe-documents"), folder, NOW)));
        when(folders.findById(SCOPE_ID, folder)).thenReturn(Optional.of(row));

        FolderDeclaration repeated = service.folderCreate("probe-documents", "probe-writer", draft,
            Optional.of("key-f"), direct);

        assertThat(repeated.created()).as("a repeat declares nothing").isFalse();
        assertThat(repeated.folder().folder()).isEqualTo("reports");
        verify(folders).findById(SCOPE_ID, folder);
        verify(folders, never()).insert(any());
    }

    @Test
    void a_repeated_key_whose_ledger_names_another_scope_is_reused_and_reads_nothing_there() {
        FolderDraft draft = new FolderDraft("reports", "Reports", "Monthly.");
        UUID elsewhere = UUID.fromString("00000000-0000-4000-8000-0000000000e1");
        UUID folder = UUID.fromString("00000000-0000-4000-8000-0000000000f2");
        when(keys.spent("probe-writer", "key-g")).thenReturn(Optional.of(new IdempotencyKey(elsewhere,
            "probe-writer", "key-g", draft.fingerprint("probe-documents"), folder, NOW)));

        assertThatThrownBy(() -> service.folderCreate("probe-documents", "probe-writer", draft, Optional.of("key-g"),
            Optional.of(new CallFacts(false, true))))
            .isInstanceOfSatisfying(DocumentsException.class, refused ->
                assertThat(refused.reason()).isEqualTo(DocumentsException.Reason.IDEMPOTENCY_KEY_REUSED));
        verify(folders, never()).findById(any(), any());
        verify(folders, never()).insert(any());
    }

    @Test
    void a_repeated_key_answers_the_first_document_and_lays_down_none() {
        Document first = new Document(UUID.randomUUID(), SCOPE_ID, DRAFT, new Stamp("probe-writer", NOW));
        IdempotencyKey spent = new IdempotencyKey(SCOPE_ID, "probe-writer", "key-1",
            DRAFT.fingerprint("probe-documents"), first.id(), NOW);
        when(keys.spent("probe-writer", "key-1")).thenReturn(Optional.of(spent));
        when(documents.find(SCOPE_ID, first.id())).thenReturn(Optional.of(first));

        DocumentView answered = service.create("probe-documents", "probe-writer", DRAFT, Optional.of("key-1"));

        assertThat(answered.id()).isEqualTo(first.id());
        verify(documents, never()).insert(any());
        verify(keys).removeExpired("probe-writer", NOW.minus(IdempotencyKey.HELD).truncatedTo(
            java.time.temporal.ChronoUnit.MICROS));
    }

    @Test
    void a_repeated_key_with_other_arguments_is_refused() {
        IdempotencyKey spent = new IdempotencyKey(SCOPE_ID, "probe-writer", "key-1", "another call",
            UUID.randomUUID(), NOW);
        when(keys.spent("probe-writer", "key-1")).thenReturn(Optional.of(spent));

        assertThatThrownBy(() -> service.create("probe-documents", "probe-writer", DRAFT, Optional.of("key-1")))
            .isInstanceOfSatisfying(DocumentsException.class, refused ->
                assertThat(refused.reason()).isEqualTo(DocumentsException.Reason.IDEMPOTENCY_KEY_REUSED));
    }

    @Test
    void a_key_repeated_with_a_line_break_moved_between_title_and_purpose_is_refused() {
        DocumentDraft first = new DocumentDraft("default", "guide", "Notes\nfor", "the team", "en");
        DocumentDraft moved = new DocumentDraft("default", "guide", "Notes", "for\nthe team", "en");
        IdempotencyKey spent = new IdempotencyKey(SCOPE_ID, "probe-writer", "key-1",
            first.fingerprint("probe-documents"), UUID.randomUUID(), NOW);
        when(keys.spent("probe-writer", "key-1")).thenReturn(Optional.of(spent));

        assertThat(String.join("\n", "probe-documents", "default", "guide", first.title(), first.purpose(), "en"))
            .as("joined by a line break alone, the two calls would share one fingerprint")
            .isEqualTo(String.join("\n", "probe-documents", "default", "guide", moved.title(), moved.purpose(), "en"));
        assertThat(moved.fingerprint("probe-documents")).isNotEqualTo(first.fingerprint("probe-documents"));
        assertThatThrownBy(() -> service.create("probe-documents", "probe-writer", moved, Optional.of("key-1")))
            .isInstanceOfSatisfying(DocumentsException.class, refused ->
                assertThat(refused.reason()).isEqualTo(DocumentsException.Reason.IDEMPOTENCY_KEY_REUSED));
        verify(documents, never()).insert(any());
    }

    @Test
    void the_key_is_locked_before_the_address() {
        service.create("probe-documents", "probe-writer", DRAFT, Optional.of("key-3"));

        org.mockito.InOrder order = org.mockito.Mockito.inOrder(keys, documents);
        order.verify(keys).lockKeyUse("probe-writer", "key-3");
        order.verify(keys).spent("probe-writer", "key-3");
        order.verify(documents).lockAddress(SCOPE_ID, "default", "guide");
        order.verify(documents).find(SCOPE_ID, "default", "guide");
        order.verify(documents).insert(any());
    }

    @Test
    void a_spent_key_is_recorded_with_the_document_it_laid_down() {
        DocumentView created = service.create("probe-documents", "probe-writer", DRAFT, Optional.of("key-2"));

        verify(keys).spend(any(IdempotencyKey.class));
        assertThat(created.slug()).isEqualTo("guide");
    }

    @Test
    void an_absent_document_is_not_found() {
        assertThatThrownBy(() -> service.read("probe-documents", SCOPE_ID, "default", "absent"))
            .isInstanceOfSatisfying(DocumentsException.class, refused ->
                assertThat(refused.reason()).isEqualTo(DocumentsException.Reason.NOT_FOUND));
    }

    @Test
    void default_is_declared_without_a_statement_and_a_folder_without_a_row_is_undeclared() {
        for (Folders.Use use : Folders.Use.values()) {
            assertThat(service.selector("probe-documents", SCOPE_ID, "default", use)).isEqualTo("default");
        }
        verify(folders, never()).find(any(), any());
        when(folders.find(any(), any())).thenReturn(Optional.empty());
        for (String folder : new String[] {"trash", "admin", "reports"}) {
            for (Folders.Use use : Folders.Use.values()) {
                assertThatThrownBy(() -> service.selector("probe-documents", SCOPE_ID, folder, use))
                    .as(folder + " " + use).isInstanceOfSatisfying(DocumentsException.class, refused ->
                        assertThat(refused.reason()).isEqualTo(DocumentsException.Reason.SELECTOR_UNDECLARED));
            }
        }
    }

    @Test
    void a_withdrawn_folder_refuses_a_create_and_admits_a_listing() {
        Folder withdrawn = row("reports", true);
        when(folders.find(SCOPE_ID, "reports")).thenReturn(Optional.of(withdrawn));

        assertThatThrownBy(() -> service.selector("probe-documents", SCOPE_ID, "reports", Folders.Use.CREATE))
            .isInstanceOfSatisfying(DocumentsException.class, refused ->
                assertThat(refused.reason()).isEqualTo(DocumentsException.Reason.SELECTOR_WITHDRAWN));
        assertThat(service.selector("probe-documents", SCOPE_ID, "reports", Folders.Use.LIST)).isEqualTo("reports");
    }

    @Test
    void a_create_in_a_folder_withdrawn_under_its_lock_is_refused_and_lays_nothing_down() {
        Folder withdrawn = row("reports", true);
        when(folders.lock(SCOPE_ID, "reports")).thenReturn(Optional.of(withdrawn));
        DocumentDraft draft = new DocumentDraft("reports", "guide", "Guide", "How to start", "en");

        assertThatThrownBy(() -> service.create("probe-documents", "probe-writer", draft, Optional.empty()))
            .isInstanceOfSatisfying(DocumentsException.class, refused ->
                assertThat(refused.reason()).isEqualTo(DocumentsException.Reason.SELECTOR_WITHDRAWN));
        verify(documents, never()).insert(any());
        verify(documents, never()).lockAddress(any(), any(), any());
    }

    private void refused(DocumentsException.Reason reason) {
        assertThatThrownBy(() -> service.create("probe-documents", "probe-writer", DRAFT, Optional.empty()))
            .isInstanceOfSatisfying(DocumentsException.class, refused ->
                assertThat(refused.reason()).isEqualTo(reason));
    }

    @Test
    void an_effective_edit_raises_the_version_and_moves_the_time_and_the_token_to_the_clock() {
        Document standing = standing();

        DocumentView edited = edit(standing, Optional.of(LAID.toString()), change("New title", null, "In short"));

        assertThat(edited.version()).isEqualTo(2);
        assertThat(edited.title()).isEqualTo("New title");
        assertThat(edited.purpose()).as("a field left out stays as it is").isEqualTo("How to begin");
        assertThat(edited.summary()).contains("In short");
        assertThat(edited.updatedAt()).isEqualTo(NOW.truncatedTo(ChronoUnit.MICROS));
        assertThat(edited.token()).isEqualTo("2026-12-14T06:00:00.123456Z");
        assertThat(edited.createdAt()).isEqualTo(LAID);
        verify(documents).save(standing);
    }

    @Test
    void an_edit_that_changes_nothing_moves_neither_version_nor_time_nor_token() {
        Document standing = standing();

        DocumentView edited = edit(standing, Optional.of(LAID.toString()), change("The guide", "How to begin", null));

        assertThat(edited.version()).isEqualTo(1);
        assertThat(edited.updatedAt()).isEqualTo(LAID);
        assertThat(edited.token()).isEqualTo(LAID.toString());
        verify(documents, never()).save(any());
    }

    @Test
    void the_token_never_returns_to_an_earlier_moment_when_the_clock_stands_behind_it() {
        Instant ahead = NOW.plusSeconds(60).truncatedTo(ChronoUnit.MICROS);
        Document standing = new Document(UUID.randomUUID(), SCOPE_ID, DRAFT, new Stamp("probe-writer", ahead));

        DocumentView edited = edit(standing, Optional.of(ahead.toString()), change("New title", null, null));

        assertThat(edited.conflictToken()).as("max(now, token + 1 us), C10.1")
            .isEqualTo(ahead.plus(1, ChronoUnit.MICROS));
    }

    @Test
    void an_edit_without_its_conflict_token_is_refused_before_the_document_is_locked() {
        assertThatThrownBy(() -> edit(standing(), Optional.empty(), change("New", null, null)))
            .isInstanceOfSatisfying(DocumentsException.class, refused ->
                assertThat(refused.reason()).isEqualTo(DocumentsException.Reason.CONFLICT_TOKEN_MISSING));
        verify(documents, never()).lock(any(), any(), any());
    }

    @Test
    void an_edit_with_a_stale_token_is_refused_with_the_document_as_it_stands() {
        Document standing = standing();

        assertThatThrownBy(() -> edit(standing, Optional.of("2026-12-14T04:00:00Z"), change("New", null, null)))
            .isInstanceOfSatisfying(DocumentsException.class, refused -> {
                assertThat(refused.reason()).isEqualTo(DocumentsException.Reason.CONFLICT_TOKEN_STALE);
                assertThat(refused.current()).map(DocumentView::token).contains(LAID.toString());
                assertThat(refused.current()).map(DocumentView::title).contains("The guide");
            });
        assertThat(standing.version()).isEqualTo(1);
        verify(documents, never()).save(any());
    }

    @Test
    void an_edit_of_an_absent_document_is_not_found_and_a_locked_scope_takes_no_edit() {
        assertThatThrownBy(() -> service.edit("probe-documents", "probe-writer", "default", "absent",
                Optional.of(LAID.toString()), change("New", null, null), Optional.empty()))
            .isInstanceOfSatisfying(DocumentsException.class, refused ->
                assertThat(refused.reason()).isEqualTo(DocumentsException.Reason.NOT_FOUND));
        when(scope.locked()).thenReturn(true);
        assertThatThrownBy(() -> edit(standing(), Optional.of(LAID.toString()), change("New", null, null)))
            .isInstanceOfSatisfying(DocumentsException.class, refused ->
                assertThat(refused.reason()).isEqualTo(DocumentsException.Reason.SCOPE_LOCKED));
    }

    @Test
    void a_repeated_edit_key_answers_the_document_as_it_stands_and_changes_nothing_again() {
        Document standing = standing();
        DocumentEdit change = change("New title", null, null);
        IdempotencyKey spent = new IdempotencyKey(SCOPE_ID, "probe-writer", "edit-1",
            change.fingerprint("probe-documents", "default", "guide", LAID.toString()), standing.id(), NOW);
        when(keys.spent("probe-writer", "edit-1")).thenReturn(Optional.of(spent));
        when(documents.find(SCOPE_ID, standing.id())).thenReturn(Optional.of(standing));

        DocumentView answered = service.edit("probe-documents", "probe-writer", "default", "guide",
            Optional.of(LAID.toString()), change, Optional.of("edit-1"));

        assertThat(answered.id()).isEqualTo(standing.id());
        verify(documents, never()).lock(any(), any(), any());
        verify(documents, never()).save(any());
    }

    @Test
    void an_edit_key_spent_on_a_create_or_on_other_fields_is_refused() {
        DocumentEdit change = change("New title", null, null);
        assertThat(change.fingerprint("probe-documents", "default", "guide", LAID.toString()))
            .isNotEqualTo(change("New title", null, "").fingerprint("probe-documents", "default", "guide",
                LAID.toString()))
            .isNotEqualTo(DRAFT.fingerprint("probe-documents"));
        IdempotencyKey spent = new IdempotencyKey(SCOPE_ID, "probe-writer", "key-1",
            DRAFT.fingerprint("probe-documents"), UUID.randomUUID(), NOW);
        when(keys.spent("probe-writer", "key-1")).thenReturn(Optional.of(spent));

        assertThatThrownBy(() -> service.edit("probe-documents", "probe-writer", "default", "guide",
                Optional.of(LAID.toString()), change, Optional.of("key-1")))
            .isInstanceOfSatisfying(DocumentsException.class, refused ->
                assertThat(refused.reason()).isEqualTo(DocumentsException.Reason.IDEMPOTENCY_KEY_REUSED));
    }

    @Test
    void a_page_with_one_more_row_hands_out_the_cursor_of_its_last_document() {
        PageRequest request = new PageRequest(2, SortKey.CREATED_AT, false, Optional.empty());
        List<Document> rows = List.of(laid("a"), laid("b"), laid("c"));
        when(documents.page(SCOPE_ID, Optional.of("default"), request, FilterClause.none())).thenReturn(rows);

        Selection<DocumentHit> selection = service.query("probe-documents", SCOPE_ID, Optional.of("default"), request,
            Optional.empty(), false, new Choice.Standard(), Expand.NONE, PREFIX);

        Page<DocumentHit> page = selection.page();
        assertThat(page.objects()).extracting(DocumentHit::slug).containsExactly("a", "b");
        assertThat(page.nextCursor()).map(PageCursor::read).contains(new PageCursor(TENANT, "probe-documents",
            "default", "document", SortKey.CREATED_AT, false, PageCursor.UNFILTERED, LAID, "default", "b"));
        assertThat(selection.count()).as("no count where the call asks none").isEmpty();
        verify(documents, never()).count(any(), any(), any());
    }

    @Test
    void the_last_page_hands_out_no_cursor() {
        PageRequest request = new PageRequest(2, SortKey.SLUG, false, Optional.empty());
        when(documents.page(SCOPE_ID, Optional.of("default"), request, FilterClause.none()))
            .thenReturn(List.of(laid("a"), laid("b")));

        Page<DocumentHit> page = service.query("probe-documents", SCOPE_ID, Optional.of("default"), request,
            Optional.empty(), false, new Choice.Standard(), Expand.NONE, PREFIX).page();

        assertThat(page.objects()).hasSize(2);
        assertThat(page.nextCursor()).isEmpty();
    }

    @Test
    void a_page_of_every_folder_with_a_filter_binds_its_cursor_to_the_star_and_the_fingerprint() {
        PageRequest request = new PageRequest(1, SortKey.SLUG, false, Optional.empty());
        Filter filter = (Filter) QueryModel.parse("title eq 'Guide'");
        when(documents.page(eq(SCOPE_ID), eq(Optional.empty()), eq(request), any(FilterClause.class)))
            .thenReturn(List.of(laid("a"), laid("b")));
        when(documents.count(eq(SCOPE_ID), eq(Optional.empty()), any(FilterClause.class))).thenReturn(7L);

        Selection<DocumentHit> selection = service.query("probe-documents", SCOPE_ID, Optional.empty(), request,
            Optional.of(filter), true, new Choice.Standard(), Expand.NONE, PREFIX);

        assertThat(selection.page().nextCursor()).map(PageCursor::read).contains(new PageCursor(TENANT,
            "probe-documents", "*", "document", SortKey.SLUG, false, filter.fingerprint(), LAID, "default", "a"));
        assertThat(selection.count()).contains(7L);
    }

    @Test
    void a_count_over_a_filter_on_a_field_that_names_a_person_is_refused_before_anything_is_read() {
        PageRequest request = new PageRequest(2, SortKey.SLUG, false, Optional.empty());
        for (String text : new String[] {"trashed_by eq 'x'", "title eq 't' or trashed_by eq 'x'",
            "not (trashed_by ne 'x')", "trashed_by eq null", "creator eq 'probe-writer'",
            "contributor eq 'probe-second'", "title eq 't' or creator eq 'x'", "not (contributor ne 'x')",
            "creator eq null", "not (title eq 't' and not (contributor in ('x')))"}) {
            assertThatThrownBy(() -> service.query("probe-documents", SCOPE_ID, Optional.of("default"), request,
                    Optional.of((Filter) QueryModel.parse(text)), true, new Choice.Standard(), Expand.NONE, PREFIX))
                .as(text)
                .isInstanceOfSatisfying(DocumentsException.class, refused -> {
                    assertThat(refused.reason()).isEqualTo(DocumentsException.Reason.ARGUMENT_INVALID);
                    assertThat(refused.offenders()).containsExactly("count");
                });
        }
        verify(documents, never()).page(any(), any(), any(), any());
        verify(documents, never()).count(any(), any(), any());
    }

    @Test
    void a_filter_on_creator_or_contributor_without_a_count_finds_and_counts_nothing() {
        PageRequest request = new PageRequest(2, SortKey.SLUG, false, Optional.empty());
        when(documents.page(eq(SCOPE_ID), eq(Optional.of("default")), eq(request), any(FilterClause.class)))
            .thenReturn(List.of(laid("a")));

        Selection<DocumentHit> selection = service.query("probe-documents", SCOPE_ID, Optional.of("default"),
            request, Optional.of((Filter) QueryModel.parse("creator eq 'probe-writer' or contributor eq 'x'")),
            false, new Choice.Standard(), Expand.NONE, PREFIX);

        assertThat(selection.page().objects()).hasSize(1);
        assertThat(selection.count()).isEmpty();
        verify(documents, never()).count(any(), any(), any());
    }

    @Test
    void a_field_the_model_does_not_know_is_refused_before_anything_is_read() {
        PageRequest request = new PageRequest(2, SortKey.SLUG, false, Optional.empty());

        assertThatThrownBy(() -> service.query("probe-documents", SCOPE_ID, Optional.of("default"), request,
                Optional.of((Filter) QueryModel.parse("author eq 'x'")), false, new Choice.Standard(), Expand.NONE,
                PREFIX))
            .isInstanceOfSatisfying(DocumentsException.class, refused -> {
                assertThat(refused.reason()).isEqualTo(DocumentsException.Reason.PREDICATE_UNKNOWN);
                assertThat(refused.offenders()).containsExactly("filter.author");
            });
        verify(documents, never()).page(any(), any(), any(), any());
    }

    @Test
    void the_first_page_of_the_catalogue_names_the_folders_and_hands_out_the_cursor_of_its_last_document() {
        DigestRequest request = new DigestRequest(2, Optional.empty());
        when(documents.catalogue(SCOPE_ID, KeysetClause.Catalogue.of(request)))
            .thenReturn(List.of(laid("a"), laid("b"), laid("c")));
        DigestCursor last = new DigestCursor(TENANT, "probe-documents", "default", "b");
        when(documents.following(SCOPE_ID, KeysetClause.Catalogue.following(Optional.of(last))))
            .thenReturn(7L);
        Folder row = mock(Folder.class);
        when(row.selector()).thenReturn("default");
        when(row.title()).thenReturn("Handbook");
        when(row.purpose()).thenReturn("What the team agreed on");
        when(row.withdrawn()).thenReturn(true);
        Folder reports = row("reports", true);
        Folder archive = row("archive", false);
        when(folders.of(SCOPE_ID)).thenReturn(List.of(reports, row, archive));

        Digest digest = service.digest("probe-documents", SCOPE_ID, request);

        assertThat(digest.scope()).isEqualTo("probe-documents");
        assertThat(digest.folders()).as("by selector ascending; a row of default makes it no second folder and "
            + "never withdrawn").hasValueSatisfying(named -> {
                assertThat(named).extracting(FolderView::folder).containsExactly("archive", "default", "reports");
                assertThat(named).extracting(FolderView::withdrawn).containsExactly(false, false, true);
                assertThat(named.get(1).title()).contains("Handbook");
                assertThat(named.get(1).purpose()).contains("What the team agreed on");
                assertThat(named.get(2).title()).contains("Reports");
            });
        assertThat(digest.documents()).extracting(DocumentView::slug).containsExactly("a", "b");
        assertThat(digest.nextCursor()).map(DigestCursor::read).contains(last);
        assertThat(digest.remaining()).isEqualTo(7);
    }

    @Test
    void a_folder_without_a_row_is_named_without_title_and_purpose_and_a_later_page_names_no_folder() {
        when(documents.catalogue(any(), any())).thenReturn(List.of());
        when(folders.of(SCOPE_ID)).thenReturn(List.of());

        assertThat(service.digest("probe-documents", SCOPE_ID, new DigestRequest(50, Optional.empty())).folders())
            .contains(List.of(new FolderView("default", Optional.empty(), Optional.empty(), false, Optional.empty(),
                Optional.empty())));
        Digest later = service.digest("probe-documents", SCOPE_ID, new DigestRequest(50,
            Optional.of(new DigestCursor(TENANT, "probe-documents", "default", "a"))));
        assertThat(later.folders()).isEmpty();
        verify(folders).of(SCOPE_ID);
    }

    @Test
    void remaining_never_contradicts_the_cursor_that_follows_from_the_one_row_more() {
        DigestRequest request = new DigestRequest(1, Optional.empty());
        when(documents.catalogue(SCOPE_ID, KeysetClause.Catalogue.of(request)))
            .thenReturn(List.of(laid("a"), laid("b")));
        when(documents.following(any(), any())).thenReturn(0L);

        Digest more = service.digest("probe-documents", SCOPE_ID, request);
        assertThat(more.nextCursor()).as("one row more stands: a cursor").isPresent();
        assertThat(more.remaining()).as("a count of 0 beside a cursor").isEqualTo(1);

        when(documents.catalogue(SCOPE_ID, KeysetClause.Catalogue.of(request)))
            .thenReturn(List.of(laid("a")));
        when(documents.following(any(), any())).thenReturn(3L);

        Digest last = service.digest("probe-documents", SCOPE_ID, request);
        assertThat(last.nextCursor()).as("no row more: no cursor").isEmpty();
        assertThat(last.remaining()).as("a count of 3 without a further row").isZero();
    }

    @Test
    void an_empty_page_counts_after_the_cursor_it_was_asked_with() {
        DigestCursor after = new DigestCursor(TENANT, "probe-documents", "default", "z");
        DigestRequest request = new DigestRequest(10, Optional.of(after));
        when(documents.catalogue(SCOPE_ID, KeysetClause.Catalogue.of(request)))
            .thenReturn(List.of());

        Digest digest = service.digest("probe-documents", SCOPE_ID, request);

        assertThat(digest.documents()).isEmpty();
        assertThat(digest.remaining()).isZero();
        assertThat(digest.nextCursor()).isEmpty();
        verify(documents).following(SCOPE_ID, KeysetClause.Catalogue.following(Optional.of(after)));
    }

    /** The row of the folder {@code selector}, withdrawn where {@code withdrawn}, as the store would hand it out. */
    private static Folder row(String selector, boolean withdrawn) {
        Folder row = mock(Folder.class);
        when(row.selector()).thenReturn(selector);
        when(row.title()).thenReturn(Character.toUpperCase(selector.charAt(0)) + selector.substring(1));
        when(row.purpose()).thenReturn("What " + selector + " holds");
        when(row.withdrawn()).thenReturn(withdrawn);
        when(row.id()).thenReturn(UUID.randomUUID());
        when(row.createdAt()).thenReturn(Instant.parse("2026-12-01T08:00:00Z"));
        when(row.updatedAt()).thenReturn(Instant.parse("2026-12-02T08:00:00Z"));
        when(row.conflictToken()).thenReturn(Instant.parse("2026-12-02T08:00:00Z"));
        return row;
    }

    private DocumentView edit(Document standing, Optional<String> token, DocumentEdit change) {
        when(documents.lock(SCOPE_ID, "default", "guide")).thenReturn(Optional.of(standing));
        return service.edit("probe-documents", "probe-writer", "default", "guide", token, change, Optional.empty());
    }

    private static Document standing() {
        return new Document(UUID.randomUUID(), SCOPE_ID, DRAFT, new Stamp("probe-writer", LAID));
    }

    private static Document laid(String slug) {
        return new Document(UUID.randomUUID(), SCOPE_ID, new DocumentDraft("default", slug, "t", "p", "en"), new Stamp("probe-writer", LAID));
    }

    private static DocumentEdit change(String title, String purpose, String summary) {
        return new DocumentEdit(Optional.ofNullable(title), Optional.ofNullable(purpose),
            Optional.ofNullable(summary));
    }
}
