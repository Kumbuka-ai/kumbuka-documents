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

import java.lang.reflect.Field;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Who laid a document or a section down and who changed it last through this
 * service, against mocked repositories with the clock standing still (the
 * concept of the documents, section 4, "Platform fields"), with two subjects
 * of one tenant, {@value #A} and {@value #B}. Every expected subject is a
 * literal; the paths through the store are the integration tests'.
 *
 * <p>Laying down. A create by {@value #A} makes {@value #A} the
 * {@code creator} and the {@code contributor} of the document, on the view
 * and on its {@code fields}, the two members right after {@code updated_at}.
 * A write by {@value #B} that lays a section down on the document of
 * {@value #A} makes {@value #B} the {@code creator} and the
 * {@code contributor} of the new section, on its {@code fields}, and
 * {@value #B} the {@code contributor} of the document, whose {@code creator}
 * stays {@value #A} and whose {@code updated_at} moves, on the entity.
 *
 * <p>Changes with effect. On the objects {@value #A} laid down, these calls
 * of {@value #B} make {@value #B} the {@code contributor}, leave {@value #A}
 * the {@code creator} and move {@code updated_at}, each asserted on the entity
 * and on {@code fields} of the answer: on the document an edit with effect, a
 * new order, a remove, a trash (whose answer names {@value #B} under
 * {@code trashed_by} as well) and a restore; on the section a write in place
 * of the body or of the title alone (the title alone moves no version), a
 * curate with effect, a protect and an unprotect of a protected section. A write in place leaves
 * {@code contributor} and {@code updated_at} of the document as they stand,
 * and a new order those of the sections, each asserted on the entity.
 *
 * <p>Calls without effect. These calls of {@value #B} leave {@value #A} the
 * {@code contributor} and {@code updated_at} as they stand, asserted on the
 * entity and on {@code fields} of the answer: an edit, a write and a curate
 * without effect, an unprotect of a section that is not protected, and the
 * repetition of an idempotency key of {@value #B} on create, which answers the
 * document of {@value #A}. Derive, tag_attach and tag_detach by {@value #B},
 * each on the document and on the section, leave them so as well, asserted on
 * the entities after all six calls and on the answers of tag_detach. A
 * protect by {@value #A} of a section {@value #B} has protected leaves
 * {@value #B} the {@code contributor} and {@code updated_at} as the protect of
 * {@value #B} set them, asserted on {@code fields} of the answer.
 *
 * <p>Before V7. A document and a section whose {@code creator} and
 * {@code contributor} are empty, as rows laid down before V7 are: the
 * document shows neither member in its {@code fields}; after a write in place
 * of the body and an edit with effect by {@value #B}, both carry {@value #B} as
 * {@code contributor} and no {@code creator}, on the entities and on
 * {@code fields} of the answers, which lack the member {@code creator}
 * (C7.2).
 */
class CreatorContributorModuleTest {

    private static final String A = "probe-writer";
    private static final String B = "probe-second";
    private static final Instant NOW = Instant.parse("2026-12-24T08:00:00.000001Z");
    private static final Instant LAID = Instant.parse("2026-12-24T06:00:00.000001Z");
    private static final UUID SCOPE_ID = UUID.fromString("00000000-0000-4000-8000-000000000010");
    private static final String SCOPE = "probe-documents";
    private static final Optional<CallFacts> DIRECT = Optional.of(new CallFacts(false, true));
    private static final DocumentDraft DRAFT = new DocumentDraft("default", "guide", "The guide", "How to begin",
        "en");

    private final DocumentRepository documents = mock(DocumentRepository.class);
    private final SectionRepository sections = mock(SectionRepository.class);
    private final IdempotencyRepository keys = mock(IdempotencyRepository.class);
    private final ScopeAccessRepository scopes = mock(ScopeAccessRepository.class);
    private final TagAttachmentRepository tags = mock(TagAttachmentRepository.class);
    private final Scope scope = mock(Scope.class);
    private final DocumentService service = new DocumentService(documents, sections, mock(EdgeRepository.class),
        keys, scopes, tags, mock(MachineFieldRepository.class), mock(FolderRepository.class),
        mock(SchemaRepository.class),
        CommunityFieldValues.of(), mock(TenantContext.class), Clock.fixed(NOW, ZoneOffset.UTC));
    private final Document document = new Document(UUID.randomUUID(), SCOPE_ID, DRAFT, new Stamp(A, LAID));
    private final Section section = new Section(UUID.randomUUID(), document, "intro", 1, "Intro", "Body",
        new Stamp(A, LAID));

    @BeforeEach
    void anOpenScopeADocumentAndASectionLaidDownByA() {
        when(scope.id()).thenReturn(SCOPE_ID);
        when(scopes.stateNow(SCOPE_ID)).thenReturn(ScopeState.WRITABLE);
        when(scopes.find(SCOPE)).thenReturn(Optional.of(scope));
        when(documents.insert(any())).thenAnswer(call -> call.getArgument(0));
        when(sections.insert(any())).thenAnswer(call -> call.getArgument(0));
        when(documents.lock(SCOPE_ID, "default", "guide")).thenReturn(Optional.of(document));
        when(documents.find(SCOPE_ID, "default", "guide")).thenReturn(Optional.of(document));
        when(sections.lock(document.id(), "intro")).thenReturn(Optional.of(section));
        when(sections.find(document.id(), "intro")).thenReturn(Optional.of(section));
    }

    @Test
    void a_create_makes_its_caller_creator_and_contributor() {
        when(documents.find(SCOPE_ID, "default", "guide")).thenReturn(Optional.empty());

        DocumentView created = service.create(SCOPE, A, DRAFT, Optional.empty());

        assertThat(created.creator()).contains("probe-writer");
        assertThat(created.contributor()).contains("probe-writer");
        assertThat(created.fields()).containsEntry("creator", "probe-writer")
            .containsEntry("contributor", "probe-writer");
        assertThat(keysAfterUpdatedAt(created.fields())).containsExactly("creator", "contributor");
    }

    @Test
    void an_edit_with_effect_makes_its_caller_the_contributor_of_the_document() {
        DocumentView edited = service.edit(SCOPE, B, "default", "guide", Optional.of(LAID.toString()),
            new DocumentEdit(Optional.of("Another title"), Optional.empty(), Optional.empty()), Optional.empty());

        assertMoved(edited.fields(), document.creator(), document.contributor(), document.updatedAt());
    }

    @Test
    void an_edit_without_effect_moves_no_contributor() {
        DocumentView edited = service.edit(SCOPE, B, "default", "guide", Optional.of(LAID.toString()),
            new DocumentEdit(Optional.of("The guide"), Optional.empty(), Optional.empty()), Optional.empty());

        assertStayed(edited.fields(), document.creator(), document.contributor(), document.updatedAt());
    }

    @Test
    void a_new_order_makes_the_caller_contributor_of_the_document_and_of_no_section() {
        Section second = new Section(UUID.randomUUID(), document, "second", 2, "Second", "Body", new Stamp(A, LAID));
        when(sections.lockOutline(document.id())).thenReturn(List.of(section, second));

        DocumentView edited = service.edit(SCOPE, B, "default", "guide", Optional.of(LAID.toString()),
            new DocumentEdit(Optional.empty(), Optional.empty(), Optional.empty(),
                Optional.of(List.of("second", "intro"))), Optional.empty());

        assertMoved(edited.fields(), document.creator(), document.contributor(), document.updatedAt());
        for (Section placed : List.of(section, second)) {
            assertThat(placed.contributor()).as(placed.slug()).contains("probe-writer");
            assertThat(placed.updatedAt()).as(placed.slug()).isEqualTo(LAID);
        }
    }

    @Test
    void a_write_laying_a_section_down_makes_the_caller_its_creator_and_contributor_and_that_of_the_document() {
        SectionWritten written = service.write(SCOPE, B, "default", "guide", "fresh", Optional.empty(),
            new SectionWrite(Optional.of("Fresh"), Optional.of("Body"), BodyReferences.NONE), Optional.empty());

        assertThat(written.created()).isTrue();
        Map<String, Object> fields = written.section().fields(false);
        assertThat(fields).containsEntry("creator", "probe-second").containsEntry("contributor", "probe-second")
            .containsEntry("updated_at", NOW);
        assertThat(keysAfterUpdatedAt(fields)).containsExactly("creator", "contributor");
        assertThat(document.creator()).as("the document keeps its creator").contains("probe-writer");
        assertThat(document.contributor()).contains("probe-second");
        assertThat(document.updatedAt()).isEqualTo(NOW);
    }

    @Test
    void a_write_in_place_with_effect_makes_the_caller_contributor_of_the_section_alone() {
        SectionWritten written = writeInPlace(B, "Another body");

        assertMoved(written.section().fields(false), section.creator(), section.contributor(), section.updatedAt());
        assertThat(document.contributor()).as("the document is not touched").contains("probe-writer");
        assertThat(document.updatedAt()).isEqualTo(LAID);
    }

    @Test
    void a_write_in_place_that_changes_the_title_alone_moves_the_contributor_of_the_section_and_not_its_version() {
        SectionWritten written = service.write(SCOPE, B, "default", "guide", "intro", Optional.of(LAID.toString()),
            new SectionWrite(Optional.of("Another title"), Optional.empty(), BodyReferences.NONE), Optional.empty());

        assertMoved(written.section().fields(false), section.creator(), section.contributor(), section.updatedAt());
        assertThat(section.version()).as("the title alone moves no version").isEqualTo(1);
        assertThat(document.contributor()).as("the document is not touched").contains("probe-writer");
        assertThat(document.updatedAt()).isEqualTo(LAID);
    }

    @Test
    void a_write_without_effect_moves_no_contributor() {
        SectionWritten written = writeInPlace(B, "Body");

        assertStayed(written.section().fields(false), section.creator(), section.contributor(),
            section.updatedAt());
        assertThat(document.contributor()).contains("probe-writer");
    }

    @Test
    void a_remove_makes_the_caller_contributor_of_the_document() {
        DocumentView after = service.remove(SCOPE, B, "default", "guide", "intro", Optional.of(LAID.toString()),
            Optional.empty());

        assertMoved(after.fields(), document.creator(), document.contributor(), document.updatedAt());
    }

    @Test
    void a_curate_with_effect_moves_the_contributor_and_one_without_effect_does_not() {
        SectionView unchanged = service.curate(SCOPE, B, "default", "guide", "intro", Optional.of(LAID.toString()),
            new SectionCuration(Optional.of(Availability.ACTIVE), Optional.empty(), Optional.empty()),
            Optional.empty());
        assertStayed(unchanged.fields(false), section.creator(), section.contributor(), section.updatedAt());

        SectionView curated = service.curate(SCOPE, B, "default", "guide", "intro", Optional.of(LAID.toString()),
            new SectionCuration(Optional.of(Availability.INACTIVE), Optional.empty(), Optional.empty()),
            Optional.empty());
        assertMoved(curated.fields(false), section.creator(), section.contributor(), section.updatedAt());
    }

    @Test
    void a_protect_moves_the_contributor_and_one_of_a_protected_section_does_not() {
        SectionView protectedOnce = service.protect(SCOPE, B, "default", "guide", "intro",
            Optional.of(LAID.toString()), Optional.empty());
        assertMoved(protectedOnce.fields(false), section.creator(), section.contributor(), section.updatedAt());

        SectionView again = service.protect(SCOPE, A, "default", "guide", "intro",
            Optional.of(protectedOnce.token()), Optional.empty());
        assertThat(again.fields(false)).as("already protected: nothing moves")
            .containsEntry("contributor", "probe-second").containsEntry("updated_at", NOW);
    }

    @Test
    void a_trash_makes_the_caller_contributor_and_trashed_by() {
        DocumentView trashed = service.trash(SCOPE, B, "default", "guide", Optional.of(LAID.toString()),
            Optional.empty());

        assertMoved(trashed.fields(), document.creator(), document.contributor(), document.updatedAt());
        assertThat(trashed.fields()).containsEntry("trashed_by", "probe-second");
    }

    @Test
    void a_restore_makes_the_caller_contributor() {
        document.trash(new Stamp(A, LAID));

        DocumentView restored = service.restore(SCOPE, B, "default", "guide", Optional.of(LAID.toString()),
            Optional.empty(), DIRECT);

        assertMoved(restored.fields(), document.creator(), document.contributor(), document.updatedAt());
    }

    @Test
    void an_unprotect_makes_the_caller_contributor() {
        section.protect(new Stamp(A, LAID));

        SectionView lifted = service.unprotect(SCOPE, B, "default", "guide", "intro", Optional.of(LAID.toString()),
            Optional.empty(), DIRECT);

        assertMoved(lifted.fields(false), section.creator(), section.contributor(), section.updatedAt());
    }

    @Test
    void an_unprotect_of_a_section_that_is_not_protected_moves_nothing() {
        SectionView unchanged = service.unprotect(SCOPE, B, "default", "guide", "intro",
            Optional.of(LAID.toString()), Optional.empty(), DIRECT);

        assertStayed(unchanged.fields(false), section.creator(), section.contributor(), section.updatedAt());
    }

    @Test
    void a_repeated_idempotency_key_answers_the_first_object_and_moves_no_contributor() {
        IdempotencyKey spent = new IdempotencyKey(SCOPE_ID, B, "key-1", DRAFT.fingerprint(SCOPE), document.id(),
            LAID);
        when(keys.spent(B, "key-1")).thenReturn(Optional.of(spent));
        when(documents.find(SCOPE_ID, document.id())).thenReturn(Optional.of(document));

        DocumentView answered = service.create(SCOPE, B, DRAFT, Optional.of("key-1"));

        assertStayed(answered.fields(), document.creator(), document.contributor(), document.updatedAt());
    }

    @Test
    void derive_tag_attach_and_tag_detach_move_no_contributor() {
        service.derive(SCOPE, B, "default", "guide", Optional.empty(), Derivation.of(
            Optional.of(Optional.of("A summary.")), Optional.empty(), "model-a", Optional.empty(), 1));
        service.derive(SCOPE, B, "default", "guide", Optional.of("intro"), Derivation.of(
            Optional.of(Optional.of("The intro.")), Optional.empty(), "model-a", Optional.empty(), 1));
        Tag status = tag("status");
        when(scopes.tag(SCOPE_ID, "status")).thenReturn(Optional.of(status));
        DeclaredTag attach = service.vocabulary(SCOPE, SCOPE_ID, "status", DeclaredTag.Use.ATTACH);
        service.tagAttach(SCOPE, B, "default", "guide", Optional.empty(), attach);
        service.tagAttach(SCOPE, B, "default", "guide", Optional.of("intro"), attach);
        when(tags.onDocument(document.id(), "status")).thenReturn(Optional.of(mock(TagAttachment.class)));
        when(tags.onSection(section.id(), "status")).thenReturn(Optional.of(mock(TagAttachment.class)));
        DeclaredTag detach = service.vocabulary(SCOPE, SCOPE_ID, "status", DeclaredTag.Use.DETACH);
        Tagged onDocument = service.tagDetach(SCOPE, B, "default", "guide", Optional.empty(), detach);
        Tagged onSection = service.tagDetach(SCOPE, B, "default", "guide", Optional.of("intro"), detach);

        assertThat(onDocument).isInstanceOfSatisfying(DocumentView.class, view ->
            assertStayed(view.fields(), document.creator(), document.contributor(), document.updatedAt()));
        assertThat(onSection).isInstanceOfSatisfying(SectionView.class, view ->
            assertStayed(view.fields(false), section.creator(), section.contributor(), section.updatedAt()));
    }

    @Test
    void an_object_laid_down_before_v7_takes_a_contributor_on_its_next_change_and_keeps_no_creator()
            throws ReflectiveOperationException {
        for (Object laidBefore : List.of(document, section)) {
            set(laidBefore, "creator", null);
            set(laidBefore, "contributor", null);
        }
        assertThat(DocumentView.of(SCOPE, document, List.of()).fields()).as("before the change")
            .doesNotContainKeys("creator", "contributor");

        SectionWritten written = writeInPlace(B, "Another body");
        DocumentView edited = service.edit(SCOPE, B, "default", "guide", Optional.of(LAID.toString()),
            new DocumentEdit(Optional.of("Another title"), Optional.empty(), Optional.empty()), Optional.empty());

        assertThat(section.creator()).isEmpty();
        assertThat(section.contributor()).contains("probe-second");
        assertThat(written.section().fields(false)).doesNotContainKey("creator")
            .containsEntry("contributor", "probe-second");
        assertThat(document.creator()).isEmpty();
        assertThat(document.contributor()).contains("probe-second");
        assertThat(edited.fields()).doesNotContainKey("creator").containsEntry("contributor", "probe-second");
    }

    private SectionWritten writeInPlace(String caller, String body) {
        return service.write(SCOPE, caller, "default", "guide", "intro", Optional.of(LAID.toString()),
            new SectionWrite(Optional.empty(), Optional.of(body), BodyReferences.NONE), Optional.empty());
    }

    /** The entity and its answer name A as creator and B as contributor, at the time of the clock. */
    private static void assertMoved(Map<String, Object> fields, Optional<String> creator,
                                    Optional<String> contributor, Instant updatedAt) {
        assertThat(creator).as("the creator of the entity").contains("probe-writer");
        assertThat(contributor).as("the contributor of the entity").contains("probe-second");
        assertThat(updatedAt).as("updated_at of the entity").isEqualTo(NOW);
        assertThat(fields).containsEntry("creator", "probe-writer").containsEntry("contributor", "probe-second")
            .containsEntry("updated_at", NOW);
    }

    /** The entity and its answer name A as creator and contributor, at the time it was laid down. */
    private static void assertStayed(Map<String, Object> fields, Optional<String> creator,
                                     Optional<String> contributor, Instant updatedAt) {
        assertThat(creator).as("the creator of the entity").contains("probe-writer");
        assertThat(contributor).as("the contributor of the entity").contains("probe-writer");
        assertThat(updatedAt).as("updated_at of the entity").isEqualTo(LAID);
        assertThat(fields).containsEntry("creator", "probe-writer").containsEntry("contributor", "probe-writer")
            .containsEntry("updated_at", LAID);
    }

    /** The two names that follow {@code updated_at} in the order of {@code fields}. */
    private static List<String> keysAfterUpdatedAt(Map<String, Object> fields) {
        List<String> names = List.copyOf(fields.keySet());
        int at = names.indexOf("updated_at");
        return names.subList(at + 1, at + 3);
    }

    private static Tag tag(String token) {
        Tag tag = mock(Tag.class);
        when(tag.scopeId()).thenReturn(SCOPE_ID);
        when(tag.token()).thenReturn(token);
        return tag;
    }

    /** Sets a column past the verb that sets it. */
    private static void set(Object target, String field, Object value) throws ReflectiveOperationException {
        Field declared = target.getClass().getDeclaredField(field);
        declared.setAccessible(true);
        declared.set(target, value);
    }
}
