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
import org.mockito.InOrder;

import java.lang.reflect.Field;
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
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The rules of the domain service for sections against mocked repositories,
 * with the clock standing still (REA-0001 S6, D7, S12): a write on a free
 * address lays the section down at the end of the outline and moves the time
 * and the token of the document and not its version; a write in place has
 * three outcomes, each asserted on the version, the time and the token; the
 * locks of the trash, the archive and the protection; the conflict token on a
 * free address; a remove and its effect on the document; the order of an
 * edit; and the order of the locks, the document before the section. The
 * states trashed, archived and protected are set on the objects here by
 * reflection, past the verbs that set them, so that each test holds the call
 * it names alone. The paths through the store are the integration tests'.
 */
class SectionServiceModuleTest {

    private static final Instant NOW = Instant.parse("2026-12-14T06:00:00.123456789Z");
    private static final Instant MICROS = NOW.truncatedTo(ChronoUnit.MICROS);
    private static final Instant LAID = Instant.parse("2026-12-14T05:00:00.000001Z");
    private static final UUID SCOPE_ID = UUID.fromString("00000000-0000-4000-8000-000000000010");
    private static final String SCOPE = "probe-documents";
    private static final String WRITER = "probe-writer";

    private final DocumentRepository documents = mock(DocumentRepository.class);
    private final SectionRepository sections = mock(SectionRepository.class);
    private final IdempotencyRepository keys = mock(IdempotencyRepository.class);
    private final ScopeAccessRepository scopes = mock(ScopeAccessRepository.class);
    private final Scope scope = mock(Scope.class);
    private final DocumentService service = new DocumentService(documents, sections, mock(EdgeRepository.class), keys,
        scopes, mock(TagAttachmentRepository.class),
            mock(MachineFieldRepository.class), mock(FolderRepository.class),
            mock(SchemaRepository.class), CommunityFieldValues.of(), mock(TenantContext.class),
        Clock.fixed(NOW, ZoneOffset.UTC));
    private final Document document = new Document(UUID.randomUUID(), SCOPE_ID,
        new DocumentDraft("default", "guide", "The guide", "How to begin", "de"), new Stamp(WRITER, LAID));

    @BeforeEach
    void anOpenScopeAndADocument() {
        when(scope.id()).thenReturn(SCOPE_ID);
        when(scopes.stateNow(SCOPE_ID)).thenReturn(ScopeState.WRITABLE);
        when(scopes.find(SCOPE)).thenReturn(Optional.of(scope));
        when(documents.lock(SCOPE_ID, "default", "guide")).thenReturn(Optional.of(document));
        when(sections.insert(any())).thenAnswer(call -> call.getArgument(0));
    }

    @Test
    void a_write_on_a_free_address_appends_the_section_and_moves_the_time_and_the_token_of_the_document_only() {
        when(sections.lastOrdinal(document.id())).thenReturn(3L);

        SectionWritten written = write("intro", Optional.empty(), "Intro", "Some *text*.");

        assertThat(written.created()).isTrue();
        SectionView laid = written.section();
        assertThat(laid.version()).isEqualTo(1);
        assertThat(laid.ordinal()).as("appended after the highest ordinal").isEqualTo(4);
        assertThat(laid.availability()).isEqualTo("active");
        assertThat(laid.guarded()).isFalse();
        assertThat(laid.languageEffective()).as("the language of the document").isEqualTo("de");
        assertThat(laid.token()).isEqualTo(MICROS.toString());
        assertThat(laid.size()).isEqualTo("Some *text*.".length());
        assertThat(document.version()).as("the version of the document stays").isEqualTo(1);
        assertThat(document.updatedAt()).as("the time of the document moves").isEqualTo(MICROS);
        assertThat(document.conflictToken()).as("the token of the document moves").isEqualTo(MICROS);
        verify(documents).save(document);
    }

