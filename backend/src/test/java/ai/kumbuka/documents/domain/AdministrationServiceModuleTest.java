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
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * The rules of the administration surface against mocked repositories, with
 * the clock standing still (REA-0001 S9, S10, S12, A5): the reserved path
 * admits a call without an actor from the console alone and is decided before
 * the scope and every rule of the object; a restore and an unprotect move the
 * time and the token and not the version, the state refusals decided before
 * the token; an emptying locks its documents in one fixed order, resolves and
 * checks them all, and deletes only then, all or none. The paths through the
 * store are the integration tests'.
 */
class AdministrationServiceModuleTest {

    private static final Instant NOW = Instant.parse("2026-12-21T12:00:00.000001Z");
    private static final Instant LAID = Instant.parse("2026-12-21T06:00:00.000001Z");
    private static final UUID SCOPE_ID = UUID.fromString("00000000-0000-4000-8000-000000000010");
    private static final String SCOPE = "probe-documents";
    private static final String WRITER = "probe-writer";
    private static final Optional<CallFacts> DIRECT = Optional.of(new CallFacts(false, true));

    private final DocumentRepository documents = mock(DocumentRepository.class);
    private final SectionRepository sections = mock(SectionRepository.class);
    private final ScopeAccessRepository scopes = mock(ScopeAccessRepository.class);
    private final Scope scope = mock(Scope.class);
    private final Document document = laid("guide");
    private final Section section = new Section(UUID.randomUUID(), document, "intro", 1, "Intro", "Body", new Stamp(WRITER, LAID));

    @BeforeEach
    void anOpenScopeADocumentAndASection() {
        when(scope.id()).thenReturn(SCOPE_ID);
        when(scopes.find(SCOPE)).thenReturn(Optional.of(scope));
        when(documents.lock(SCOPE_ID, "default", "guide")).thenReturn(Optional.of(document));
        when(sections.lock(document.id(), "intro")).thenReturn(Optional.of(section));
    }

    @Test
    void the_reserved_path_admits_a_call_without_an_actor_from_the_console_alone() {
        for (Optional<CallFacts> delegated : List.of(Optional.of(new CallFacts(true, true)),
                Optional.of(new CallFacts(false, false)), Optional.of(new CallFacts(true, false)),
                Optional.<CallFacts>empty())) {
            refused(() -> at(NOW).restore(SCOPE, WRITER, "default", "guide", Optional.of("t"), Optional.empty(),
                delegated), DocumentsException.Reason.ACTOR_DELEGATED);
            refused(() -> at(NOW).unprotect(SCOPE, WRITER, "default", "guide", "intro", Optional.of("t"),
                Optional.empty(), delegated), DocumentsException.Reason.ACTOR_DELEGATED);
            refused(() -> at(NOW).empty(SCOPE, WRITER, List.of(path("guide")), delegated),
                DocumentsException.Reason.ACTOR_DELEGATED);
        }
        verifyNoInteractions(scopes, documents, sections);
    }

    @Test
    void the_reserved_path_is_decided_before_the_lock_of_the_scope_and_the_token() {
        when(scope.locked()).thenReturn(true);

        refused(() -> at(NOW).restore(SCOPE, WRITER, "default", "guide", Optional.empty(), Optional.empty(),
            Optional.empty()), DocumentsException.Reason.ACTOR_DELEGATED);
        refused(() -> at(NOW).restore(SCOPE, WRITER, "default", "guide", Optional.empty(), Optional.empty(),
            DIRECT), DocumentsException.Reason.SCOPE_LOCKED);
        refused(() -> at(NOW).empty(SCOPE, WRITER, List.of(path("guide")), DIRECT),
            DocumentsException.Reason.SCOPE_LOCKED);
        verifyNoInteractions(documents);
    }

    @Test
    void a_restore_brings_the_document_back_live_and_moves_the_time_and_the_token_and_not_the_version() {
        document.trash(new Stamp(WRITER, LAID.plusSeconds(1)));
        String token = DocumentView.of(SCOPE, document, List.of()).token();

        DocumentView restored = at(NOW).restore(SCOPE, WRITER, "default", "guide", Optional.of(token),
            Optional.empty(), DIRECT);

        assertThat(restored.existence()).isEqualTo(Document.LIVE);
        assertThat(restored.trashedBy()).isEmpty();
        assertThat(restored.trashedAt()).isEmpty();
        assertThat(restored.fields()).doesNotContainKeys("trashed_by", "trashed_at");
        assertThat(restored.version()).isEqualTo(1);
        assertThat(restored.conflictToken()).isEqualTo(NOW);
        assertThat(restored.folder()).isEqualTo("default");
        assertThat(restored.slug()).isEqualTo("guide");
        verify(documents).save(document);
    }

    @Test
    void a_restore_of_a_live_document_is_refused_before_the_token_and_a_stale_token_after_the_state() {
        refused(() -> at(NOW).restore(SCOPE, WRITER, "default", "guide", Optional.of("stale"), Optional.empty(),
            DIRECT), DocumentsException.Reason.TRANSITION_REFUSED);
        refused(() -> at(NOW).restore(SCOPE, WRITER, "default", "guide", Optional.empty(), Optional.empty(),
            DIRECT), DocumentsException.Reason.CONFLICT_TOKEN_MISSING);

        document.trash(new Stamp(WRITER, LAID.plusSeconds(1)));
        refused(() -> at(NOW).restore(SCOPE, WRITER, "default", "guide", Optional.of("stale"), Optional.empty(),
            DIRECT), DocumentsException.Reason.CONFLICT_TOKEN_STALE);
        assertThat(document.existence()).isEqualTo(Document.TRASHED);
        verify(documents, never()).save(any());
    }

