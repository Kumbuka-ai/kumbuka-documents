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

import java.time.Instant;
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
 * The values of the declared fields of a section over the repositories
 * (REA-0002 S3): checked against the schema version its document carries, by
 * the type check of a document, but that no field is required on a section;
 * each field written as a whole, {@code null} removing a value of a section
 * that stands; laid down on the section as its owner and handed to the
 * additional storage with the section; read for a page of sections with one
 * statement, through the read filter with the section. The document carries
 * version 1 of {@link TwoVersions}. The codes and paths are the order's
 * literals.
 */
class SectionValuesModuleTest {

    private static final String SLUG = "probe";

    private final SchemaRepository schemas = mock(SchemaRepository.class);
    private final FieldValueRepository rows = mock(FieldValueRepository.class);
    private final ReadFilter filter = mock(ReadFilter.class);
    private final AdditionalStorage storage = mock(AdditionalStorage.class);
    private final FieldValues values = new FieldValues(schemas, rows,
        new CommunityTypeCheck(new CommunityTypeCatalogue(), text -> Optional.empty()), filter, storage,
        mock(FieldReferences.class));
    private TwoVersions versions;
    private Document document;
    private Section section;

    @BeforeEach
    void aSectionOfADocumentOfVersionOne() {
        versions = new TwoVersions(schemas);
        document = versions.document(Optional.of(versions.first));
        section = new Section(UUID.randomUUID(), document, "intro", 1, "Intro", "Body",
            new Stamp("probe-writer", TwoVersions.AT));
        when(filter.filter(any(), any(), any(), anyList(), anyMap())).thenAnswer(call -> call.getArgument(4));
    }

