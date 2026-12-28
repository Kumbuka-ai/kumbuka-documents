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

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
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
 * The values of the declared fields on the calls of the domain service
 * (REA-0002 S3, S4): an edit whose values change moves the version, the time
 * and the token of the document as a change of its title does, one whose
 * values are those that stand moves none of them, and a refused value writes
 * nothing -- not even the order of the sections the same call sends, which
 * waits for the check. A create in {@code default} answers no schema version
 * and the empty object of values. The document carries schema version 1 of
 * its folder with the one field {@code note}, a text.
 */
class DocumentValuesModuleTest {

    private static final UUID SCOPE_ID = UUID.fromString("00000000-0000-4000-8000-000000000010");
    private static final UUID FOLDER = UUID.fromString("00000000-0000-4000-8000-0000000000f1");
    private static final Instant LAID = Instant.parse("2026-12-28T05:00:00.000001Z");
    private static final Instant NOW = Instant.parse("2026-12-28T06:00:00.123456Z");

    private final DocumentRepository documents = mock(DocumentRepository.class);
    private final SectionRepository sections = mock(SectionRepository.class);
    private final ScopeAccessRepository scopes = mock(ScopeAccessRepository.class);
    private final SchemaRepository schemas = mock(SchemaRepository.class);
    private final FieldValueRepository rows = mock(FieldValueRepository.class);
    private final Scope scope = mock(Scope.class);
    private final DocumentService service = new DocumentService(documents, sections, mock(EdgeRepository.class),
        mock(IdempotencyRepository.class), scopes, mock(TagAttachmentRepository.class),
        mock(MachineFieldRepository.class), mock(FolderRepository.class), schemas,
        CommunityFieldValues.of(schemas, rows), mock(TenantContext.class), Clock.fixed(NOW, ZoneOffset.UTC));

    private final SchemaVersion version = new SchemaVersion(UUID.randomUUID(), SCOPE_ID, FOLDER, 1, 1, LAID);
    private FieldDefinition note;

    @BeforeEach
    void anOpenScopeAndAVersionWithANote() {
        when(scope.id()).thenReturn(SCOPE_ID);
        when(scopes.stateNow(SCOPE_ID)).thenReturn(ScopeState.WRITABLE);
        when(scopes.find("probe-documents")).thenReturn(Optional.of(scope));
        when(documents.insert(any())).thenAnswer(call -> call.getArgument(0));
        FieldDeclaration field = new FieldDeclaration("note", "text", false, false, Optional.empty(),
            FieldDeclaration.CALLER, List.of(), List.of(), Optional.empty(), false, false);
        note = new FieldDefinition(UUID.randomUUID(), SCOPE_ID, FOLDER, field, 1);
        when(schemas.version(SCOPE_ID, version.id())).thenReturn(Optional.of(version));
        when(schemas.members(SCOPE_ID, version.id())).thenReturn(List.of(new SchemaVersionField(UUID.randomUUID(),
            version, note, 0, field)));
        when(schemas.definitionsOf(SCOPE_ID, version.id())).thenReturn(List.of(note));
    }

    private Document standing(String note) {
        Document document = new Document(UUID.randomUUID(), SCOPE_ID, new DocumentDraft("reports", "q4", "Q4", "p",
            "en"), new Stamp("probe-writer", LAID), Optional.of(version.id()));
        when(documents.lock(SCOPE_ID, "reports", "q4")).thenReturn(Optional.of(document));
        when(rows.ofDocument(SCOPE_ID, document.id())).thenReturn(List.of(new StoredValue(UUID.randomUUID(),
            this.note.id(), List.of(note))));
        return document;
    }

    private DocumentView edit(DocumentEdit edit) {
        return service.edit("probe-documents", "probe-writer", "reports", "q4", Optional.of(LAID.toString()), edit,
            Optional.empty());
    }

    private static DocumentEdit values(Optional<List<String>> order, String note) {
        Map<String, Optional<Object>> fields = new LinkedHashMap<>();
        fields.put("note", Optional.of(note));
        return new DocumentEdit(Optional.empty(), Optional.empty(), Optional.empty(), order, new SentValues(fields));
    }

    @Test
    void an_edit_that_changes_a_value_raises_the_version_and_moves_the_time_and_the_token() {
        Document document = standing("before");

        DocumentView edited = edit(values(Optional.empty(), "after"));

        assertThat(edited.version()).isEqualTo(2);
        assertThat(edited.token()).isEqualTo("2026-12-28T06:00:00.123456Z");
        assertThat(edited.updatedAt()).isEqualTo(NOW);
        verify(documents).save(document);
        assertThat(edited.fields()).containsEntry("schema_version", 1L).containsKey("values");
    }

    @Test
    void an_edit_whose_values_are_those_that_stand_moves_neither_version_nor_time_nor_token() {
        standing("same");

        DocumentView edited = edit(values(Optional.empty(), "same"));

        assertThat(edited.version()).isEqualTo(1);
        assertThat(edited.token()).isEqualTo(LAID.toString());
        verify(documents, never()).save(any());
        verify(rows, never()).insert(any());
    }

    @Test
    void a_refused_value_writes_nothing_not_even_the_order_the_same_call_sends() {
        standing("before");

        assertThatThrownBy(() -> edit(values(Optional.of(List.of("intro")), "x".repeat(4097))))
            .isInstanceOfSatisfying(DocumentsException.class, refused -> {
                assertThat(refused.reason()).isEqualTo(DocumentsException.Reason.ARGUMENT_INVALID);
                assertThat(refused.offenders()).containsExactly("values.note");
            });
        verify(sections, never()).lockOutline(any());
        verify(rows, never()).delete(any(), any());
        verify(documents, never()).save(any());
    }

    @Test
    void a_create_in_default_carries_no_schema_version_and_answers_the_empty_object_of_values() {
        DocumentView created = service.create("probe-documents", "probe-writer", new DocumentDraft("default",
            "guide", "The guide", "How to begin", "en"), Optional.empty());

        assertThat(created.fields()).doesNotContainKey("schema_version").containsEntry("values", Map.of());
    }
}