    @Test
    void a_write_on_a_free_address_needs_title_and_body_and_takes_no_conflict_token() {
        assertThatThrownBy(() -> write("intro", Optional.empty(), "Intro", null))
            .isInstanceOfSatisfying(DocumentsException.class, refused -> {
                assertThat(refused.reason()).isEqualTo(DocumentsException.Reason.ARGUMENT_MISSING);
                assertThat(refused.offenders()).containsExactly("fields.body");
            });
        assertThatThrownBy(() -> write("intro", Optional.empty(), null, "Body"))
            .isInstanceOfSatisfying(DocumentsException.class, refused ->
                assertThat(refused.offenders()).containsExactly("fields.title"));
        assertThatThrownBy(() -> write("intro", Optional.of(LAID.toString()), "Intro", "Body"))
            .isInstanceOfSatisfying(DocumentsException.class, refused -> {
                assertThat(refused.reason()).isEqualTo(DocumentsException.Reason.CONFLICT_TOKEN_STALE);
                assertThat(refused.current()).isEmpty();
                assertThat(refused.currentSection()).isEmpty();
            });
        verify(sections, never()).insert(any());
        assertThat(document.conflictToken()).isEqualTo(LAID);
    }

    @Test
    void a_write_that_changes_nothing_moves_neither_version_nor_time_nor_token() {
        Section standing = standing("intro");

        SectionView written = write("intro", Optional.of(LAID.toString()), "Intro", "Body").section();

        assertThat(written.version()).isEqualTo(1);
        assertThat(written.updatedAt()).isEqualTo(LAID);
        assertThat(written.token()).isEqualTo(LAID.toString());
        verify(sections, never()).save(standing);
        assertThat(document.conflictToken()).as("the document is untouched").isEqualTo(LAID);
    }

    @Test
    void a_changed_body_moves_the_version_the_time_and_the_token() {
        standing("intro");

        SectionView written = write("intro", Optional.of(LAID.toString()), null, "Another body").section();

        assertThat(written.version()).isEqualTo(2);
        assertThat(written.updatedAt()).isEqualTo(MICROS);
        assertThat(written.token()).isEqualTo(MICROS.toString());
        assertThat(written.body()).isEqualTo("Another body");
        assertThat(written.title()).as("a field left out stays").isEqualTo("Intro");
        assertThat(document.version()).isEqualTo(1);
        assertThat(document.conflictToken()).as("the document is untouched").isEqualTo(LAID);
        verify(documents, never()).save(any());
    }

    @Test
    void a_changed_title_alone_moves_the_time_and_the_token_and_not_the_version() {
        standing("intro");

        SectionView written = write("intro", Optional.of(LAID.toString()), "Another title", "Body").section();

        assertThat(written.version()).isEqualTo(1);
        assertThat(written.updatedAt()).isEqualTo(MICROS);
        assertThat(written.token()).isEqualTo(MICROS.toString());
        assertThat(written.title()).isEqualTo("Another title");
        assertThat(document.conflictToken()).as("the document is untouched").isEqualTo(LAID);
    }

    @Test
    void a_write_in_place_needs_the_current_token_and_is_answered_with_the_section_when_it_is_stale() {
        standing("intro");

        assertThatThrownBy(() -> write("intro", Optional.empty(), "New", null))
            .isInstanceOfSatisfying(DocumentsException.class, refused ->
                assertThat(refused.reason()).isEqualTo(DocumentsException.Reason.CONFLICT_TOKEN_MISSING));
        assertThatThrownBy(() -> write("intro", Optional.of("2026-12-14T04:00:00Z"), "New", null))
            .isInstanceOfSatisfying(DocumentsException.class, refused -> {
                assertThat(refused.reason()).isEqualTo(DocumentsException.Reason.CONFLICT_TOKEN_STALE);
                assertThat(refused.currentSection()).map(SectionView::title).contains("Intro");
                assertThat(refused.currentSection()).map(SectionView::token).contains(LAID.toString());
            });
    }

