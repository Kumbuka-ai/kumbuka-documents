/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.repository;

import ai.kumbuka.documents.domain.DocumentsException;
import ai.kumbuka.documents.domain.Filter;
import ai.kumbuka.documents.domain.QueryModel;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The translation of a filter into a JPQL condition (REA-0001 S8): every value
 * a bound parameter, every attribute from the table of the model, each
 * comparison two-valued on a field a document may lack, the lambdas over the
 * tags an {@code EXISTS} bound to the document and the scope, and the
 * refusals of what the service does not carry, each naming the field.
 */
class FilterClauseTest {

    @Test
    void each_comparison_binds_its_value_and_names_the_attribute_of_the_model() {
        assertThat(clause("slug eq 'a'")).isEqualTo("d.slug = :f0");
        assertThat(clause("title ne 'a'")).isEqualTo("d.title <> :f0");
        assertThat(clause("version gt 1")).isEqualTo("d.version > :f0");
        assertThat(clause("version ge 1")).isEqualTo("d.version >= :f0");
        assertThat(clause("created_at lt 2026-12-22T10:00:00Z")).isEqualTo("d.createdAt < :f0");
        assertThat(clause("updated_at le 2026-12-22T10:00:00Z")).isEqualTo("d.updatedAt <= :f0");
        assertThat(clause("'a' lt purpose")).as("a literal on the left reads the other way round")
            .isEqualTo("d.purpose > :f0");
        assertThat(clause("language in ('en', 'de')")).isEqualTo("d.language IN :f0");
        assertThat(clause("existence eq 'live' and (folder eq 'a' or not (slug eq 'b'))"))
            .isEqualTo("(d.existence = :f0 AND (d.folder = :f1 OR (NOT d.slug = :f2)))");
        assertThat(parameters("version eq 7 and created_at gt 2026-12-22T10:00:00+01:00"))
            .isEqualTo(Map.of("f0", 7L, "f1", Instant.parse("2026-12-22T09:00:00Z")));
        assertThat(parameters("language in ('en', 'de')")).isEqualTo(Map.of("f0", List.of("en", "de")));
    }

    @Test
    void a_comparison_on_a_field_a_document_may_lack_is_two_valued() {
        assertThat(clause("summary eq 'a'")).isEqualTo("(d.summary IS NOT NULL AND d.summary = :f0)");
        assertThat(clause("summary ne 'a'")).isEqualTo("(d.summary IS NULL OR d.summary <> :f0)");
        assertThat(clause("trashed_at gt 2026-12-22T10:00:00Z"))
            .isEqualTo("(d.trashedAt IS NOT NULL AND d.trashedAt > :f0)");
        assertThat(clause("summary eq null")).isEqualTo("d.summary IS NULL");
        assertThat(clause("trashed_by ne null")).isEqualTo("d.trashedBy IS NOT NULL");
        assertThat(clause("contains(summary, 'a')"))
            .isEqualTo("(d.summary IS NOT NULL AND d.summary LIKE :f0 ESCAPE '!')");
    }

    @Test
    void a_text_function_escapes_the_pattern_so_that_a_value_never_becomes_one() {
        assertThat(clause("contains(title, '50%_off!')")).isEqualTo("d.title LIKE :f0 ESCAPE '!'");
        assertThat(parameters("contains(title, '50%_off!')")).isEqualTo(Map.of("f0", "%50!%!_off!!%"));
        assertThat(parameters("startswith(title, 'a_')")).isEqualTo(Map.of("f0", "a!_%"));
        assertThat(parameters("endswith(title, '%')")).isEqualTo(Map.of("f0", "%!%"));
    }

    @Test
    void a_value_with_quotes_semicolons_comments_or_keywords_is_a_bound_value_and_no_part_of_the_statement() {
        String hostile = "x'' OR 1=1; DELETE FROM Document d -- /* */ SELECT";
        String condition = clause("title eq '" + hostile + "'");

        assertThat(condition).isEqualTo("d.title = :f0");
        assertThat(parameters("title eq '" + hostile + "'"))
            .isEqualTo(Map.of("f0", "x' OR 1=1; DELETE FROM Document d -- /* */ SELECT"));
        assertThat(clause("tags/any(t: t eq '" + hostile + "')")).doesNotContain("DELETE").doesNotContain("--");
    }

    @Test
    void the_lambdas_over_the_tags_are_exists_bound_to_the_document_and_the_scope() {
        assertThat(clause("tags/any(t: t eq 'component:router')")).isEqualTo("EXISTS (SELECT 1 FROM TagAttachment t0"
            + " WHERE t0.documentId = d.id AND t0.scopeId = :scope AND (t0.token = :f0))");
        assertThat(clause("tags/all(t: t in ('a', 'b'))")).isEqualTo("NOT EXISTS (SELECT 1 FROM TagAttachment t0"
            + " WHERE t0.documentId = d.id AND t0.scopeId = :scope AND NOT (t0.token IN :f0))");
        assertThat(clause("tags/any(t: t eq 'a') and tags/any(u: u eq 'b' or u eq 'c')"))
            .contains("TagAttachment t0").contains("TagAttachment t1").contains("(t1.token = :f1) OR (t1.token = :f2)");
    }

