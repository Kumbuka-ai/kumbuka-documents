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
import jakarta.persistence.EntityManager;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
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
import static org.mockito.Mockito.when;

/**
 * The write of the machine-maintained fields against mocked repositories and
 * a store of fields held in memory, with a clock the test moves (REA-0001 A2,
 * A3; the concept of the documents, section 4): a derive lays a field down
 * with the caller as its writer, the model, the node, the input version and
 * the time of the clock, witnessed false; a repeat with the same value,
 * model, node and input version writes nothing, its time included; a new
 * value, model, node or input version writes the field anew; an empty value
 * deletes it, and deleting one the object lacks writes nothing; an input
 * version above the version of the object is refused, one below it is taken
 * and stale at once; the document and the section each keep their own fields;
 * the object never moves; a locked scope, a document in the trash and an
 * archived or a protected section refuse the call before anything is written.
 * The paths through the store are the integration tests'.
 */
class DeriveServiceModuleTest {

    private static final Instant LAID = Instant.parse("2026-12-22T06:00:00.000001Z");
    private static final Instant NOW = Instant.parse("2026-12-22T08:00:00.000001Z");
    private static final UUID SCOPE_ID = UUID.fromString("00000000-0000-4000-8000-000000000010");
    private static final String SCOPE = "probe-documents";
    private static final String WRITER = "probe-writer";

    private final DocumentRepository documents = mock(DocumentRepository.class);
    private final SectionRepository sections = mock(SectionRepository.class);
    private final ScopeAccessRepository scopes = mock(ScopeAccessRepository.class);
    private final Fields fields = new Fields();
    private final Moving clock = new Moving(NOW);
    private final Scope scope = mock(Scope.class);
    private final DocumentService service = new DocumentService(documents, sections, mock(EdgeRepository.class),
        mock(IdempotencyRepository.class), scopes, mock(TagAttachmentRepository.class), fields,
        mock(FolderRepository.class), mock(SchemaRepository.class), CommunityFieldValues.of(),
        mock(TenantContext.class), clock);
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
    void a_derive_lays_down_the_fields_of_a_document_with_their_provenance_and_moves_nothing_of_it() {
        Derived derived = derive(Optional.empty(), Derivation.of(Optional.of(Optional.of("A summary.")),
            Optional.of(Optional.of(List.of("alpha", "zeta"))), "model-a", Optional.of("node-1"), 1));

        assertThat(fields.inserts).isEqualTo(2);
        assertThat(derived).isInstanceOfSatisfying(DocumentView.class, view -> {
            assertThat(view.version()).isEqualTo(1);
            assertThat(view.conflictToken()).as("the token of the document stays").isEqualTo(LAID);
            assertThat(view.updatedAt()).isEqualTo(LAID);
            assertThat(view.derived()).extracting(DerivedField::name).containsExactlyInAnyOrder("summary",
                "tag_suggestions");
            DerivedField summary = field(view.derived(), "summary");
            assertThat(summary.value()).isEqualTo("A summary.");
            assertThat(summary.stale()).isFalse();
            assertThat(summary.writtenBy()).isEqualTo(WRITER);
            assertThat(summary.model()).isEqualTo("model-a");
            assertThat(summary.node()).contains("node-1");
            assertThat(summary.witnessed()).as("the platform witnesses no call of a model in this edition").isFalse();
            assertThat(summary.writtenAt()).isEqualTo(NOW);
            assertThat(summary.inputVersion()).isEqualTo(1);
            assertThat(field(view.derived(), "tag_suggestions").value()).isEqualTo(List.of("alpha", "zeta"));
            assertThat(view.fields()).containsKey("derived").containsEntry("version", 1L);
            assertThat(view.summary()).as("the authored summary stays as it was").isEmpty();
        });
        verify(documents, never()).save(any());
        assertThat(fields.ofSection(section.id())).as("the section takes nothing of its document").isEmpty();
    }

