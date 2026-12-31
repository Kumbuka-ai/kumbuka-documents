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
import ai.kumbuka.documents.domain.QueryField;
import ai.kumbuka.documents.domain.QueryModel;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The translation of a filter on the values of declared fields into the
 * condition of the statement of a page (DEC-0060 C9, C12; the order of the
 * filter by values): each predicate an {@code EXISTS} or a {@code NOT EXISTS}
 * on the value and its elements, bound to the scope, to the owner -- the
 * document, the section, or under {@code document/} the document of the
 * section -- and to the identity of the field definition, every literal a
 * bound parameter in the form it compares by, the stored form compared by its
 * type through a cast that stands under the field definition, a field that is
 * {@code many} only through {@code any} and {@code all}; and the refusals of
 * what the service does not carry, each naming the field under
 * {@code filter.values.} or {@code filter.document.values.}. The expected
 * conditions and parameters are written out here, never taken from the class.
 */
class FilterClauseValuesTest {

    private static final Instant NOW = Instant.parse("2026-12-28T06:00:00Z");
    private static final UUID AMOUNT = UUID.fromString("00000000-0000-4000-8000-0000000000a1");
    private static final UUID FLAG = UUID.fromString("00000000-0000-4000-8000-0000000000a2");
    private static final UUID DAY = UUID.fromString("00000000-0000-4000-8000-0000000000a3");
    private static final UUID AT = UUID.fromString("00000000-0000-4000-8000-0000000000a4");
    private static final UUID CLOCK = UUID.fromString("00000000-0000-4000-8000-0000000000a5");
    private static final UUID SPAN = UUID.fromString("00000000-0000-4000-8000-0000000000a6");
    private static final UUID NOTE = UUID.fromString("00000000-0000-4000-8000-0000000000a7");
    private static final UUID LEVEL = UUID.fromString("00000000-0000-4000-8000-0000000000a8");
    private static final UUID LINK = UUID.fromString("00000000-0000-4000-8000-0000000000a9");
    private static final UUID SECRET = UUID.fromString("00000000-0000-4000-8000-0000000000aa");
    private static final UUID LABELS = UUID.fromString("00000000-0000-4000-8000-0000000000ab");
    private static final UUID SCORES = UUID.fromString("00000000-0000-4000-8000-0000000000ac");
    private static final UUID FLAGS = UUID.fromString("00000000-0000-4000-8000-0000000000ad");
    private static final List<QueryField> FIELDS = List.of(
        new QueryField(AMOUNT, "amount", "number", false),
        new QueryField(FLAG, "flag", "boolean", false),
        new QueryField(DAY, "day", "date", false),
        new QueryField(AT, "at", "datetime", false),
        new QueryField(CLOCK, "clock", "time", false),
        new QueryField(SPAN, "span", "duration", false),
        new QueryField(NOTE, "note", "text", false),
        new QueryField(LEVEL, "level", "choice", false),
        new QueryField(LINK, "link", "ref", false),
        new QueryField(SECRET, "secret", "secret_ref", false),
        new QueryField(LABELS, "labels", "text", true),
        new QueryField(SCORES, "scores", "number", true),
        new QueryField(FLAGS, "flags", "boolean", true));

    /** The subquery over the value of the document and its element at position 0, for parameter {@code d}. */
    private static String first(String definition) {
        return "EXISTS (SELECT 1 FROM FieldValue v0, FieldValueItem i0 WHERE i0.fieldValueId = v0.id AND "
            + "v0.documentId = d.id AND v0.scopeId = :scope AND i0.scopeId = :scope AND v0.fieldDefinitionId = "
            + definition + " AND i0.position = 0";
    }

    /** The comparison of the element by its cast, under the definition {@code definition}, cast to a whole number. */
    private static String typed(String definition, String comparison, String parameters) {
        return "cast(sql('(CASE WHEN ? = ? THEN (CASE WHEN " + comparison + " THEN 1 ELSE 0 END) ELSE 0 END)', "
            + "v0.fieldDefinitionId, " + definition + ", i0.value, " + parameters + ") as Integer) = 1";
    }

