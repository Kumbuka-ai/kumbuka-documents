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

import java.lang.reflect.Field;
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
import static org.mockito.Mockito.when;

/**
 * The raise of a document to the schema version in force of its folder
 * (REA-0002 S4, A3), over the repositories: the whole stock of values after the
 * act checked against that version before anything is written -- the values
 * of the document with its required fields, those of its sections without
 * them --, each refusal with the code and the path of the order and no value;
 * the write in the order the triggers of V10 admit -- the values the call
 * replaces or removes deleted, the version set, the values it sends laid down
 * --; and the refusals of the domain service before the check: the token, the
 * trash, {@code default}, a folder without a schema version, and a document
 * that carries the version in force already. The folder carries the two
 * versions of {@link TwoVersions}, version 2 in force. The codes and paths are
 * the order's literals.
 */
class RaiseModuleTest {

    private static final Instant LAID = Instant.parse("2026-12-28T05:00:00.000001Z");
    private static final Instant NOW = Instant.parse("2026-12-28T06:00:00.123456Z");

    private final DocumentRepository documents = mock(DocumentRepository.class);
    private final SectionRepository sections = mock(SectionRepository.class);
    private final ScopeAccessRepository scopes = mock(ScopeAccessRepository.class);
    private final SchemaRepository schemas = mock(SchemaRepository.class);
    private final FolderRepository folders = mock(FolderRepository.class);
    private final FieldValueRepository rows = mock(FieldValueRepository.class);
    private final Scope scope = mock(Scope.class);
    private final FieldValues values = CommunityFieldValues.of(schemas, rows);
    private final DocumentService service = new DocumentService(documents, sections, mock(EdgeRepository.class),
        mock(IdempotencyRepository.class), scopes, mock(TagAttachmentRepository.class),
        mock(MachineFieldRepository.class), folders, schemas, values, mock(TenantContext.class),
        Clock.fixed(NOW, ZoneOffset.UTC));
    private TwoVersions versions;

    @BeforeEach
    void anOpenScopeAndAFolderWithTwoVersions() {
        versions = new TwoVersions(schemas);
        when(scope.id()).thenReturn(SCOPE);
        when(scopes.stateNow(SCOPE)).thenReturn(ScopeState.WRITABLE);
        when(scopes.find("probe-documents")).thenReturn(Optional.of(scope));
        Folder reports = new Folder(TwoVersions.FOLDER, SCOPE, new FolderDraft("reports", "Reports", "p"), LAID);
        when(folders.share(SCOPE, "reports")).thenReturn(Optional.of(reports));
        when(schemas.inForce(SCOPE, TwoVersions.FOLDER)).thenReturn(Optional.of(versions.second));
    }