    @Test
    void a_repeat_writes_nothing_and_a_new_value_model_node_or_input_version_writes_anew() {
        Derivation first = summary("A summary.", "model-a", Optional.empty(), 1);
        derive(Optional.of("intro"), first);
        clock.now = NOW.plus(1, ChronoUnit.MINUTES);
        derive(Optional.of("intro"), first);
        assertThat(fields.inserts).isEqualTo(1);
        assertThat(fields.saves).as("a repeat writes nothing").isZero();
        assertThat(only(fields.ofSection(section.id())).writtenAt()).as("not even the time").isEqualTo(NOW);

        for (Derivation changed : List.of(summary("Another summary.", "model-a", Optional.empty(), 1),
                summary("Another summary.", "model-b", Optional.empty(), 1),
                summary("Another summary.", "model-b", Optional.of("node-2"), 1))) {
            derive(Optional.of("intro"), changed);
        }
        assertThat(fields.saves).isEqualTo(3);
        MachineField written = only(fields.ofSection(section.id()));
        assertThat(written.value()).isEqualTo("Another summary.");
        assertThat(written.model()).isEqualTo("model-b");
        assertThat(written.node()).contains("node-2");
        assertThat(written.writtenAt()).isEqualTo(clock.now);
        verify(sections, never()).save(any());
    }

    @Test
    void an_empty_value_deletes_the_field_and_deleting_an_absent_one_writes_nothing() {
        derive(Optional.empty(), summary("A summary.", "model-a", Optional.empty(), 1));
        Derivation deleted = Derivation.of(Optional.of(Optional.empty()), Optional.of(Optional.empty()), "model-a",
            Optional.empty(), 1);
        Derived after = derive(Optional.empty(), deleted);
        assertThat(fields.deletes).isEqualTo(1);
        assertThat(after.derived()).isEmpty();
        assertThat(((DocumentView) after).fields()).doesNotContainKey("derived");
        derive(Optional.empty(), deleted);
        assertThat(fields.deletes).as("nothing left to delete").isEqualTo(1);
    }

    @Test
    void an_input_version_above_the_object_is_refused_and_one_below_it_is_stale_at_once() {
        refusedWith(() -> derive(Optional.empty(), summary("A summary.", "m", Optional.empty(), 2)),
            DocumentsException.Reason.ARGUMENT_INVALID);
        refusedWith(() -> derive(Optional.of("intro"), summary("A summary.", "m", Optional.empty(), 2)),
            DocumentsException.Reason.ARGUMENT_INVALID);
        assertThat(fields.inserts).isZero();

        document.change(new DocumentEdit(Optional.of("Another title"), Optional.empty(), Optional.empty()), false,
            new Stamp(WRITER, NOW));
        Derived stale = derive(Optional.empty(), summary("A summary.", "m", Optional.empty(), 1));
        assertThat(only(stale.derived()).stale()).as("the document is at version 2").isTrue();
        Derived current = derive(Optional.empty(), summary("A summary.", "m", Optional.empty(), 2));
        assertThat(only(current.derived()).stale()).isFalse();
        Derived onSection = derive(Optional.of("intro"), summary("A summary.", "m", Optional.empty(), 1));
        assertThat(only(onSection.derived()).stale()).as("the input of a section is its own version").isFalse();
    }

    @Test
    void a_locked_scope_a_trashed_document_and_an_archived_or_protected_section_refuse_the_call() {
        Derivation derivation = summary("A summary.", "m", Optional.empty(), 1);
        section.curate(new SectionCuration(Optional.of(Availability.ARCHIVED), Optional.empty(), Optional.empty()),
            new Stamp(WRITER, LAID));
        refusedWith(() -> derive(Optional.of("intro"), derivation), DocumentsException.Reason.TRANSITION_REFUSED);
        section.curate(new SectionCuration(Optional.of(Availability.ACTIVE), Optional.empty(), Optional.empty()),
            new Stamp(WRITER, LAID));
        section.protect(new Stamp(WRITER, LAID));
        refusedWith(() -> derive(Optional.of("intro"), derivation), DocumentsException.Reason.TRANSITION_REFUSED);
        section.unprotect(new Stamp(WRITER, LAID));
        document.trash(new Stamp(WRITER, LAID));
        refusedWith(() -> derive(Optional.empty(), derivation), DocumentsException.Reason.TRANSITION_REFUSED);
        refusedWith(() -> derive(Optional.of("intro"), derivation), DocumentsException.Reason.TRANSITION_REFUSED);
        document.restore(new Stamp(WRITER, LAID));
        when(scope.locked()).thenReturn(true);
        refusedWith(() -> derive(Optional.empty(), derivation), DocumentsException.Reason.SCOPE_LOCKED);
        assertThat(fields.inserts + fields.saves + fields.deletes).as("nothing written").isZero();
    }