    @Test
    void a_number_is_compared_as_an_exact_decimal_by_a_cast_under_its_definition() {
        assertThat(clause("values/amount gt 10")).isEqualTo(first(":f1") + " AND "
            + typed(":f1", "cast(? as numeric) > cast(? as numeric)", "cast(:f0 as String)") + ")");
        assertThat(parameters("values/amount gt 10")).isEqualTo(Map.of("f0", "10", "f1", AMOUNT));
        assertThat(parameters("values/amount eq 1.50")).as("the literal as sent, read exactly")
            .containsEntry("f0", "1.50");
        assertThat(parameters("values/amount lt -1")).containsEntry("f0", "-1");
        assertThat(parameters("values/amount eq 0.12345678901234567890"))
            .as("twenty digits of the fraction stay twenty, never a binary floating point value")
            .containsEntry("f0", "0.12345678901234567890");
        assertThat(parameters("values/amount eq 1e3")).as("an exponent in plain notation")
            .containsEntry("f0", "1000");
        assertThat(clause("values/amount in (1, 2.5)")).isEqualTo(first(":f2") + " AND "
            + typed(":f2", "cast(? as numeric) IN (cast(? as numeric), cast(? as numeric))",
            "cast(:f0 as String), cast(:f1 as String)") + ")");
        assertThat(parameters("values/amount in (1, 2.5)")).isEqualTo(Map.of("f0", "1", "f1", "2.5", "f2", AMOUNT));
    }

    @Test
    void each_type_is_compared_by_its_own_kind_and_the_literal_takes_the_form_it_compares_by() {
        assertThat(clause("values/day ge 2026-12-01")).isEqualTo(first(":f1") + " AND "
            + typed(":f1", "(? COLLATE \"C\") >= (? COLLATE \"C\")", "cast(:f0 as String)") + ")");
        assertThat(parameters("values/day ge 2026-12-01")).containsEntry("f0", "2026-12-01");
        assertThat(clause("values/at lt 2026-12-20T10:18:00+01:00")).isEqualTo(first(":f1") + " AND "
            + typed(":f1", "(left(?, 23) COLLATE \"C\") < (? COLLATE \"C\")",
            "cast(:f0 as String)") + ")");
        assertThat(parameters("values/at lt 2026-12-20T10:18:00+01:00")).as("the offset converted to UTC")
            .containsEntry("f0", "2026-12-20T09:18:00.000");
        assertThat(parameters("values/at gt 2026-12-20T09:18:00.0005Z")).as("a literal finer than the millisecond "
            + "keeps its further digits, and orders after the millisecond it begins with")
            .containsEntry("f0", "2026-12-20T09:18:00.0005");
        assertThat(parameters("values/at ge 0001-01-01T00:00:00Z")).as("the first year in four digits")
            .containsEntry("f0", "0001-01-01T00:00:00.000");
        assertThat(parameters("values/day lt 0001-01-02")).containsEntry("f0", "0001-01-02");
        assertThat(clause("values/day in (2026-12-01, 2026-12-02)")).isEqualTo(first(":f2") + " AND "
            + typed(":f2", "(? COLLATE \"C\") IN ((? COLLATE \"C\"), (? COLLATE \"C\"))",
            "cast(:f0 as String), cast(:f1 as String)") + ")");
        assertThat(clause("values/clock le 12:00:00")).isEqualTo(first(":f1") + " AND "
            + typed(":f1", "(? COLLATE \"C\") <= (? COLLATE \"C\")", "cast(:f0 as String)") + ")");
        assertThat(parameters("values/clock le 12:00:00")).as("a time of day in its stored form")
            .containsEntry("f0", "12:00:00.000");
        assertThat(parameters("values/clock eq 12:00:00.000000001")).as("finer than the millisecond, every "
            + "digit kept, so that it orders right after 12:00:00.000 and never equals it")
            .containsEntry("f0", "12:00:00.000000001");
        assertThat(parameters("values/clock gt 12:00:00.0005")).containsEntry("f0", "12:00:00.0005");
        assertThat(clause("values/span gt duration'PT90M'")).isEqualTo(first(":f1") + " AND "
            + typed(":f1", "cast(? as numeric) > cast(? as numeric)", "cast(:f0 as String)") + ")");
        assertThat(parameters("values/span gt duration'PT90M'")).as("a duration as its milliseconds")
            .containsEntry("f0", "5400000");
        assertThat(parameters("values/span eq duration'P1DT0.5S'")).containsEntry("f0", "86400500");
        assertThat(clause("values/flag eq true")).isEqualTo(first(":f1") + " AND i0.value = :f0)");
        assertThat(parameters("values/flag ne false")).containsEntry("f0", "false");
        assertThat(clause("values/note gt 'm'")).isEqualTo(first(":f1") + " AND i0.value > :f0)");
        assertThat(clause("values/level in ('low', 'gone')")).isEqualTo(first(":f2") + " AND i0.value IN (:f0, :f1))");
        assertThat(parameters("values/level eq 'removed-later'")).as("a choice is not held against its list")
            .containsEntry("f0", "removed-later");
        assertThat(parameters("values/link eq 'not an address'")).as("a ref is not read as an address")
            .containsEntry("f0", "not an address");
        assertThat(parameters("values/secret eq 'vault:x'")).containsEntry("f0", "vault:x");
    }