    @Test
    void a_trashed_document_an_archived_and_a_protected_section_take_no_write_and_no_remove() throws Exception {
        Section standing = standing("intro");
        set(standing, "availability", Section.ARCHIVED);
        transitionRefused(() -> write("intro", Optional.of(LAID.toString()), "New", null));
        transitionRefused(() -> remove("intro", LAID.toString()));

        set(standing, "availability", Section.ACTIVE);
        set(standing, "guarded", true);
        transitionRefused(() -> write("intro", Optional.of(LAID.toString()), "New", null));
        transitionRefused(() -> remove("intro", LAID.toString()));

        set(standing, "guarded", false);
        set(document, "existence", Document.TRASHED);
        transitionRefused(() -> write("intro", Optional.of(LAID.toString()), "New", null));
        transitionRefused(() -> write("other", Optional.empty(), "New", "Body"));
        transitionRefused(() -> remove("intro", LAID.toString()));
        verify(sections, never()).save(any());
        verify(sections, never()).delete(any());
        verify(sections, never()).insert(any());
    }

    @Test
    void a_remove_deletes_the_section_and_moves_the_time_and_the_token_of_the_document_and_not_its_version() {
        Section standing = standing("intro");

        DocumentView after = remove("intro", LAID.toString());

        verify(sections).delete(standing);
        assertThat(after.version()).isEqualTo(1);
        assertThat(after.updatedAt()).isEqualTo(MICROS);
        assertThat(after.token()).isEqualTo(MICROS.toString());
    }

    @Test
    void a_remove_needs_the_token_of_the_section_and_an_absent_section_is_not_found() {
        Section standing = standing("intro");
        assertThatThrownBy(() -> service.remove(SCOPE, WRITER, "default", "guide", "intro", Optional.empty(),
                Optional.empty()))
            .isInstanceOfSatisfying(DocumentsException.class, refused ->
                assertThat(refused.reason()).isEqualTo(DocumentsException.Reason.CONFLICT_TOKEN_MISSING));
        assertThatThrownBy(() -> remove("intro", "2026-12-14T04:00:00Z"))
            .isInstanceOfSatisfying(DocumentsException.class, refused ->
                assertThat(refused.currentSection()).map(SectionView::slug).contains("intro"));
        assertThatThrownBy(() -> remove("absent", LAID.toString()))
            .isInstanceOfSatisfying(DocumentsException.class, refused ->
                assertThat(refused.reason()).isEqualTo(DocumentsException.Reason.NOT_FOUND));
        verify(sections, never()).delete(standing);
    }

    @Test
    void the_document_is_locked_before_the_section() {
        standing("intro");

        write("intro", Optional.of(LAID.toString()), "New", null);

        InOrder order = inOrder(documents, sections);
        order.verify(documents).lock(SCOPE_ID, "default", "guide");
        order.verify(sections).lock(document.id(), "intro");
    }

    @Test
    void a_new_order_places_the_sections_without_touching_them_and_is_an_effective_edit() {
        Section first = section("first", 1);
        Section second = section("second", 2);
        Section third = section("third", 3);
        when(sections.lockOutline(document.id())).thenReturn(List.of(first, second, third));

        DocumentView edited = order(List.of("third", "first", "second"));

        assertThat(List.of(third.ordinal(), first.ordinal(), second.ordinal())).containsExactly(1L, 2L, 3L);
        for (Section placed : List.of(first, second, third)) {
            assertThat(placed.version()).as(placed.slug() + ": version").isEqualTo(1);
            assertThat(placed.updatedAt()).as(placed.slug() + ": time").isEqualTo(LAID);
            assertThat(placed.conflictToken()).as(placed.slug() + ": token").isEqualTo(LAID);
        }
        assertThat(edited.version()).as("the rule of an effective edit").isEqualTo(2);
        assertThat(edited.token()).isEqualTo(MICROS.toString());
    }