    private static SentValues sent(Object... pairs) {
        Map<String, Optional<Object>> fields = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            fields.put((String) pairs[i], Optional.ofNullable(pairs[i + 1]));
        }
        return new SentValues(fields);
    }

    /** A document of version 1 with {@code standing} as its values and none on its sections, locked by the call. */
    private Document standing(StoredValue... standing) {
        Document document = new Document(UUID.randomUUID(), SCOPE, new DocumentDraft("reports", "q4", "Q4", "p",
            "en"), new Stamp("probe-writer", LAID), Optional.of(versions.first.id()));
        when(documents.lock(SCOPE, "reports", "q4")).thenReturn(Optional.of(document));
        when(rows.ofDocument(SCOPE, document.id())).thenReturn(List.of(standing));
        return document;
    }

    private DocumentView raise(SentValues sent) {
        return raised(sent).document();
    }

    private DocumentRaised raised(SentValues sent) {
        return service.raise("probe-documents", "probe-writer", "reports", "q4", Optional.of(LAID.toString()), sent,
            Optional.empty());
    }

    private void refused(Runnable call, DocumentsException.Reason reason, List<String> offenders) {
        assertThatThrownBy(call::run).isInstanceOfSatisfying(DocumentsException.class, refused -> {
            assertThat(refused.reason()).isEqualTo(reason);
            assertThat(refused.offenders()).isEqualTo(offenders);
        });
        verify(documents, never()).raise(any());
        verify(rows, never()).delete(any(), any());
        verify(rows, never()).insert(any());
    }

    @Test
    void a_stored_value_of_a_field_the_version_in_force_withdrew_is_refused_naming_it_on_the_document() {
        standing(stored(versions.status, "open"), stored(versions.old, "kept"));

        assertThatThrownBy(() -> raise(sent("extra", "x"))).isInstanceOfSatisfying(DocumentsException.class,
            refused -> {
                assertThat(refused.reason()).isEqualTo(DocumentsException.Reason.ARGUMENT_UNKNOWN);
                assertThat(refused.offenders()).containsExactly("values.old");
                assertThat(refused.accepts()).contains(List.of("values.status", "values.labels", "values.note",
                    "values.auto", "values.extra"));
            });
        verify(documents, never()).raise(any());
    }

    @Test
    void a_stored_value_of_a_withdrawn_field_on_a_section_is_refused_naming_its_path_below_the_section() {
        Document document = standing(stored(versions.status, "open"));
        when(rows.ofSectionsOfDocument(SCOPE, document.id())).thenReturn(Map.of("intro",
            List.of(stored(versions.old, "kept"))));

        refused(() -> raise(sent("extra", "x")), DocumentsException.Reason.ARGUMENT_UNKNOWN,
            List.of("sections.intro.values.old"));
    }

    @Test
    void a_required_field_of_the_version_in_force_without_a_value_is_refused_as_missing() {
        standing(stored(versions.status, "open"));

        refused(() -> raise(SentValues.NONE), DocumentsException.Reason.ARGUMENT_MISSING, List.of("values.extra"));
    }

    @Test
    void a_choice_the_version_in_force_withdrew_is_refused_on_the_document_and_on_a_section() {
        Document document = standing(stored(versions.status, "parked"));
        when(rows.ofSectionsOfDocument(SCOPE, document.id())).thenReturn(Map.of("intro",
            List.of(stored(versions.status, "parked"))));

        refused(() -> raise(sent("extra", "x")), DocumentsException.Reason.VALUE_UNDECLARED,
            List.of("values.status", "sections.intro.values.status"));
    }

    @Test
    void a_list_of_two_at_a_field_no_longer_many_is_invalid_and_a_list_of_one_stands() {
        standing(stored(versions.status, "open"), stored(versions.labels, "a", "b"));

        refused(() -> raise(sent("extra", "x")), DocumentsException.Reason.ARGUMENT_INVALID,
            List.of("values.labels"));
    }

    @Test
    void a_list_of_one_element_at_a_field_no_longer_many_stands_and_its_rows_are_left_as_they_are() {
        Document document = standing(stored(versions.status, "open"), stored(versions.labels, "a"));

        DocumentView raised = raise(sent("extra", "x"));

        assertThat(raised.version()).isEqualTo(2);
        verify(rows, never()).delete(any(), any());
        assertThat(document.schemaVersionId()).contains(versions.second.id());
    }

    @Test
    void a_required_list_that_stands_empty_is_missing_and_a_single_value_becomes_a_list_of_one() {
        when(schemas.inForce(SCOPE, TwoVersions.FOLDER)).thenReturn(Optional.of(versions.third));
        standing(stored(versions.status, "parked"), stored(versions.labels));
        refused(() -> raise(SentValues.NONE), DocumentsException.Reason.ARGUMENT_MISSING, List.of("values.labels"));

        StoredValue note = stored(versions.note, "single");
        Document document = standing(stored(versions.status, "parked"), stored(versions.labels, "a"), note);
        DocumentView raised = raise(SentValues.NONE);

        assertThat(raised.version()).isEqualTo(2);
        assertThat(document.schemaVersionId()).contains(versions.third.id());
        verify(rows, never()).delete(any(), any());
        verify(rows, never()).insert(any());
        assertThat(raised.fields()).containsEntry("schema_version", 3L);
        assertThat(((Map<?, ?>) raised.fields().get("values")).get("note"))
            .as("the single value stands as a list of one under version 3").isEqualTo(List.of("single"));
    }

    @Test
    void a_name_the_call_sends_that_no_version_declares_is_unknown_and_named_nowhere() {
        standing(stored(versions.status, "open"));

        assertThatThrownBy(() -> raise(sent("extra", "x", "invented7", null)))
            .isInstanceOfSatisfying(DocumentsException.class, refused -> {
                assertThat(refused.reason()).isEqualTo(DocumentsException.Reason.ARGUMENT_UNKNOWN);
                assertThat(refused.offenders()).isEmpty();
                assertThat(refused.accepts()).isPresent();
                assertThat(String.valueOf(refused.accepts().get())).doesNotContain("invented7");
            });
    }

    @Test
    void a_raise_sets_a_new_required_field_and_removes_a_withdrawn_one_deleting_then_raising_then_laying_down() {
        StoredValue old = stored(versions.old, "kept");
        StoredValue status = stored(versions.status, "open");
        Document document = standing(status, old);
        when(rows.ofDocument(SCOPE, document.id())).thenReturn(List.of(status, old), List.of(status,
            stored(versions.extra, "set now")));

        DocumentView raised = raise(sent("extra", "set now", "old", null));

        InOrder order = inOrder(rows, documents);
        order.verify(rows).delete(SCOPE, old.id());
        order.verify(documents).raise(document);
        order.verify(rows).insert(any(FieldValue.class));
        assertThat(document.schemaVersionId()).contains(versions.second.id());
        assertThat(raised.version()).isEqualTo(2);
        assertThat(raised.token()).isEqualTo(NOW.toString());
        assertThat(raised.updatedAt()).isEqualTo(NOW);
        assertThat(raised.fields()).containsEntry("schema_version", 2L);
    }

    @Test
    void a_raise_answers_the_numbers_of_the_versions_before_and_after_and_a_repeated_key_answers_none() {
        standing(stored(versions.status, "open"));
        assertThat(raised(sent("extra", "x")).transition()).as("from version 1 to version 2")
            .contains(new DocumentRaised.Transition(Optional.of(1L), 2L));

        IdempotencyRepository keys = mock(IdempotencyRepository.class);
        DocumentService keyed = new DocumentService(documents, sections, mock(EdgeRepository.class), keys, scopes,
            mock(TagAttachmentRepository.class), mock(MachineFieldRepository.class), folders, schemas, values,
            mock(TenantContext.class), Clock.fixed(NOW, ZoneOffset.UTC));
        Document document = standing(stored(versions.status, "open"));
        when(keys.spent("probe-writer", "raise-key")).thenReturn(Optional.of(new IdempotencyKey(SCOPE,
            "probe-writer", "raise-key", "5:raise15:probe-documents7:reports2:q427:2026-12-28T05:00:00.000001Z",
            document.id(), NOW)));
        when(documents.find(SCOPE, document.id())).thenReturn(Optional.of(document));
        DocumentRaised repeated = keyed.raise("probe-documents", "probe-writer", "reports", "q4",
            Optional.of(LAID.toString()), SentValues.NONE, Optional.of("raise-key"));
        assertThat(repeated.transition()).as("the repetition of the key raises nothing").isEmpty();
        assertThat(repeated.document().id()).isEqualTo(document.id());
    }

    @Test
    void a_document_without_a_schema_version_is_raised_to_the_version_in_force() {
        Document document = new Document(UUID.randomUUID(), SCOPE, new DocumentDraft("reports", "q4", "Q4", "p",
            "en"), new Stamp("probe-writer", LAID));
        when(documents.lock(SCOPE, "reports", "q4")).thenReturn(Optional.of(document));

        raise(sent("extra", "x", "status", "open"));

        verify(documents).raise(document);
        assertThat(document.schemaVersionId()).contains(versions.second.id());
        verify(rows, never()).ofSectionsOfDocument(any(), any());
    }

    @Test
    void the_token_is_required_and_compared_after_the_locks_and_before_the_state_and_the_values() {
        standing(stored(versions.status, "parked"));

        assertThatThrownBy(() -> service.raise("probe-documents", "probe-writer", "reports", "q4", Optional.empty(),
            SentValues.NONE, Optional.empty())).isInstanceOfSatisfying(DocumentsException.class,
                refused -> assertThat(refused.reason()).isEqualTo(DocumentsException.Reason.CONFLICT_TOKEN_MISSING));
        assertThatThrownBy(() -> service.raise("probe-documents", "probe-writer", "reports", "q4",
            Optional.of("2026-12-28T05:00:00.000002Z"), SentValues.NONE, Optional.empty()))
            .isInstanceOfSatisfying(DocumentsException.class, refused -> {
                assertThat(refused.reason()).isEqualTo(DocumentsException.Reason.CONFLICT_TOKEN_STALE);
                assertThat(refused.current()).isPresent();
            });
        verify(folders).share(SCOPE, "reports");
        verify(scopes).stateNow(SCOPE);
        verify(documents, never()).raise(any());
        verify(rows, never()).delete(any(), any());
    }

    @Test
    void a_document_that_carries_the_version_in_force_already_is_refused_as_a_transition() {
        Document document = standing(stored(versions.status, "open"));
        when(schemas.inForce(SCOPE, TwoVersions.FOLDER)).thenReturn(Optional.of(versions.first));

        refused(() -> raise(SentValues.NONE), DocumentsException.Reason.TRANSITION_REFUSED, List.of());
        assertThat(document.schemaVersionId()).contains(versions.first.id());
    }

    @Test
    void a_folder_without_a_schema_version_and_default_refuse_the_raise_as_a_transition() {
        standing();
        when(schemas.inForce(SCOPE, TwoVersions.FOLDER)).thenReturn(Optional.empty());
        refused(() -> raise(SentValues.NONE), DocumentsException.Reason.TRANSITION_REFUSED, List.of());

        Document inDefault = new Document(UUID.randomUUID(), SCOPE, new DocumentDraft("default", "guide", "G", "p",
            "en"), new Stamp("probe-writer", LAID));
        when(documents.lock(SCOPE, "default", "guide")).thenReturn(Optional.of(inDefault));
        assertThatThrownBy(() -> service.raise("probe-documents", "probe-writer", "default", "guide",
            Optional.of(LAID.toString()), SentValues.NONE, Optional.empty()))
            .isInstanceOfSatisfying(DocumentsException.class,
                refused -> assertThat(refused.reason()).isEqualTo(DocumentsException.Reason.TRANSITION_REFUSED));
        verify(folders, never()).share(SCOPE, "default");
    }

    @Test
    void a_document_in_the_trash_is_refused_as_a_transition_before_its_token()
            throws ReflectiveOperationException {
        Document document = standing(stored(versions.status, "open"));
        Field existence = Document.class.getDeclaredField("existence");
        existence.setAccessible(true);
        existence.set(document, Document.TRASHED);

        assertThatThrownBy(() -> service.raise("probe-documents", "probe-writer", "reports", "q4",
            Optional.of("a stale token"), SentValues.NONE, Optional.empty()))
            .isInstanceOfSatisfying(DocumentsException.class,
                refused -> assertThat(refused.reason()).isEqualTo(DocumentsException.Reason.TRANSITION_REFUSED));
        verify(documents, never()).raise(any());
    }

    @Test
    void the_state_of_the_scope_is_read_again_once_the_document_and_the_folder_row_are_locked() {
        standing(stored(versions.status, "open"));
        when(scopes.stateNow(SCOPE)).thenReturn(ScopeState.LOCKED);

        refused(() -> raise(sent("extra", "x")), DocumentsException.Reason.SCOPE_LOCKED, List.of());
        InOrder order = inOrder(documents, folders, scopes);
        order.verify(documents).lock(SCOPE, "reports", "q4");
        order.verify(folders).share(SCOPE, "reports");
        order.verify(scopes).stateNow(SCOPE);
    }
}