    @Test
    void ne_and_null_are_two_valued_on_a_value_the_owner_may_lack() {
        assertThat(clause("values/note ne 'a'")).isEqualTo("NOT " + first(":f1") + " AND i0.value = :f0)");
        assertThat(clause("values/note eq null")).isEqualTo("NOT " + first(":f0") + ")");
        assertThat(clause("values/note ne null")).isEqualTo(first(":f0") + ")");
        assertThat(parameters("values/note eq null")).isEqualTo(Map.of("f0", NOTE));
        assertThat(clause("'a' lt values/note")).as("a literal on the left reads the other way round")
            .isEqualTo(first(":f1") + " AND i0.value > :f0)");
        assertThat(clause("contains(values/note, '5%_')")).isEqualTo(first(":f1") + " AND i0.value LIKE :f0 "
            + "ESCAPE '!')");
        assertThat(parameters("contains(values/note, '5%_')")).containsEntry("f0", "%5!%!_%");
        assertThat(parameters("startswith(values/note, 'a')")).containsEntry("f0", "a%");
        assertThat(parameters("endswith(values/note, 'a')")).containsEntry("f0", "%a");
    }

    @Test
    void a_field_that_is_many_is_compared_by_any_and_all_over_every_element() {
        String elements = "EXISTS (SELECT 1 FROM FieldValue v0, FieldValueItem i0 WHERE i0.fieldValueId = v0.id AND "
            + "v0.documentId = d.id AND v0.scopeId = :scope AND i0.scopeId = :scope AND v0.fieldDefinitionId = :f0";
        assertThat(clause("values/labels/any(v: v eq 'a')")).isEqualTo(elements + " AND i0.value = :f1)");
        assertThat(clause("values/labels/all(v: v in ('a', 'b'))"))
            .isEqualTo("NOT " + elements + " AND (NOT i0.value IN (:f1, :f2)))");
        assertThat(clause("values/labels/any(v: v eq 'a' or not (v eq 'b'))"))
            .isEqualTo(elements + " AND (i0.value = :f1 OR (NOT i0.value = :f2)))");
        assertThat(clause("values/scores/any(v: v eq 1.5)")).isEqualTo(elements + " AND "
            + typed(":f0", "cast(? as numeric) = cast(? as numeric)", "cast(:f1 as String)") + ")");
        assertThat(parameters("values/flags/any(v: v eq true)")).isEqualTo(Map.of("f0", FLAGS, "f1", "true"));
    }

    @Test
    void the_values_of_a_section_are_its_own_and_under_document_those_of_its_document() {
        String own = "EXISTS (SELECT 1 FROM FieldValue v0, FieldValueItem i0 WHERE i0.fieldValueId = v0.id AND "
            + "v0.sectionId = s.id AND v0.scopeId = :scope AND i0.scopeId = :scope AND v0.fieldDefinitionId = :f1 "
            + "AND i0.position = 0 AND i0.value = :f0)";
        assertThat(sectionClause("values/note eq 'a'")).isEqualTo(own);
        assertThat(sectionClause("document/values/note eq 'a'")).isEqualTo(own.replace("v0.sectionId = s.id",
            "v0.documentId = d.id"));
        assertThat(sectionClause("values/note eq 'a' and document/values/note eq 'b'"))
            .as("each predicate its own subquery and aliases").contains("v0.sectionId = s.id")
            .contains("v1.documentId = d.id");
        FilterClause both = FilterClause.ofSections(read("values/note eq 'a' and document/values/note eq 'b' and "
            + "values/note ne 'c'", QueryModel.Target.SECTION), NOW);
        assertThat(both.values()).as("each field and path once, in the order named: note under values/ and under document/values/")
            .extracting(FilterClause.ValuePath::path)
            .containsExactly("filter.values.note", "filter.document.values.note");
    }