    @Test
    void the_clause_knows_whether_it_touches_a_person_and_whether_it_names_the_existence() {
        assertThat(FilterClause.of(filter("title eq 'a'")).touchesActor()).isFalse();
        for (String text : new String[] {"trashed_by eq 'x'", "title eq 'a' or trashed_by eq 'x'",
            "not (trashed_by ne 'x')", "trashed_by eq null", "contains(trashed_by, 'x')"}) {
            assertThat(FilterClause.of(filter(text)).touchesActor()).as(text).isTrue();
        }
        assertThat(FilterClause.of(filter("title eq 'a'")).namesExistence()).isFalse();
        assertThat(FilterClause.of(filter("title eq 'a' or existence ne 'live'")).namesExistence()).isTrue();
        assertThat(FilterClause.none().where()).isEmpty();
        assertThat(FilterClause.of(filter("slug eq 'a'")).where()).isEqualTo(" AND d.slug = :f0");
    }

    @Test
    void what_the_service_does_not_carry_is_refused_naming_the_field_or_the_filter() {
        Map<String, String> refused = Map.ofEntries(
            Map.entry("tolower(title) eq 'a'", "filter.title"),
            Map.entry("year(created_at) eq 2026", "filter.created_at"),
            Map.entry("version add 1 eq 2", "filter.version"),
            Map.entry("version eq 1.5", "filter.version"),
            Map.entry("title eq null", "filter.title"),
            Map.entry("summary gt null", "filter.summary"),
            Map.entry("tags/$count gt 1", "filter.tags"),
            Map.entry("tags/any(t: contains(t, 'a'))", "filter.tags"),
            Map.entry("tags/all(t: t ne 'a')", "filter.tags"),
            Map.entry("tags/any()", "filter.tags"),
            Map.entry("title", "filter"),
            Map.entry("@p eq 1", "filter"),
            Map.entry("title eq title", "filter.title"),
            Map.entry("length(title) gt 1", "filter.title"));
        refused.forEach((text, offender) -> assertThat(FilterClause.of(filter(text)).refusal()).as(text)
            .contains(new Filter.Refusal(DocumentsException.Reason.ARGUMENT_INVALID, List.of(offender))));
        assertThat(FilterClause.of(filter("creator eq 'a'")).refusal()).as("the refusal the parser found")
            .contains(new Filter.Refusal(DocumentsException.Reason.PREDICATE_UNKNOWN, List.of("filter.creator")));
        assertThat(FilterClause.of(filter("slug eq 'a'")).refusal()).isEmpty();
    }

    @Test
    void an_in_without_a_list_and_an_in_inside_a_comparison_are_refused() {
        Map<String, String> refused = Map.of(
            "title in null", "filter.title",
            "title in 'a'", "filter.title",
            "title in slug", "filter.title",
            "tags/any(t:t in 'a')", "filter.tags",
            "(1 in (1)) eq true", "filter",
            "1 in (1) eq true", "filter");
        refused.forEach((text, offender) -> assertThat(FilterClause.of(filter(text)).refusal()).as(text)
            .contains(new Filter.Refusal(DocumentsException.Reason.ARGUMENT_INVALID, List.of(offender))));
    }

    @Test
    void no_filter_of_the_matrix_of_operands_operators_and_forms_throws() {
        String[] operands = {"null", "1", "'a'", "true", "title", "trashed_by", "version", "created_at", "tags",
            "$it", "@p", "(null)", "2026-12-22T10:00:00Z", "(1 in (1))"};
        String[] operators = {"eq", "ne", "gt", "ge", "lt", "le", "in", "has", "and", "or", "add", "sub", "mul",
            "div", "mod"};
        List<String> forms = new ArrayList<>();
        for (String left : operands) {
            for (String operator : operators) {
                for (String right : operands) {
                    forms.add(left + " " + operator + " " + right);
                    forms.add(left + " " + operator + " (" + right + ")");
                    forms.add("not (" + left + " " + operator + " " + right + ")");
                    forms.add("(" + left + " " + operator + " " + right + ") eq true");
                    forms.add("tags/any(t:" + left + " " + operator + " " + right + ")");
                    forms.add("tags/any(t:t " + operator + " " + right + ")");
                    forms.add("tags/all(t:" + left + " " + operator + " (" + right + "))");
                }
            }
        }
        assertThat(forms).hasSize(20580);
        List<String> thrown = new ArrayList<>();
        for (String form : forms) {
            try {
                if (QueryModel.parse(form) instanceof Filter filter) {
                    FilterClause.of(filter);
                }
            } catch (RuntimeException exception) {
                thrown.add(form + " -> " + exception);
            }
        }
        assertThat(thrown.size()).as("forms that threw, the first: %s", thrown.stream().findFirst().orElse(""))
            .isZero();
    }

    private static String clause(String text) {
        FilterClause clause = FilterClause.of(filter(text));
        assertThat(clause.refusal()).as(text).isEqualTo(Optional.empty());
        return clause.condition();
    }

    private static Map<String, Object> parameters(String text) {
        return FilterClause.of(filter(text)).parameters();
    }

    private static Filter filter(String text) {
        QueryModel.Reading read = QueryModel.parse(text);
        assertThat(read).as(text).isInstanceOf(Filter.class);
        return (Filter) read;
    }
}
