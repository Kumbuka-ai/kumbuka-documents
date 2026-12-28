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
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * The rule of the vocabulary and the two writes of the tags against mocked
 * repositories, with the clock standing still (ADR-0054 C3, C11 to C13, C16,
 * C20 to C22; REA-0001 A3): a token the scope does not declare, or declares
 * only elsewhere, is {@code VALUE_UNDECLARED}; a withdrawn one is
 * {@code VALUE_WITHDRAWN} on an attach and admitted on a detach; a token
 * admitted for one scope is undeclared in another; an attach lays down one
 * row where the object lacks the token and none where it carries it, a detach
 * deletes the row where it stands; neither moves the object; a document in the
 * trash and an archived or a protected section refuse both before anything is
 * written; tags are sorted by their bytes. The paths through the store are the
 * integration tests'.
 */
class TagServiceModuleTest {

    private static final Instant NOW = Instant.parse("2026-12-22T08:00:00.000001Z");
    private static final Instant LAID = Instant.parse("2026-12-22T06:00:00.000001Z");
    private static final UUID SCOPE_ID = UUID.fromString("00000000-0000-4000-8000-000000000010");
    private static final UUID OTHER_SCOPE_ID = UUID.fromString("00000000-0000-4000-8000-000000000012");
    private static final String SCOPE = "probe-documents";
    private static final String WRITER = "probe-writer";

    private final DocumentRepository documents = mock(DocumentRepository.class);
    private final SectionRepository sections = mock(SectionRepository.class);
    private final ScopeAccessRepository scopes = mock(ScopeAccessRepository.class);
    private final TagAttachmentRepository tags = mock(TagAttachmentRepository.class);
    private final Scope scope = mock(Scope.class);
    private final DocumentService service = new DocumentService(documents, sections, mock(EdgeRepository.class),
        mock(IdempotencyRepository.class), scopes, tags, mock(MachineFieldRepository.class), mock(FolderRepository.class),
        mock(SchemaRepository.class),
        CommunityFieldValues.of(), mock(TenantContext.class), Clock.fixed(NOW, ZoneOffset.UTC));
    private final Document document = new Document(UUID.randomUUID(), SCOPE_ID,
        new DocumentDraft("default", "guide", "The guide", "How to begin", "en"), new Stamp(WRITER, LAID));
    private final Section section = new Section(UUID.randomUUID(), document, "intro", 1, "Intro", "Body", new Stamp(WRITER, LAID));

    @BeforeEach
    void anOpenScopeADocumentAndASection() {
        when(scope.id()).thenReturn(SCOPE_ID);
        when(scopes.find(SCOPE)).thenReturn(Optional.of(scope));
        when(documents.lock(SCOPE_ID, "default", "guide")).thenReturn(Optional.of(document));
        when(sections.lock(document.id(), "intro")).thenReturn(Optional.of(section));
    }

    @Test
    void a_token_the_scope_does_not_declare_is_undeclared_and_a_withdrawn_one_takes_no_attach() {
        when(scopes.tag(SCOPE_ID, "never")).thenReturn(Optional.empty());
        refused(() -> service.vocabulary(SCOPE, SCOPE_ID, "never", DeclaredTag.Use.ATTACH),
            DocumentsException.Reason.VALUE_UNDECLARED);
        refused(() -> service.vocabulary(SCOPE, SCOPE_ID, "never", DeclaredTag.Use.DETACH),
            DocumentsException.Reason.VALUE_UNDECLARED);

        Tag elsewhere = tag(OTHER_SCOPE_ID, "elsewhere", false);
        when(scopes.tag(SCOPE_ID, "elsewhere")).thenReturn(Optional.of(elsewhere));
        refused(() -> service.vocabulary(SCOPE, SCOPE_ID, "elsewhere", DeclaredTag.Use.ATTACH),
            DocumentsException.Reason.VALUE_UNDECLARED);

        Tag fading = tag(SCOPE_ID, "fading", true);
        when(scopes.tag(SCOPE_ID, "fading")).thenReturn(Optional.of(fading));
        refused(() -> service.vocabulary(SCOPE, SCOPE_ID, "fading", DeclaredTag.Use.ATTACH),
            DocumentsException.Reason.VALUE_WITHDRAWN);
        DeclaredTag detachable = service.vocabulary(SCOPE, SCOPE_ID, "fading", DeclaredTag.Use.DETACH);
        assertThat(detachable.tokenFor(SCOPE_ID, DeclaredTag.Use.DETACH)).isEqualTo("fading");
        verifyNoInteractions(tags);
    }

    @Test
    void a_token_admitted_for_one_scope_or_one_use_reaches_no_other() {
        DeclaredTag status = declared("status", DeclaredTag.Use.ATTACH);
        refused(() -> status.tokenFor(OTHER_SCOPE_ID, DeclaredTag.Use.ATTACH),
            DocumentsException.Reason.VALUE_UNDECLARED);
        assertThatThrownBy(() -> service.tagDetach(SCOPE, WRITER, "default", "guide", Optional.empty(), status))
            .isInstanceOf(IllegalArgumentException.class);
        verify(tags, never()).delete(any());
    }

