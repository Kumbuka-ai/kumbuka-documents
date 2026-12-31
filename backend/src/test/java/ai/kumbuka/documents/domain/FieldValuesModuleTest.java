/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import ai.kumbuka.documents.repository.FieldValueRepository;
import ai.kumbuka.documents.repository.SchemaRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * The values of the declared fields of a document over the repositories
 * (REA-0002 S3, S4; DEC-0060 C3, C4, C11): the check as a whole before any
 * write, a required field judged at the state after the call, each field
 * written as a whole and left as it is where it holds what stands, a removal,
 * the read in the order of the declaration, and the three replaceable parts
 * called where the class says. The schema version is laid down as the order's
 * example of version 2 of a folder: {@code status}, a required choice of
 * {@code open} and {@code done}; {@code labels}, a text that is many;
 * {@code amount}, a number.
 */
class FieldValuesModuleTest {

    private static final UUID SCOPE = UUID.fromString("00000000-0000-4000-8000-000000000010");
    private static final String SLUG = "probe";
    private static final FieldReferences.Owner OWNER = new FieldReferences.Owner(SLUG, SCOPE,
        new DocumentPath("ledger", "laid", Optional.empty()));
    private static final UUID FOLDER = UUID.fromString("00000000-0000-4000-8000-0000000000f1");
    private static final Instant AT = Instant.parse("2026-12-28T06:00:00Z");

    private final SchemaRepository schemas = mock(SchemaRepository.class);
    private final FieldValueRepository rows = mock(FieldValueRepository.class);
    private final ReadFilter filter = mock(ReadFilter.class);
    private final AdditionalStorage storage = mock(AdditionalStorage.class);
    private final FieldValues values = new FieldValues(schemas, rows,
        new CommunityTypeCheck(new CommunityTypeCatalogue(), text -> Optional.empty()), filter, storage,
        mock(FieldReferences.class));

    private final SchemaVersion version = new SchemaVersion(UUID.randomUUID(), SCOPE, FOLDER, 2, 1, AT);
    private FieldDefinition status;
    private FieldDefinition labels;
    private FieldDefinition amount;

    @BeforeEach
    void declared() {
        FieldDeclaration statusField = new FieldDeclaration("status", "choice", false, true, Optional.empty(),
            FieldDeclaration.CALLER, List.of(new ChoiceValue("open", Optional.empty()),
                new ChoiceValue("done", Optional.empty())), List.of(), Optional.empty(), false, false);
        FieldDeclaration labelsField = new FieldDeclaration("labels", "text", true, false, Optional.empty(),
            FieldDeclaration.CALLER, List.of(), List.of(), Optional.empty(), false, false);
        FieldDeclaration amountField = new FieldDeclaration("amount", "number", false, false, Optional.empty(),
            FieldDeclaration.CALLER, List.of(), List.of(), Optional.empty(), false, false);
        status = new FieldDefinition(UUID.randomUUID(), SCOPE, FOLDER, statusField, 1);
        labels = new FieldDefinition(UUID.randomUUID(), SCOPE, FOLDER, labelsField, 1);
        amount = new FieldDefinition(UUID.randomUUID(), SCOPE, FOLDER, amountField, 2);
        SchemaVersionField statusMember = new SchemaVersionField(UUID.randomUUID(), version, status, 0, statusField);
        SchemaVersionField labelsMember = new SchemaVersionField(UUID.randomUUID(), version, labels, 1, labelsField);
        SchemaVersionField amountMember = new SchemaVersionField(UUID.randomUUID(), version, amount, 2, amountField);
        when(schemas.members(SCOPE, version.id())).thenReturn(List.of(statusMember, labelsMember, amountMember));
        when(schemas.definitionsOf(SCOPE, version.id())).thenReturn(List.of(amount, status, labels));
        when(schemas.choicesOf(SCOPE, version.id())).thenReturn(List.of(
            new SchemaChoiceValue(UUID.randomUUID(), SCOPE, statusMember.id(), new ChoiceValue("open",
                Optional.empty()), 0),
            new SchemaChoiceValue(UUID.randomUUID(), SCOPE, statusMember.id(), new ChoiceValue("done",
                Optional.empty()), 1)));
        when(schemas.version(SCOPE, version.id())).thenReturn(Optional.of(version));
        when(filter.filter(any(), any(), any(), anyList(), anyMap())).thenAnswer(call -> call.getArgument(4));
    }

    private Document document(Optional<UUID> carried) {
        return new Document(UUID.randomUUID(), SCOPE, new DocumentDraft("reports", "q4", "Q4", "p", "en"),
            new Stamp("probe-writer", AT), carried);
    }