    @Test
    void the_order_that_stands_is_no_change_and_a_list_that_is_no_permutation_is_refused() {
        Section first = section("first", 1);
        Section second = section("second", 2);
        when(sections.lockOutline(document.id())).thenReturn(List.of(first, second));

        DocumentView same = order(List.of("first", "second"));
        assertThat(same.version()).isEqualTo(1);
        assertThat(same.token()).isEqualTo(LAID.toString());
        verify(documents, never()).save(any());

        for (List<String> wrong : List.of(List.of("first"), List.of("first", "first"),
                List.of("first", "unknown"), List.of("first", "second", "third"))) {
            assertThatThrownBy(() -> order(wrong)).as(wrong.toString())
                .isInstanceOfSatisfying(DocumentsException.class, refused -> {
                    assertThat(refused.reason()).isEqualTo(DocumentsException.Reason.ARGUMENT_INVALID);
                    assertThat(refused.offenders()).containsExactly("fields.order");
                });
        }
        assertThat(List.of(first.ordinal(), second.ordinal())).containsExactly(1L, 2L);
    }

    @Test
    void a_repeated_write_key_answers_the_section_as_it_stands_and_writes_nothing_again() {
        Section standing = standing("intro");
        SectionWrite write = new SectionWrite(Optional.of("Intro"), Optional.of("Body"), BodyReferences.NONE);
        IdempotencyKey spent = new IdempotencyKey(SCOPE_ID, WRITER, "write-1",
            write.fingerprint(SCOPE, "default", "guide", "intro", Optional.empty()), standing.id(), NOW);
        when(keys.spent(WRITER, "write-1")).thenReturn(Optional.of(spent));
        when(sections.find(standing.id())).thenReturn(Optional.of(standing));
        when(documents.find(SCOPE_ID, document.id())).thenReturn(Optional.of(document));

        SectionWritten answered = service.write(SCOPE, WRITER, "default", "guide", "intro", Optional.empty(), write,
            Optional.of("write-1"));

        assertThat(answered.created()).as("a write without a token lays the section down").isTrue();
        assertThat(answered.section().id()).isEqualTo(standing.id());
        verify(documents, never()).lock(any(), any(), any());
        assertThat(write.fingerprint(SCOPE, "default", "guide", "intro", Optional.empty()))
            .isNotEqualTo(write.fingerprint(SCOPE, "default", "guide", "intro", Optional.of(LAID.toString())));
    }

    private SectionWritten write(String section, Optional<String> token, String title, String body) {
        return service.write(SCOPE, WRITER, "default", "guide", section, token,
            new SectionWrite(Optional.ofNullable(title), Optional.ofNullable(body),
            BodyReferences.NONE), Optional.empty());
    }

    private DocumentView remove(String section, String token) {
        return service.remove(SCOPE, WRITER, "default", "guide", section, Optional.of(token), Optional.empty());
    }

    private DocumentView order(List<String> order) {
        return service.edit(SCOPE, WRITER, "default", "guide", Optional.of(LAID.toString()),
            new DocumentEdit(Optional.empty(), Optional.empty(), Optional.empty(), Optional.of(order)),
            Optional.empty());
    }

    /** A section of the document that stands and is locked: title Intro, body Body, laid down at LAID. */
    private Section standing(String slug) {
        Section standing = section(slug, 1);
        when(sections.lock(document.id(), slug)).thenReturn(Optional.of(standing));
        return standing;
    }

    private Section section(String slug, long ordinal) {
        return new Section(UUID.randomUUID(), document, slug, ordinal, "Intro", "Body", new Stamp(WRITER, LAID));
    }

    private static void transitionRefused(Runnable call) {
        assertThatThrownBy(call::run).isInstanceOfSatisfying(DocumentsException.class, refused ->
            assertThat(refused.reason()).isEqualTo(DocumentsException.Reason.TRANSITION_REFUSED));
    }

    /** Sets a state past the verb that sets it. */
    private static void set(Object target, String field, Object value) throws ReflectiveOperationException {
        Field declared = target.getClass().getDeclaredField(field);
        declared.setAccessible(true);
        declared.set(target, value);
    }
}