    @Test
    void an_attach_lays_down_one_row_where_the_object_lacks_the_token_and_none_where_it_carries_it() {
        DeclaredTag status = declared("status", DeclaredTag.Use.ATTACH);
        when(tags.onDocument(document.id(), "status")).thenReturn(Optional.empty());
        when(tags.ofDocuments(List.of(document.id()))).thenReturn(Map.of(document.id(), List.of("zeta", "status")));

        Tagged tagged = service.tagAttach(SCOPE, WRITER, "default", "guide", Optional.empty(), status);

        verify(tags).insert(any(TagAttachment.class));
        assertThat(tagged).isInstanceOfSatisfying(DocumentView.class, view -> {
            assertThat(view.tags()).as("sorted by their bytes").containsExactly("status", "zeta");
            assertThat(view.fields()).containsEntry("tags", List.of("status", "zeta"));
            assertThat(view.version()).isEqualTo(1);
            assertThat(view.conflictToken()).as("the token of the document stays").isEqualTo(LAID);
            assertThat(view.updatedAt()).isEqualTo(LAID);
        });
        verify(documents, never()).save(any());

        when(tags.onDocument(document.id(), "status")).thenReturn(Optional.of(mock(TagAttachment.class)));
        service.tagAttach(SCOPE, WRITER, "default", "guide", Optional.empty(), status);
        verify(tags).insert(any(TagAttachment.class));
    }

    @Test
    void a_detach_deletes_the_row_of_the_section_where_it_stands_and_leaves_the_section_as_it_was() {
        DeclaredTag status = declared("status", DeclaredTag.Use.DETACH);
        TagAttachment standing = mock(TagAttachment.class);
        when(tags.onSection(section.id(), "status")).thenReturn(Optional.of(standing));

        Tagged tagged = service.tagDetach(SCOPE, WRITER, "default", "guide", Optional.of("intro"), status);

        verify(tags).delete(standing);
        assertThat(tagged).isInstanceOfSatisfying(SectionView.class, view -> {
            assertThat(view.tags()).isEmpty();
            assertThat(view.fields(false)).containsEntry("tags", List.of());
            assertThat(view.conflictToken()).isEqualTo(LAID);
            assertThat(view.version()).isEqualTo(1);
        });
        verify(sections, never()).save(any());
    }

    @Test
    void a_document_in_the_trash_and_an_archived_or_a_protected_section_refuse_both_writes() {
        for (DeclaredTag.Use use : DeclaredTag.Use.values()) {
            DeclaredTag status = declared("status", use);
            section.curate(new SectionCuration(Optional.of(Availability.ARCHIVED), Optional.empty(),
                Optional.empty()), new Stamp(WRITER, LAID));
            refused(() -> write(use, Optional.of("intro"), status), DocumentsException.Reason.TRANSITION_REFUSED);
            section.curate(new SectionCuration(Optional.of(Availability.ACTIVE), Optional.empty(),
                Optional.empty()), new Stamp(WRITER, LAID));
            section.protect(new Stamp(WRITER, LAID));
            refused(() -> write(use, Optional.of("intro"), status), DocumentsException.Reason.TRANSITION_REFUSED);
            section.unprotect(new Stamp(WRITER, LAID));
            document.trash(new Stamp(WRITER, LAID));
            refused(() -> write(use, Optional.empty(), status), DocumentsException.Reason.TRANSITION_REFUSED);
            refused(() -> write(use, Optional.of("intro"), status), DocumentsException.Reason.TRANSITION_REFUSED);
            document.restore(new Stamp(WRITER, LAID));
        }
        verify(tags, never()).insert(any());
        verify(tags, never()).delete(any());
    }

    @Test
    void a_locked_or_a_retired_scope_refuses_both_writes_with_scope_locked() {
        when(scope.locked()).thenReturn(true);
        for (DeclaredTag.Use use : DeclaredTag.Use.values()) {
            DeclaredTag status = declared("status", use);
            refused(() -> write(use, Optional.empty(), status), DocumentsException.Reason.SCOPE_LOCKED);
        }
        verify(documents, never()).lock(any(), any(), any());
    }

    private Tagged write(DeclaredTag.Use use, Optional<String> onSection, DeclaredTag tag) {
        return use == DeclaredTag.Use.ATTACH
            ? service.tagAttach(SCOPE, WRITER, "default", "guide", onSection, tag)
            : service.tagDetach(SCOPE, WRITER, "default", "guide", onSection, tag);
    }

    private DeclaredTag declared(String token, DeclaredTag.Use use) {
        Tag entry = tag(SCOPE_ID, token, false);
        when(scopes.tag(SCOPE_ID, token)).thenReturn(Optional.of(entry));
        return service.vocabulary(SCOPE, SCOPE_ID, token, use);
    }

    private static Tag tag(UUID scopeId, String token, boolean withdrawn) {
        Tag tag = mock(Tag.class);
        when(tag.scopeId()).thenReturn(scopeId);
        when(tag.token()).thenReturn(token);
        when(tag.withdrawn()).thenReturn(withdrawn);
        return tag;
    }

    private static void refused(ThrowingCallable call, DocumentsException.Reason reason) {
        assertThatThrownBy(call).isInstanceOfSatisfying(DocumentsException.class,
            refused -> assertThat(refused.reason()).isEqualTo(reason));
    }
}
