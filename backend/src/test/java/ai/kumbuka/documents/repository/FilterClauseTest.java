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
 * The translation of a filter into a JPQL condition (REA-0001 S8), for both
 * targets: every value a bound parameter, every attribute from the table of
 * the model, each comparison two-valued on a field an object may lack, the
 * lambdas over the tags an {@code EXISTS} bound to their object and the
 * scope, the state of the machine summary an {@code EXISTS} or a
 * {@code NOT EXISTS} bound to its object and the scope, the fields of a
 * section a read computes compared as computed, and the refusals of what the
 * service does not carry, each naming the field, under {@code document} where
 * it is a field of the document of a section.
 */
class FilterClauseTest {

    private static final Instant NOW = Instant.parse("2026-12-23T06:00:00.123456Z");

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
    void creator_and_contributor_of_a_document_are_texts_it_may_lack_and_name_a_person() {
        assertThat(clause("creator eq 'probe-writer'"))
            .isEqualTo("(d.creator IS NOT NULL AND d.creator = :f0)");
        assertThat(parameters("creator eq 'probe-writer'")).isEqualTo(Map.of("f0", "probe-writer"));
        assertThat(clause("contributor ne 'probe-second'")).as("ne is true where the value is absent")
            .isEqualTo("(d.contributor IS NULL OR d.contributor <> :f0)");
        assertThat(clause("creator in ('a', 'b')")).isEqualTo("(d.creator IS NOT NULL AND d.creator IN :f0)");
        assertThat(parameters("creator in ('a', 'b')")).isEqualTo(Map.of("f0", List.of("a", "b")));
        assertThat(clause("startswith(contributor, 'probe-')"))
            .isEqualTo("(d.contributor IS NOT NULL AND d.contributor LIKE :f0 ESCAPE '!')");
        assertThat(clause("creator eq null")).isEqualTo("d.creator IS NULL");
        assertThat(clause("contributor ne null")).isEqualTo("d.contributor IS NOT NULL");
        for (String text : new String[] {"creator eq 'x'", "contributor eq 'x'", "title eq 'a' or creator eq 'x'",
            "not (contributor ne 'x')", "creator eq null", "contains(contributor, 'x')",
            "title eq 'a' and (slug eq 'b' or not (creator in ('x')))"}) {
            assertThat(FilterClause.of(filter(text)).touchesActor()).as(text).isTrue();
        }
        assertThat(FilterClause.of(filter("created_at gt 2026-12-22T10:00:00Z")).touchesActor()).isFalse();
    }