    private static SentValues sent(Object... pairs) {
        Map<String, Optional<Object>> fields = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            fields.put((String) pairs[i], Optional.ofNullable(pairs[i + 1]));
        }
        return new SentValues(fields);
    }

    private static void refused(Runnable call, DocumentsException.Reason reason, List<String> paths) {
        assertThatThrownBy(call::run).isInstanceOfSatisfying(DocumentsException.class, refused -> {
            assertThat(refused.reason()).isEqualTo(reason);
            assertThat(refused.offenders()).isEqualTo(paths);
        });
    }

    @Test
    void a_create_without_a_required_field_is_refused_naming_it_and_writes_nothing() {
        refused(() -> values.prepared(OWNER, Optional.of(version), sent("amount", new BigDecimal("1"))),
            DocumentsException.Reason.ARGUMENT_MISSING, List.of("values.status"));
        refused(() -> values.prepared(OWNER, Optional.of(version), sent("status", null)),
            DocumentsException.Reason.ARGUMENT_MISSING, List.of("values.status"));
        verifyNoInteractions(rows);
    }

    @Test
    void a_create_lays_down_each_field_with_its_elements_and_the_empty_list_as_a_value_without_one() {
        Document laid = document(Optional.of(version.id()));
        FieldValues.Write write = values.prepared(OWNER, Optional.of(version), sent("status", "open", "labels",
            List.of(), "amount", new BigDecimal("1.50")));

        assertThat(values.write(laid, write, AT)).isTrue();

        ArgumentCaptor<Object> inserted = ArgumentCaptor.forClass(Object.class);
        verify(rows, times(5)).insert(inserted.capture());
        List<Object> written = inserted.getAllValues();
        assertThat(written).filteredOn(FieldValue.class::isInstance).extracting(row -> ((FieldValue) row)
            .fieldDefinitionId()).containsExactly(status.id(), labels.id(), amount.id());
        assertThat(written).filteredOn(FieldValueItem.class::isInstance).extracting(row -> ((FieldValueItem) row)
            .value()).containsExactly("open", "1.50");
        verify(rows, never()).delete(any(), any());
        verify(storage).written(eq(SCOPE), eq(laid.id()), eq(Optional.empty()), anyList(), eq(Map.of("status",
            Optional.of(List.of("open")), "labels", Optional.of(List.of()), "amount", Optional.of(List.of("1.50")))));
    }

    @Test
    void a_document_without_a_schema_version_takes_the_empty_object_and_refuses_every_field_as_unknown() {
        Document plain = document(Optional.empty());
        assertThat(values.write(plain, values.prepared(SLUG, plain, SentValues.NONE), AT)).isFalse();
        assertThatThrownBy(() -> values.prepared(SLUG, plain, sent("status", "open")))
            .isInstanceOfSatisfying(DocumentsException.class, refused -> {
                assertThat(refused.reason()).isEqualTo(DocumentsException.Reason.ARGUMENT_UNKNOWN);
                assertThat(refused.offenders()).as("the name that arrived is named nowhere").isEmpty();
                assertThat(refused.accepts()).as("a document without a schema version declares no field")
                    .contains(List.of());
            });
        assertThat(values.shown(plain)).isEqualTo(FieldValuesView.NONE);
        verifyNoInteractions(rows, schemas, storage);
    }

    @Test
    void an_unknown_field_is_answered_with_what_the_version_declares_and_decides_before_an_invalid_value() {
        Document carried = document(Optional.of(version.id()));
        assertThatThrownBy(() -> values.prepared(SLUG, carried, sent("status", "medium", "colour", "red", "amount", "1")))
            .isInstanceOfSatisfying(DocumentsException.class, refused -> {
                assertThat(refused.reason()).isEqualTo(DocumentsException.Reason.ARGUMENT_UNKNOWN);
                assertThat(refused.offenders()).as("the name that arrived is named nowhere").isEmpty();
                assertThat(refused.accepts()).contains(List.of("values.status", "values.labels", "values.amount"));
            });
        refused(() -> values.prepared(SLUG, carried, sent("status", "medium", "amount", "1")),
            DocumentsException.Reason.ARGUMENT_INVALID, List.of("values.amount"));
        refused(() -> values.prepared(SLUG, carried, sent("status", "medium")),
            DocumentsException.Reason.VALUE_UNDECLARED, List.of("values.status"));
    }

    @Test
    void a_missing_field_decides_after_an_unknown_one_and_before_an_invalid_one() {
        assertThatThrownBy(() -> values.prepared(OWNER, Optional.of(version), sent("colour", "red", "amount", "1")))
            .as("unknown and missing").isInstanceOfSatisfying(DocumentsException.class, refused ->
                assertThat(refused.reason()).isEqualTo(DocumentsException.Reason.ARGUMENT_UNKNOWN));
        refused(() -> values.prepared(OWNER, Optional.of(version), sent("amount", "1")),
            DocumentsException.Reason.ARGUMENT_MISSING, List.of("values.status"));
    }

    @Test
    void an_edit_is_checked_against_the_version_the_document_carries_and_never_the_version_in_force() {
        Document carried = document(Optional.of(version.id()));
        when(rows.ofDocument(SCOPE, carried.id())).thenReturn(List.of(stored(status, "open")));

        values.prepared(SLUG, carried, sent("amount", new BigDecimal("3")));

        verify(schemas).members(SCOPE, version.id());
        verify(schemas, never()).inForce(any(), any());
    }

    @Test
    void an_edit_that_writes_what_stands_changes_nothing() {
        Document carried = document(Optional.of(version.id()));
        when(rows.ofDocument(SCOPE, carried.id())).thenReturn(List.of(stored(status, "open"),
            stored(labels, "a", "b")));

        assertThat(values.write(carried, values.prepared(SLUG, carried, sent("status", "open", "labels",
            List.of("a", "b"))), AT)).isFalse();

        verify(rows, never()).delete(any(), any());
        verify(rows, never()).insert(any());
        verifyNoInteractions(storage);
    }

    @Test
    void an_edit_writes_a_list_as_a_whole_and_keeps_every_field_it_leaves_out() {
        Document carried = document(Optional.of(version.id()));
        StoredValue standing = stored(labels, "a", "b");
        when(rows.ofDocument(SCOPE, carried.id())).thenReturn(List.of(stored(status, "open"), standing));

        assertThat(values.write(carried, values.prepared(SLUG, carried, sent("labels", List.of("b"))), AT)).isTrue();

        verify(rows).delete(SCOPE, standing.id());
        ArgumentCaptor<Object> inserted = ArgumentCaptor.forClass(Object.class);
        verify(rows, times(2)).insert(inserted.capture());
        assertThat(inserted.getAllValues().get(1)).isInstanceOfSatisfying(FieldValueItem.class,
            item -> assertThat(item.value()).isEqualTo("b"));
        verify(storage).written(eq(SCOPE), eq(carried.id()), eq(Optional.empty()), anyList(), eq(Map.of("labels",
            Optional.of(List.of("b")))));
    }

    @Test
    void null_removes_the_value_of_a_field_and_of_a_required_one_is_refused_as_missing() {
        Document carried = document(Optional.of(version.id()));
        StoredValue standing = stored(amount, "1.50");
        when(rows.ofDocument(SCOPE, carried.id())).thenReturn(List.of(stored(status, "open"), standing));

        assertThat(values.write(carried, values.prepared(SLUG, carried, sent("amount", null)), AT)).isTrue();
        verify(rows).delete(SCOPE, standing.id());
        verify(rows, never()).insert(any());

        refused(() -> values.prepared(SLUG, carried, sent("status", null)), DocumentsException.Reason.ARGUMENT_MISSING,
            List.of("values.status"));
    }

    @Test
    void a_read_shows_the_number_of_the_version_and_the_values_in_the_order_of_the_declaration_through_the_filter() {
        Document carried = document(Optional.of(version.id()));
        when(rows.ofDocument(SCOPE, carried.id())).thenReturn(List.of(stored(amount, "1.50"), stored(labels),
            stored(status, "done")));

        FieldValuesView shown = values.shown(carried);

        assertThat(shown.schemaVersion()).contains(2L);
        assertThat(new ArrayList<>(shown.values().keySet())).containsExactly("status", "labels", "amount");
        assertThat(shown.values().get("status")).isEqualTo("done");
        assertThat(shown.values().get("labels")).isEqualTo(List.of());
        assertThat(shown.values().get("amount")).isEqualTo(new BigDecimal("1.50"));
        verify(filter).filter(eq(SCOPE), eq(carried.id()), eq(Optional.empty()), anyList(), anyMap());
    }

    @Test
    void the_read_filter_decides_what_a_reader_is_shown() {
        Document carried = document(Optional.of(version.id()));
        when(rows.ofDocument(SCOPE, carried.id())).thenReturn(List.of(stored(status, "done")));
        when(filter.filter(any(), any(), any(), anyList(), anyMap())).thenReturn(Map.of());

        assertThat(values.shown(carried).values()).isEmpty();
    }

    private static StoredValue stored(FieldDefinition definition, String... elements) {
        return new StoredValue(UUID.randomUUID(), definition.id(), List.of(elements));
    }
}