    @Test
    void an_unprotect_lifts_the_protection_once_also_of_an_archived_section_and_moves_no_version() {
        section.curate(new SectionCuration(Optional.of(Availability.ARCHIVED), Optional.empty(), Optional.empty()),
            new Stamp(WRITER, LAID));
        section.protect(new Stamp(WRITER, LAID));

        SectionView lifted = at(NOW).unprotect(SCOPE, WRITER, "default", "guide", "intro", Optional.of(token()),
            Optional.empty(), DIRECT);
        assertThat(lifted.guarded()).isFalse();
        assertThat(lifted.availability()).as("an archived section is admitted").isEqualTo(Availability.ARCHIVED);
        assertThat(lifted.version()).isEqualTo(1);
        assertThat(lifted.conflictToken()).isEqualTo(NOW);

        SectionView again = at(NOW.plusSeconds(1)).unprotect(SCOPE, WRITER, "default", "guide", "intro",
            Optional.of(lifted.token()), Optional.empty(), DIRECT);
        assertThat(again.conflictToken()).as("an unprotected section moves nothing").isEqualTo(NOW);
        verify(sections, times(1)).save(any());
    }

    @Test
    void an_unprotect_under_a_document_in_the_trash_is_refused_and_writes_nothing() {
        section.protect(new Stamp(WRITER, LAID));
        document.trash(new Stamp(WRITER, LAID.plusSeconds(1)));

        refused(() -> at(NOW).unprotect(SCOPE, WRITER, "default", "guide", "intro", Optional.of(token()),
            Optional.empty(), DIRECT), DocumentsException.Reason.TRANSITION_REFUSED);
        assertThat(section.guarded()).isTrue();
        verify(sections, never()).save(any());
    }

    @Test
    void an_emptying_locks_in_one_order_checks_all_and_deletes_in_the_order_of_the_call() {
        Document other = laid("another");
        when(documents.lock(SCOPE_ID, "default", "another")).thenReturn(Optional.of(other));
        document.trash(new Stamp(WRITER, LAID));
        other.trash(new Stamp(WRITER, LAID));

        List<DocumentView> deleted = at(NOW).empty(SCOPE, WRITER, List.of(path("guide"), path("another")), DIRECT);

        assertThat(deleted).extracting(DocumentView::slug).containsExactly("guide", "another");
        InOrder order = inOrder(documents);
        order.verify(documents).lock(SCOPE_ID, "default", "another");
        order.verify(documents).lock(SCOPE_ID, "default", "guide");
        order.verify(documents).delete(document);
        order.verify(documents).delete(other);
    }

    @Test
    void an_emptying_with_one_live_or_one_absent_document_deletes_none() {
        Document live = laid("live");
        when(documents.lock(SCOPE_ID, "default", "live")).thenReturn(Optional.of(live));
        when(documents.redirects(any(), any())).thenReturn(Map.of());
        document.trash(new Stamp(WRITER, LAID));

        refused(() -> at(NOW).empty(SCOPE, WRITER, List.of(path("guide"), path("live")), DIRECT),
            DocumentsException.Reason.TRANSITION_REFUSED);
        refused(() -> at(NOW).empty(SCOPE, WRITER, List.of(path("guide"), path("absent")), DIRECT),
            DocumentsException.Reason.NOT_FOUND);
        verify(documents, never()).delete(any());
    }

    @Test
    void an_emptying_of_a_former_address_is_refused_with_address_moved_and_deletes_none() {
        document.trash(new Stamp(WRITER, LAID));
        when(documents.redirects(any(), any())).thenReturn(Map.of("default/former", "default/guide"));

        refused(() -> at(NOW).empty(SCOPE, WRITER, List.of(path("guide"), path("former")), DIRECT),
            DocumentsException.Reason.ADDRESS_MOVED);
        verify(documents, never()).delete(any());
    }

    private Document laid(String slug) {
        return new Document(UUID.randomUUID(), SCOPE_ID, new DocumentDraft("default", slug, "The guide",
            "How to begin", "en"), new Stamp(WRITER, LAID));
    }

    private static DocumentPath path(String slug) {
        return new DocumentPath("default", slug, Optional.empty());
    }

    /** The service with the clock standing at {@code now}. */
    private DocumentService at(Instant now) {
        return new DocumentService(documents, sections, mock(EdgeRepository.class), mock(IdempotencyRepository.class),
            scopes, mock(TagAttachmentRepository.class),
            mock(MachineFieldRepository.class), mock(FolderRepository.class),
            mock(SchemaRepository.class), CommunityFieldValues.of(), mock(TenantContext.class),
            Clock.fixed(now, ZoneOffset.UTC));
    }

    /** The token of the section as it stands. */
    private String token() {
        return section.conflictToken().truncatedTo(ChronoUnit.MICROS).toString();
    }

    private static void refused(ThrowingCallable call, DocumentsException.Reason reason) {
        assertThatThrownBy(call).isInstanceOfSatisfying(DocumentsException.class,
            refused -> assertThat(refused.reason()).isEqualTo(reason));
    }
}