    @Test
    void a_read_shows_the_fields_with_their_provenance_and_a_node_only_where_one_was_stated() {
        when(documents.find(SCOPE_ID, "default", "guide")).thenReturn(Optional.of(document));
        when(sections.find(document.id(), "intro")).thenReturn(Optional.of(section));
        assertThat(service.read(SCOPE, SCOPE_ID, "default", "guide").fields()).doesNotContainKey("derived");
        derive(Optional.empty(), summary("A summary.", "model-a", Optional.empty(), 1));
        derive(Optional.of("intro"), summary("The intro.", "model-a", Optional.of("node-1"), 1));

        Map<String, Object> shown = service.read(SCOPE, SCOPE_ID, "default", "guide").fields();
        assertThat(shown).containsKey("derived");
        Map<String, Object> summary = member(member(shown, "derived"), "summary");
        assertThat(summary).containsOnlyKeys("value", "stale", "provenance").containsEntry("stale", false);
        assertThat(member(summary, "provenance")).as("no node stated, none shown")
            .containsOnlyKeys("written_by", "model", "witnessed", "written_at", "input_version");
        SectionView read = service.readSection(SCOPE, SCOPE_ID, "default", "guide", "intro");
        assertThat(only(read.derived()).node()).contains("node-1");
        assertThat(only(read.derived()).value()).isEqualTo("The intro.");
    }

    private Derived derive(Optional<String> onSection, Derivation derivation) {
        return service.derive(SCOPE, WRITER, "default", "guide", onSection, derivation);
    }

    private static Derivation summary(String text, String model, Optional<String> node, long inputVersion) {
        return Derivation.of(Optional.of(Optional.of(text)), Optional.empty(), model, node, inputVersion);
    }

    private static DerivedField field(List<DerivedField> fields, String name) {
        return fields.stream().filter(field -> field.name().equals(name)).findFirst().orElseThrow();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> member(Map<String, Object> map, String name) {
        return (Map<String, Object>) map.get(name);
    }

    private static <T> T only(List<T> items) {
        assertThat(items).hasSize(1);
        return items.get(0);
    }

    private static void refusedWith(ThrowingCallable call, DocumentsException.Reason reason) {
        assertThatThrownBy(call).isInstanceOfSatisfying(DocumentsException.class,
            refused -> assertThat(refused.reason()).isEqualTo(reason));
    }

    /** The machine fields held in memory, as the repository holds them in the store, with its writes counted. */
    private static final class Fields extends MachineFieldRepository {

        private final List<MachineField> rows = new ArrayList<>();
        private int inserts;
        private int saves;
        private int deletes;

        Fields() {
            super(mock(EntityManager.class));
        }

        @Override
        public List<MachineField> ofDocument(UUID documentId) {
            return rows.stream().filter(row -> row.documentId().equals(Optional.of(documentId))).toList();
        }

        @Override
        public List<MachineField> ofSection(UUID sectionId) {
            return rows.stream().filter(row -> row.sectionId().equals(Optional.of(sectionId))).toList();
        }

        @Override
        public void insert(MachineField field) {
            rows.add(field);
            inserts++;
        }

        @Override
        public void save(MachineField field) {
            saves++;
        }

        @Override
        public void delete(MachineField field) {
            rows.remove(field);
            deletes++;
        }
    }

    /** A clock the test moves. */
    private static final class Moving extends Clock {

        private Instant now;

        Moving(Instant now) {
            this.now = now;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
