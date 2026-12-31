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
import ai.kumbuka.documents.repository.FilterClause;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The filter by the values of declared fields in the domain service: the
 * fields are read from the folder of the scope where the filter names one
 * under {@code values/}, and from no folder for {@code *} and
 * {@code default}, where every such name is {@code PREDICATE_UNKNOWN}; and the
 * read filter (DEC-0060 C11) is asked for every field the filter names before
 * any statement of the page or the count, so that a read filter that refuses
 * a field refuses the call before the statement, naming the path and no
 * value. A filter that names no value reads no field. Against mocked
 * repositories and a test implementation of {@link ReadFilter}.
 */
class QueryValuesModuleTest {

    private static final Instant NOW = Instant.parse("2026-12-28T06:00:00Z");
    private static final UUID SCOPE_ID = UUID.fromString("00000000-0000-4000-8000-000000000010");
    private static final UUID TENANT = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final String PREFIX = "documents://probe-documents/";
    private static final String SENT = "sent-value-never-shown";
    private static final QueryField NOTE = new QueryField(UUID.fromString("00000000-0000-4000-8000-0000000000c1"),
        "note", "text", false);
    private static final PageRequest REQUEST = new PageRequest(5, SortKey.SLUG, false, Optional.empty());

    private final DocumentRepository documents = mock(DocumentRepository.class);
    private final SectionRepository sections = mock(SectionRepository.class);
    private final SchemaRepository schemas = mock(SchemaRepository.class);
    private final TenantContext tenants = mock(TenantContext.class);
    private final Refusing filter = new Refusing();
    private final DocumentService service = new DocumentService(documents, sections, mock(EdgeRepository.class),
        mock(IdempotencyRepository.class), mock(ScopeAccessRepository.class), mock(TagAttachmentRepository.class),
        mock(MachineFieldRepository.class), mock(FolderRepository.class), schemas,
        new FieldValues(schemas, mock(FieldValueRepository.class), new CommunityTypeCheck(new CommunityTypeCatalogue(),
            text -> Optional.empty()), filter, new CommunityAdditionalStorage(), mock(FieldReferences.class)), tenants, Clock.fixed(NOW, ZoneOffset.UTC));

    /** A read filter that refuses the fields a test names and records every question. */
    private static final class Refusing implements ReadFilter {

        private final List<String> refused = new ArrayList<>();
        private final List<String> asked = new ArrayList<>();

        @Override
        public Map<String, Object> filter(UUID scopeId, UUID document, Optional<UUID> section,
                                          List<Membership> members, Map<String, Object> values) {
            return values;
        }

        @Override
        public void filterable(UUID scopeId, QueryField field, String path) {
            asked.add(scopeId + " " + field.definition() + " " + path);
            if (refused.contains(field.name())) {
                throw DocumentsException.offenders(DocumentsException.Reason.ARGUMENT_INVALID, List.of(path));
            }
        }
    }

    @BeforeEach
    void aTenant() {
        when(tenants.current()).thenReturn(TENANT);
        when(schemas.queryFields(SCOPE_ID, "reports")).thenReturn(List.of(NOTE));
    }

    @Test
    void a_read_filter_that_refuses_a_field_refuses_before_the_statement_naming_the_path_and_no_value() {
        filter.refused.add("note");
        Filter sent = (Filter) QueryModel.parseQuery("values/note eq '" + SENT + "'", QueryModel.Target.DOCUMENT);

        DocumentsException refused = catchThrowableOfType(DocumentsException.class, () -> service.query(
            "probe-documents", SCOPE_ID, Optional.of("reports"), REQUEST, Optional.of(sent), true,
            new Choice.Standard(), Expand.NONE, PREFIX));

        assertThat(refused.reason()).isEqualTo(DocumentsException.Reason.ARGUMENT_INVALID);
        assertThat(refused.offenders()).containsExactly("filter.values.note");
        assertThat(String.valueOf(refused.getMessage()) + refused).doesNotContain(SENT);
        assertThat(filter.asked).containsExactly(SCOPE_ID + " " + NOTE.definition() + " filter.values.note");
        verify(documents, never()).page(any(), any(), any(), any());
        verify(documents, never()).count(any(), any(), any());
    }