    private static SentValues sent(Object... pairs) {
        Map<String, Optional<Object>> fields = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            fields.put((String) pairs[i], Optional.ofNullable(pairs[i + 1]));
        }
        return new SentValues(fields);
    }

    private static void refused(Runnable call, DocumentsException.Reason reason, List<String> offenders) {
        assertThatThrownBy(call::run).isInstanceOfSatisfying(DocumentsException.class, refused -> {
            assertThat(refused.reason()).isEqualTo(reason);
            assertThat(refused.offenders()).isEqualTo(offenders);
        });
    }

    @Test
    void a_section_is_laid_down_without_the_required_field_of_its_document() {
        FieldValues.Write write = values.prepared(SLUG, document, "laid", Optional.empty(), sent("note", "a note"));

        assertThat(values.write(document, section, write, Instant.EPOCH)).isTrue();
        ArgumentCaptor<Object> inserted = ArgumentCaptor.forClass(Object.class);
        verify(rows, times(2)).insert(inserted.capture());
        assertThat(inserted.getAllValues().get(0)).isInstanceOfSatisfying(FieldValue.class, value -> {
            assertThat(value.sectionId()).contains(section.id());
            assertThat(value.documentId()).isEmpty();
            assertThat(value.fieldDefinitionId()).isEqualTo(versions.note.id());
        });
        verify(storage).written(eq(SCOPE), eq(document.id()), eq(Optional.of(section.id())), anyList(),
            eq(Map.of("note", Optional.of(List.of("a note")))));
    }

    @Test
    void null_on_a_section_the_write_lays_down_is_a_field_not_sent() {
        FieldValues.Write write = values.prepared(SLUG, document, "laid", Optional.empty(), sent("note", null, "old", null));

        assertThat(write.fields()).isEmpty();
        assertThat(values.write(document, section, write, Instant.EPOCH)).isFalse();
        verify(rows, never()).insert(any());
        verifyNoInteractions(storage);
    }

    @Test
    void a_required_field_that_is_many_takes_the_empty_list_on_a_section_and_null_removes_a_required_value() {
        assertThat(values.prepared(SLUG, document, "laid", Optional.empty(), sent("labels", List.of())).fields()).hasSize(1);

        StoredValue standing = stored(versions.status, "open");
        when(rows.ofSection(SCOPE, section.id())).thenReturn(List.of(standing));
        FieldValues.Write removal = values.prepared(SLUG, document, section.slug(), Optional.of(section), sent("status", null));
        assertThat(values.write(document, section, removal, Instant.EPOCH)).isTrue();
        verify(rows).delete(SCOPE, standing.id());
        verify(rows, never()).insert(any());
        verify(storage).written(eq(SCOPE), eq(document.id()), eq(Optional.of(section.id())), anyList(),
            eq(Map.of("status", Optional.empty())));
    }

    @Test
    void a_value_that_stands_is_left_as_it_is_and_answers_no_change() {
        when(rows.ofSection(SCOPE, section.id())).thenReturn(List.of(stored(versions.note, "same")));

        assertThat(values.write(document, section, values.prepared(SLUG, document, section.slug(), Optional.of(section),
            sent("note", "same")), Instant.EPOCH)).isFalse();
        verify(rows, never()).delete(any(), any());
        verify(rows, never()).insert(any());
        verifyNoInteractions(storage);
    }

    @Test
    void every_refusal_of_the_type_check_of_a_document_holds_on_a_section_and_names_no_value() {
        refused(() -> values.prepared(SLUG, document, "laid", Optional.empty(), sent("status", "closed")),
            DocumentsException.Reason.VALUE_UNDECLARED, List.of("values.status"));
        refused(() -> values.prepared(SLUG, document, "laid", Optional.empty(), sent("note", 5)),
            DocumentsException.Reason.ARGUMENT_INVALID, List.of("values.note"));
        refused(() -> values.prepared(SLUG, document, "laid", Optional.empty(), sent("auto", "by hand")),
            DocumentsException.Reason.ARGUMENT_INVALID, List.of("values.auto"));
        refused(() -> values.prepared(SLUG, document, "laid", Optional.empty(), sent("labels", List.of("a", 1))),
            DocumentsException.Reason.ARGUMENT_INVALID, List.of("values.labels.1"));
        assertThatThrownBy(() -> values.prepared(SLUG, document, "laid", Optional.empty(), sent("secretive", "x")))
            .isInstanceOfSatisfying(DocumentsException.class, refused -> {
                assertThat(refused.reason()).isEqualTo(DocumentsException.Reason.ARGUMENT_UNKNOWN);
                assertThat(refused.offenders()).isEmpty();
                assertThat(refused.accepts()).contains(List.of("values.status", "values.labels", "values.note",
                    "values.old", "values.auto"));
            });
        verify(rows, never()).insert(any());
    }

    @Test
    void a_section_of_a_document_without_a_schema_version_takes_no_field_and_reads_nothing() {
        Document bare = versions.document(Optional.empty());
        Section plain = new Section(UUID.randomUUID(), bare, "intro", 1, "Intro", "Body",
            new Stamp("probe-writer", TwoVersions.AT));

        assertThatThrownBy(() -> values.prepared(SLUG, bare, plain.slug(), Optional.of(plain), sent("note", "x")))
            .isInstanceOfSatisfying(DocumentsException.class, refused -> {
                assertThat(refused.reason()).isEqualTo(DocumentsException.Reason.ARGUMENT_UNKNOWN);
                assertThat(refused.accepts()).contains(List.of());
            });
        assertThat(values.prepared(SLUG, bare, plain.slug(), Optional.of(plain), SentValues.NONE).fields()).isEmpty();
        assertThat(values.shown(bare, plain)).isEmpty();
        verifyNoInteractions(rows, filter);
    }

    @Test
    void the_values_of_a_page_of_sections_are_read_with_one_statement_and_pass_the_filter_with_their_section() {
        Section other = new Section(UUID.randomUUID(), document, "outro", 2, "Outro", "Body",
            new Stamp("probe-writer", TwoVersions.AT));
        when(rows.ofSections(SCOPE, List.of(section.id(), other.id()))).thenReturn(Map.of(section.id(),
            List.of(stored(versions.labels, "b", "a"), stored(versions.status, "parked"))));

        Map<UUID, Map<String, Object>> shown = values.shown(document, List.of(section.id(), other.id()));

        assertThat(new java.util.ArrayList<>(shown.get(section.id()).keySet()))
            .as("in the order of the declaration").containsExactly("status", "labels");
        assertThat(shown.get(section.id())).containsEntry("labels", List.of("b", "a"));
        assertThat(shown.get(other.id())).as("the empty object of a section without a value").isEmpty();
        verify(rows, times(1)).ofSections(any(), any());
        verify(filter).filter(eq(SCOPE), eq(document.id()), eq(Optional.of(section.id())), anyList(), anyMap());
        verify(filter).filter(eq(SCOPE), eq(document.id()), eq(Optional.of(other.id())), anyList(), anyMap());
    }
}