    @Test
    void creator_and_contributor_of_a_section_are_its_own_and_those_of_its_document_follow_document() {
        assertThat(sectionClause("creator eq 'a'")).isEqualTo("(s.creator IS NOT NULL AND s.creator = :f0)");
        assertThat(sectionClause("contributor eq null")).isEqualTo("s.contributor IS NULL");
        assertThat(sectionClause("document/creator eq 'a'")).isEqualTo("(d.creator IS NOT NULL AND d.creator = :f0)");
        assertThat(sectionClause("document/contributor ne 'a'"))
            .isEqualTo("(d.contributor IS NULL OR d.contributor <> :f0)");
        for (String text : new String[] {"creator eq 'x'", "contributor ne null", "slug eq 'a' or creator eq 'x'",
            "not (contributor eq 'x')", "document/creator eq 'x'", "not (document/contributor ne 'x')",
            "slug eq 'a' or document/creator eq null", "endswith(document/contributor, 'x')"}) {
            assertThat(FilterClause.ofSections(sectionFilter(text), NOW).touchesActor()).as(text).isTrue();
        }
        assertThat(FilterClause.ofSections(sectionFilter("created_at eq 2026-12-22T10:00:00Z"), NOW).touchesActor())
            .isFalse();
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
        assertThat(FilterClause.of(filter("author eq 'a'")).refusal()).as("the refusal the parser found")
            .contains(new Filter.Refusal(DocumentsException.Reason.PREDICATE_UNKNOWN, List.of("filter.author")));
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

    @Test
    void the_fields_of_a_section_name_the_section_and_those_under_document_its_document() {
        assertThat(sectionClause("slug eq 'intro'")).isEqualTo("s.slug = :f0");
        assertThat(sectionClause("document/slug eq 'handbuch'")).isEqualTo("d.slug = :f0");
        assertThat(sectionClause("document/folder in ('default')")).isEqualTo("d.folder IN :f0");
        assertThat(sectionClause("ordinal gt 2 and language_effective eq 'de'"))
            .isEqualTo("(s.ordinal > :f0 AND s.languageEffective = :f1)");
        assertThat(sectionClause("version le 3 or created_at lt 2026-12-22T10:00:00Z or updated_at ge "
            + "2026-12-22T10:00:00Z")).isEqualTo("((s.version <= :f0 OR s.createdAt < :f1) OR s.updatedAt >= :f2)");
        assertThat(sectionClause("valid_until eq null")).isEqualTo("s.validUntil IS NULL");
        assertThat(sectionClause("valid_from ne 2026-12-22T10:00:00Z"))
            .isEqualTo("(s.validFrom IS NULL OR s.validFrom <> :f0)");
        assertThat(sectionClause("document/summary eq null")).isEqualTo("d.summary IS NULL");
        assertThat(sectionClause("contains(document/title, 'a')")).isEqualTo("d.title LIKE :f0 ESCAPE '!'");
    }

    @Test
    void protected_is_compared_with_eq_and_ne_on_a_truth_value_in_both_orders() {
        assertThat(sectionClause("protected eq true")).isEqualTo("s.guarded = :f0");
        assertThat(sectionParameters("protected eq true")).isEqualTo(Map.of("f0", true));
        assertThat(sectionClause("false ne protected")).isEqualTo("s.guarded <> :f0");
        assertThat(sectionParameters("false ne protected")).isEqualTo(Map.of("f0", false));
    }

    @Test
    void the_size_is_counted_by_the_store_and_the_availability_and_existence_are_compared_as_a_read_shows_them() {
        assertThat(sectionClause("size gt 10")).isEqualTo("cast(octet_length(s.body) as Long) > :f0");
        assertThat(sectionParameters("size gt 10")).isEqualTo(Map.of("f0", 10L));
        assertThat(sectionClause("availability eq 'expired'")).isEqualTo("CASE WHEN s.availability IN ('active', "
            + "'inactive') AND s.validUntil IS NOT NULL AND s.validUntil <= :f1 THEN 'expired' ELSE s.availability END"
            + " = :f0");
        assertThat(sectionParameters("availability eq 'expired'")).as("the time of the call, bound")
            .isEqualTo(Map.of("f0", "expired", "f1", NOW));
        assertThat(sectionClause("existence ne 'live'"))
            .isEqualTo("CASE WHEN d.existence = 'trashed' THEN 'trashed' ELSE s.existence END <> :f0");
        assertThat(sectionClause("document/existence eq 'trashed'")).isEqualTo("d.existence = :f0");
    }

    @Test
    void the_tags_of_a_section_are_its_own_and_those_under_document_the_tags_of_its_document() {
        assertThat(sectionClause("tags/any(t: t eq 'a')")).isEqualTo("EXISTS (SELECT 1 FROM TagAttachment t0"
            + " WHERE t0.sectionId = s.id AND t0.scopeId = :scope AND (t0.token = :f0))");
        assertThat(sectionClause("document/tags/any(t: t eq 'component:router')")).isEqualTo("EXISTS (SELECT 1 FROM"
            + " TagAttachment t0 WHERE t0.documentId = d.id AND t0.scopeId = :scope AND (t0.token = :f0))");
        assertThat(sectionClause("document/tags/all(t: t in ('a'))")).isEqualTo("NOT EXISTS (SELECT 1 FROM"
            + " TagAttachment t0 WHERE t0.documentId = d.id AND t0.scopeId = :scope AND NOT (t0.token IN :f0))");
    }

    @Test
    void the_state_of_the_machine_summary_is_an_exists_bound_to_the_object_and_the_scope() {
        String bound = "SELECT 1 FROM MachineField m0 WHERE m0.sectionId = s.id AND m0.scopeId = :scope"
            + " AND m0.name = :f0";
        assertThat(sectionClause("derived_summary_state eq 'absent'")).isEqualTo("NOT EXISTS (" + bound + ")");
        assertThat(sectionClause("derived_summary_state eq 'present'"))
            .isEqualTo("EXISTS (" + bound + " AND m0.inputVersion = s.version)");
        assertThat(sectionClause("'stale' eq derived_summary_state"))
            .isEqualTo("EXISTS (" + bound + " AND m0.inputVersion <> s.version)");
        assertThat(sectionClause("derived_summary_state ne 'stale'"))
            .isEqualTo("(NOT EXISTS (" + bound + " AND m0.inputVersion <> s.version))");
        assertThat(sectionParameters("derived_summary_state eq 'absent'")).isEqualTo(Map.of("f0", "summary"));
        assertThat(sectionClause("document/derived_summary_state eq 'present'")).isEqualTo("EXISTS (SELECT 1 FROM "
            + "MachineField m0 WHERE m0.documentId = d.id AND m0.scopeId = :scope AND m0.name = :f0 AND "
            + "m0.inputVersion = d.version)");
        assertThat(clause("derived_summary_state eq 'absent'")).as("on the target document").isEqualTo("NOT EXISTS ("
            + "SELECT 1 FROM MachineField m0 WHERE m0.documentId = d.id AND m0.scopeId = :scope AND m0.name = :f0)");
    }

    @Test
    void a_state_that_is_none_of_the_three_matches_nothing_with_eq_and_everything_with_ne() {
        assertThat(sectionClause("derived_summary_state eq 'missing'")).isEqualTo("1 = 0");
        assertThat(sectionParameters("derived_summary_state eq 'missing'")).as("no parameter the condition lacks")
            .isEmpty();
        assertThat(sectionParameters("derived_summary_state in ('missing', 'stale')")).as("one per state named")
            .isEqualTo(Map.of("f0", "summary"));
        assertThat(sectionClause("derived_summary_state ne 'missing'")).isEqualTo("(NOT 1 = 0)");
        assertThat(sectionClause("derived_summary_state in ('missing', 'Absent')")).isEqualTo("1 = 0");
        assertThat(sectionClause("derived_summary_state in ('stale', 'missing', 'absent', 'stale')"))
            .isEqualTo("(NOT EXISTS (SELECT 1 FROM MachineField m0 WHERE m0.sectionId = s.id AND m0.scopeId = :scope"
                + " AND m0.name = :f0) OR EXISTS (SELECT 1 FROM MachineField m1 WHERE m1.sectionId = s.id AND "
                + "m1.scopeId = :scope AND m1.name = :f1 AND m1.inputVersion <> s.version))");
    }

    @Test
    void what_the_service_does_not_carry_on_a_section_is_refused_naming_the_field_under_its_object() {
        Map<String, String> refused = new java.util.LinkedHashMap<>();
        refused.put("document eq null", "filter");
        refused.put("document ne null", "filter");
        refused.put("document/tags/$count gt 1", "filter.document.tags");
        refused.put("document/tags/any()", "filter.document.tags");
        refused.put("document/slug eq slug", "filter.document.slug");
        refused.put("$it/slug eq 'a'", "filter");
        refused.put("$it/document/slug eq 'a'", "filter");
        refused.put("protected", "filter.protected");
        refused.put("not protected", "filter.protected");
        refused.put("protected gt false", "filter.protected");
        refused.put("protected in (true)", "filter.protected");
        refused.put("protected eq null", "filter.protected");
        refused.put("derived_summary_state gt 'absent'", "filter.derived_summary_state");
        refused.put("derived_summary_state lt 'absent'", "filter.derived_summary_state");
        refused.put("derived_summary_state eq null", "filter.derived_summary_state");
        refused.put("derived_summary_state ne null", "filter.derived_summary_state");
        refused.put("contains(derived_summary_state, 'a')", "filter.derived_summary_state");
        refused.put("startswith(derived_summary_state, 'a')", "filter.derived_summary_state");
        refused.put("derived_summary_state in ('absent', null)", "filter");
        refused.put("document/derived_summary_state ge 'stale'", "filter.document.derived_summary_state");
        refused.put("tolower(document/title) eq 'a'", "filter.document.title");
        refused.put("tags/any(t: contains(t, 'a'))", "filter.tags");
        refused.put("size eq 1.5", "filter.size");
        refused.put("valid_until gt null", "filter.valid_until");
        refused.put("slug eq null", "filter.slug");
        refused.forEach((text, offender) -> assertThat(FilterClause.ofSections(sectionFilter(text), NOW).refusal())
            .as(text).contains(new Filter.Refusal(DocumentsException.Reason.ARGUMENT_INVALID, List.of(offender))));
        assertThat(FilterClause.ofSections(sectionFilter("purpose eq 'a'"), NOW).refusal())
            .as("the refusal the parser found").contains(new Filter.Refusal(
                DocumentsException.Reason.PREDICATE_UNKNOWN, List.of("filter.purpose")));
    }

    @Test
    void a_section_clause_knows_whether_it_touches_who_trashed_and_whether_it_names_an_existence() {
        for (String text : new String[] {"document/trashed_by eq 'x'", "not (document/trashed_by ne 'x')",
            "slug eq 'a' or document/trashed_by eq null", "contains(document/trashed_by, 'x')"}) {
            assertThat(FilterClause.ofSections(sectionFilter(text), NOW).touchesActor()).as(text).isTrue();
        }
        assertThat(FilterClause.ofSections(sectionFilter("document/trashed_at eq null"), NOW).touchesActor())
            .isFalse();
        for (String text : new String[] {"existence eq 'live'", "slug eq 'a' or document/existence ne 'live'",
            "not (existence eq 'trashed')"}) {
            assertThat(FilterClause.ofSections(sectionFilter(text), NOW).namesExistence()).as(text).isTrue();
        }
        assertThat(FilterClause.ofSections(sectionFilter("availability eq 'active'"), NOW).namesExistence())
            .isFalse();
    }

    @Test
    void no_filter_of_the_matrix_on_the_model_of_a_section_throws() {
        String[] operands = {"null", "1", "'a'", "true", "slug", "protected", "size", "availability", "tags",
            "derived_summary_state", "document", "document/slug", "document/tags", "document/trashed_by",
            "document/derived_summary_state", "$it", "$it/document", "(null)", "2026-12-22T10:00:00Z"};
        String[] operators = {"eq", "ne", "gt", "ge", "lt", "le", "in", "has", "and", "or", "add", "mod"};
        List<String> forms = new ArrayList<>();
        for (String left : operands) {
            for (String operator : operators) {
                for (String right : operands) {
                    forms.add(left + " " + operator + " " + right);
                    forms.add(left + " " + operator + " (" + right + ")");
                    forms.add("not (" + left + " " + operator + " " + right + ")");
                    forms.add("document/tags/any(t:" + left + " " + operator + " " + right + ")");
                    forms.add("tags/all(t:t " + operator + " (" + right + "))");
                }
            }
        }
        assertThat(forms).hasSize(21660);
        List<String> thrown = new ArrayList<>();
        for (String form : forms) {
            try {
                if (QueryModel.parse(form, QueryModel.Target.SECTION) instanceof Filter filter) {
                    FilterClause.ofSections(filter, NOW);
                }
            } catch (RuntimeException exception) {
                thrown.add(form + " -> " + exception);
            }
        }
        assertThat(thrown.size()).as("forms that threw, the first: %s", thrown.stream().findFirst().orElse(""))
            .isZero();
    }

    @Test
    void a_time_outside_the_years_1_to_9999_in_utc_is_refused_naming_its_field_before_it_is_bound() {
        String before = "-9999-01-01T00:00:00Z";
        Map<String, String> documents = new java.util.LinkedHashMap<>();
        documents.put("created_at gt " + before, "filter.created_at");
        documents.put("updated_at in (" + before + ")", "filter.updated_at");
        documents.put("updated_at in (2026-12-22T10:00:00Z, " + before + ")", "filter.updated_at");
        documents.put(before + " lt created_at", "filter.created_at");
        documents.put("trashed_at eq " + before, "filter.trashed_at");
        documents.put("created_at ge 0000-12-31T23:59:59.999999Z", "filter.created_at");
        documents.put("created_at lt 0001-01-01T00:00:00+01:00", "filter.created_at");
        documents.put("updated_at le 9999-12-31T23:59:59-14:00", "filter.updated_at");
        documents.put("not (updated_at ne " + before + ")", "filter.updated_at");
        documents.forEach((text, offender) -> assertThat(FilterClause.of(filter(text)).refusal()).as(text)
            .contains(new Filter.Refusal(DocumentsException.Reason.ARGUMENT_INVALID, List.of(offender))));
        Map<String, String> sections = new java.util.LinkedHashMap<>();
        sections.put("valid_from ge " + before, "filter.valid_from");
        sections.put("document/created_at lt " + before, "filter.document.created_at");
        sections.put("document/trashed_at eq " + before, "filter.document.trashed_at");
        sections.put("created_at in (" + before + ")", "filter.created_at");
        sections.put("valid_until gt 0000-12-31T23:59:59.999999Z", "filter.valid_until");
        sections.forEach((text, offender) -> assertThat(FilterClause.ofSections(sectionFilter(text), NOW).refusal())
            .as(text).contains(new Filter.Refusal(DocumentsException.Reason.ARGUMENT_INVALID, List.of(offender))));
        assertThat(parameters("created_at ge 0001-01-01T00:00:00Z")).as("the first time of the range")
            .isEqualTo(Map.of("f0", Instant.parse("0001-01-01T00:00:00Z")));
        assertThat(parameters("created_at lt 9999-12-31T23:59:59.999999Z")).as("the last time of the range")
            .isEqualTo(Map.of("f0", Instant.parse("9999-12-31T23:59:59.999999Z")));
        assertThat(parameters("created_at ge 0001-01-01T00:00:00-01:00")).as("an offset that leads into it")
            .isEqualTo(Map.of("f0", Instant.parse("0001-01-01T01:00:00Z")));
    }

    private static String sectionClause(String text) {
        FilterClause clause = FilterClause.ofSections(sectionFilter(text), NOW);
        assertThat(clause.refusal()).as(text).isEqualTo(Optional.empty());
        return clause.condition();
    }

    private static Map<String, Object> sectionParameters(String text) {
        return FilterClause.ofSections(sectionFilter(text), NOW).parameters();
    }

    private static Filter sectionFilter(String text) {
        QueryModel.Reading read = QueryModel.parse(text, QueryModel.Target.SECTION);
        assertThat(read).as(text).isInstanceOf(Filter.class);
        return (Filter) read;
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