    @Test
    void a_read_filter_refuses_a_field_of_the_document_of_a_section_under_its_path_before_the_statement() {
        filter.refused.add("note");
        Filter sent = (Filter) QueryModel.parseQuery("document/values/note eq '" + SENT + "'",
            QueryModel.Target.SECTION);

        DocumentsException refused = catchThrowableOfType(DocumentsException.class, () -> service.querySections(
            "probe-documents", SCOPE_ID, Optional.of("reports"), REQUEST, Optional.of(sent), false,
            new Choice.Standard(), Expand.NONE, PREFIX));

        assertThat(refused.offenders()).containsExactly("filter.document.values.note");
        verify(sections, never()).page(any(), any(), any(), any());
    }

    @Test
    void the_community_default_admits_every_field() {
        ReadFilter community = new CommunityReadFilter();
        org.assertj.core.api.Assertions.assertThatCode(() -> community.filterable(SCOPE_ID, NOTE,
            "filter.values.note")).doesNotThrowAnyException();
    }

    @Test
    void a_field_the_read_filter_admits_is_read_with_its_subquery_and_its_value_bound_in_the_statement_of_the_page() {
        Filter sent = (Filter) QueryModel.parseQuery("values/note eq 'a'", QueryModel.Target.DOCUMENT);
        when(documents.page(any(), any(), any(), any())).thenReturn(List.of());

        service.query("probe-documents", SCOPE_ID, Optional.of("reports"), REQUEST, Optional.of(sent), false,
            new Choice.Standard(), Expand.NONE, PREFIX);

        org.mockito.ArgumentCaptor<FilterClause> clause = org.mockito.ArgumentCaptor.forClass(FilterClause.class);
        verify(documents).page(any(), any(), any(), clause.capture());
        assertThat(clause.getValue().where()).contains("FieldValue v0").contains("v0.scopeId = :scope");
        assertThat(clause.getValue().where()).doesNotContain("'a'");
        assertThat(filter.asked).containsExactly(SCOPE_ID + " " + NOTE.definition() + " filter.values.note");
    }

    @Test
    void every_folder_and_default_define_no_field_and_read_none() {
        for (Optional<String> folder : List.of(Optional.<String>empty(), Optional.of("default"))) {
            Filter sent = (Filter) QueryModel.parseQuery("values/note eq 'a'", QueryModel.Target.DOCUMENT);
            DocumentsException refused = catchThrowableOfType(DocumentsException.class, () -> service.query(
                "probe-documents", SCOPE_ID, folder, REQUEST, Optional.of(sent), false, new Choice.Standard(),
                Expand.NONE, PREFIX));
            assertThat(refused.reason()).as(folder.toString()).isEqualTo(DocumentsException.Reason.PREDICATE_UNKNOWN);
            assertThat(refused.offenders()).as(folder.toString()).containsExactly("filter.values.note");
        }
        verify(schemas, never()).queryFields(any(), anyString());
        verify(documents, never()).page(any(), any(), any(), any());
    }

    @Test
    void a_filter_that_names_no_value_reads_no_field() {
        when(documents.page(any(), any(), any(), any())).thenReturn(List.of());
        service.query("probe-documents", SCOPE_ID, Optional.of("reports"), REQUEST, Optional.of((Filter) QueryModel
            .parseQuery("title eq 'a'", QueryModel.Target.DOCUMENT)), false, new Choice.Standard(), Expand.NONE,
            PREFIX);
        verify(schemas, never()).queryFields(any(), anyString());
        assertThat(filter.asked).isEmpty();
    }
}
