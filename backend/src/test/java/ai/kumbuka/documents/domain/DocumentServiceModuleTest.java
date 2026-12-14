/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import ai.kumbuka.documents.repository.DocumentRepository;
import ai.kumbuka.documents.repository.IdempotencyRepository;
import ai.kumbuka.documents.repository.ScopeAccessRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The rules of the domain service of the documents against mocked
 * repositories, with the clock standing still: the lock and the retirement of
 * the scope, the occupied address, the idempotency key (C10.4), and the time
 * from the clock (C20.1). The paths through the store are the integration
 * tests'.
 */
class DocumentServiceModuleTest {

    private static final Instant NOW = Instant.parse("2026-12-14T06:00:00.123456789Z");
    private static final UUID SCOPE_ID = UUID.fromString("00000000-0000-4000-8000-000000000010");
    private static final DocumentDraft DRAFT = new DocumentDraft("default", "guide", "The guide", "How to begin",
        "en");

    private final DocumentRepository documents = mock(DocumentRepository.class);
    private final IdempotencyRepository keys = mock(IdempotencyRepository.class);
    private final ScopeAccessRepository scopes = mock(ScopeAccessRepository.class);
    private final Scope scope = mock(Scope.class);
    private final DocumentService service = new DocumentService(documents, keys, scopes,
        Clock.fixed(NOW, ZoneOffset.UTC));

    @BeforeEach
    void anOpenScope() {
        when(scope.id()).thenReturn(SCOPE_ID);
        when(scopes.find("probe-documents")).thenReturn(Optional.of(scope));
        when(documents.insert(any())).thenAnswer(call -> call.getArgument(0));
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
        Document first = new Document(UUID.randomUUID(), SCOPE_ID, new DocumentDraft("default", "guide", "First", "p", "en"), NOW);
        when(documents.find(SCOPE_ID, "default", "guide")).thenReturn(Optional.of(first));

        assertThatThrownBy(() -> service.create("probe-documents", "probe-writer", DRAFT, Optional.empty()))
            .isInstanceOfSatisfying(DocumentsException.class, refused -> {
                assertThat(refused.reason()).isEqualTo(DocumentsException.Reason.ADDRESS_OCCUPIED);
                assertThat(refused.occupant()).map(DocumentView::title).contains("First");
            });
        verify(documents, never()).insert(any());
    }

    @Test
    void a_repeated_key_answers_the_first_document_and_lays_down_none() {
        Document first = new Document(UUID.randomUUID(), SCOPE_ID, DRAFT, NOW);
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
    void a_folder_other_than_default_is_undeclared() {
        assertThat(Folders.requireDeclared("default")).isEqualTo("default");
        for (String folder : new String[] {"trash", "admin", "reports"}) {
            assertThatThrownBy(() -> Folders.requireDeclared(folder)).as(folder)
                .isInstanceOfSatisfying(DocumentsException.class, refused ->
                    assertThat(refused.reason()).isEqualTo(DocumentsException.Reason.SELECTOR_UNDECLARED));
        }
    }

    private void refused(DocumentsException.Reason reason) {
        assertThatThrownBy(() -> service.create("probe-documents", "probe-writer", DRAFT, Optional.empty()))
            .isInstanceOfSatisfying(DocumentsException.class, refused ->
                assertThat(refused.reason()).isEqualTo(reason));
    }
}