    @Test
    void no_text_of_the_caller_stands_in_the_statement() {
        String hostile = "x'' OR 1=1; DELETE FROM FieldValue v -- /* */ SELECT";
        String condition = clause("values/note eq '" + hostile + "'");
        assertThat(condition).doesNotContain("DELETE").doesNotContain("OR 1=1");
        assertThat(parameters("values/note eq '" + hostile + "'"))
            .containsEntry("f0", "x' OR 1=1; DELETE FROM FieldValue v -- /* */ SELECT");
    }

    @Test
    void what_the_service_does_not_carry_on_a_value_is_refused_naming_its_field() {
        Map<String, String> documents = new LinkedHashMap<>();
        documents.put("values/flag gt true", "filter.values.flag");
        documents.put("values/level gt 'a'", "filter.values.level");
        documents.put("values/link le 'a'", "filter.values.link");
        documents.put("values/flag in (true)", "filter.values.flag");
        documents.put("values/amount gt null", "filter.values.amount");
        documents.put("contains(values/level, 'a')", "filter.values.level");
        documents.put("values/labels/$count gt 1", "filter.values.labels");
        documents.put("values/labels/any()", "filter.values.labels");
        documents.put("values/labels/any(v: v gt 'a')", "filter.values.labels");
        documents.put("values/labels/any(v: v eq null)", "filter.values.labels");
        documents.put("values/at gt 9999-12-31T23:59:59-01:00", "filter.values.at");
        documents.put("values/at lt 0001-01-01T00:00:00+01:00", "filter.values.at");
        documents.put("values/day eq 0000-01-01", "filter.values.day");
        documents.put("values/day lt 10000-01-01", "filter.values.day");
        documents.put("values/clock eq 12:00:00.1234567891", "filter.values.clock");
        documents.put("values/amount in (1, 'a')", "filter");
        documents.forEach((text, offender) -> assertThat(FilterClause.of(read(text, QueryModel.Target.DOCUMENT))
            .refusal()).as(text).contains(new Filter.Refusal(DocumentsException.Reason.ARGUMENT_INVALID,
            List.of(offender))));
        assertThat(FilterClause.ofSections(read("document/values/flag gt true", QueryModel.Target.SECTION), NOW)
            .refusal()).contains(new Filter.Refusal(DocumentsException.Reason.ARGUMENT_INVALID,
            List.of("filter.document.values.flag")));
    }

    @Test
    void the_parser_refuses_a_literal_of_the_wrong_type_and_a_many_field_as_a_whole_naming_the_filter() {
        for (String text : List.of("values/amount eq 'x'", "values/labels eq 'a'", "contains(values/amount, '1')",
            "values/flag eq 1", "values/day eq 2026-12-01T00:00:00Z")) {
            assertThat(FilterClause.of(read(text, QueryModel.Target.DOCUMENT)).refusal()).as(text)
                .contains(new Filter.Refusal(DocumentsException.Reason.ARGUMENT_INVALID, List.of("filter")));
        }
    }

    @Test
    void a_filter_that_waits_for_the_fields_of_its_folder_is_never_translated_as_it_stands() {
        QueryModel.Reading waiting = QueryModel.parseQuery("values/note eq 'a'", QueryModel.Target.DOCUMENT);
        assertThat(waiting).isInstanceOfSatisfying(Filter.class, filter -> assertThat(filter.deferred()).isPresent());
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> FilterClause.of((Filter) waiting))
            .isInstanceOf(IllegalStateException.class);
    }

    private static Filter read(String text, QueryModel.Target target) {
        QueryModel.Reading waiting = QueryModel.parseQuery(text, target);
        assertThat(waiting).as(text).isInstanceOf(Filter.class);
        return ((Filter) waiting).against(FIELDS);
    }

    private static String clause(String text) {
        FilterClause clause = FilterClause.of(read(text, QueryModel.Target.DOCUMENT));
        assertThat(clause.refusal()).as(text).isEqualTo(Optional.empty());
        return clause.condition();
    }

    private static Map<String, Object> parameters(String text) {
        FilterClause clause = FilterClause.of(read(text, QueryModel.Target.DOCUMENT));
        assertThat(clause.refusal()).as(text).isEqualTo(Optional.empty());
        return clause.parameters();
    }

    private static String sectionClause(String text) {
        FilterClause clause = FilterClause.ofSections(read(text, QueryModel.Target.SECTION), NOW);
        assertThat(clause.refusal()).as(text).isEqualTo(Optional.empty());
        return clause.condition();
    }
}
