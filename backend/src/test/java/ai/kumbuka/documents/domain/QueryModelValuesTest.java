/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The reading of a filter of {@code query} that names the values of declared
 * fields: before the scope is looked at, a name under {@code values/} waits
 * for the fields of the folder and the grammar the parser reads before it is
 * decided as before; against the fields of the folder it resolves or is
 * refused naming {@code filter.values.<name>} or
 * {@code filter.document.values.<name>}; a folder without fields -- {@code *}
 * and {@code default} -- refuses every such name; the fingerprint a cursor
 * binds tells two such filters apart by field and by literal, and one that
 * names no value keeps the fingerprint it had; and the filter of a relation of
 * {@code expand} and of the export, read against the system fields alone,
 * know no {@code values/}, as before.
 */
class QueryModelValuesTest {

    private static final List<QueryField> FIELDS = List.of(
        new QueryField(UUID.fromString("00000000-0000-4000-8000-0000000000b1"), "a", "number", false),
        new QueryField(UUID.fromString("00000000-0000-4000-8000-0000000000b2"), "b", "number", false),
        new QueryField(UUID.fromString("00000000-0000-4000-8000-0000000000b3"), "tags_of", "text", true));

    @Test
    void a_name_under_values_waits_for_the_fields_of_the_folder_and_keeps_no_text_in_its_form() {
        for (QueryModel.Target target : QueryModel.Target.values()) {
            QueryModel.Reading read = QueryModel.parseQuery("values/a eq 1", target);
            assertThat(read).as(target.toString()).isInstanceOfSatisfying(Filter.class, filter -> {
                assertThat(filter.deferred()).isPresent();
                assertThat(filter.expression()).isEmpty();
                assertThat(filter.refusal()).isEmpty();
                assertThat(filter.toString()).as("the text is never shown").doesNotContain("values/a eq 1");
            });
        }
        assertThat(QueryModel.parseQuery("document/values/a eq 1", QueryModel.Target.SECTION))
            .isInstanceOfSatisfying(Filter.class, filter -> assertThat(filter.deferred()).isPresent());
    }

    @Test
    void the_grammar_before_the_first_name_under_values_is_decided_before_the_scope_as_before() {
        assertThat(QueryModel.parseQuery("title eq 'a' ) and values/a eq 1", QueryModel.Target.DOCUMENT))
            .isEqualTo(new QueryModel.Unreadable(14));
        assertThat(QueryModel.parseQuery("title eq 'a' and (", QueryModel.Target.DOCUMENT))
            .isEqualTo(new QueryModel.Unreadable(19));
        assertThat(QueryModel.parseQuery("x".repeat(QueryModel.TEXT_MAXIMUM + 1), QueryModel.Target.DOCUMENT))
            .isEqualTo(new QueryModel.Unreadable(0));
        assertThat(QueryModel.parseQuery("nope eq 1 and values/a eq 1", QueryModel.Target.DOCUMENT))
            .as("a system field the model does not know is refused as before, without the folder")
            .isInstanceOfSatisfying(Filter.class, filter -> {
                assertThat(filter.deferred()).isEmpty();
                assertThat(filter.refusal()).contains(new Filter.Refusal(DocumentsException.Reason.PREDICATE_UNKNOWN,
                    List.of("filter.nope")));
            });
    }

    @Test
    void against_the_fields_of_the_folder_a_name_resolves_or_is_unknown_under_its_path() {
        Filter read = waiting("values/a eq 1 and values/tags_of/any(v: v eq 'x')", QueryModel.Target.DOCUMENT)
            .against(FIELDS);
        assertThat(read.expression()).isPresent();
        assertThat(read.refusal()).isEmpty();
        assertThat(read.deferred()).isEmpty();
        assertThat(waiting("values/c eq 1", QueryModel.Target.DOCUMENT).against(FIELDS).refusal())
            .contains(new Filter.Refusal(DocumentsException.Reason.PREDICATE_UNKNOWN, List.of("filter.values.c")));
        assertThat(waiting("values/a eq 1 and values/c eq 1", QueryModel.Target.SECTION).against(FIELDS).refusal())
            .contains(new Filter.Refusal(DocumentsException.Reason.PREDICATE_UNKNOWN, List.of("filter.values.c")));
        assertThat(waiting("document/values/c eq 1", QueryModel.Target.SECTION).against(FIELDS).refusal())
            .contains(new Filter.Refusal(DocumentsException.Reason.PREDICATE_UNKNOWN,
                List.of("filter.document.values.c")));
        assertThat(waiting("values/a eq 1 and nope eq 1", QueryModel.Target.DOCUMENT).against(FIELDS).refusal())
            .as("a system field after a value is refused where the fields are resolved")
            .contains(new Filter.Refusal(DocumentsException.Reason.PREDICATE_UNKNOWN, List.of("filter.nope")));
        assertThat(QueryModel.parseQuery("values/a eq 1 and (", QueryModel.Target.DOCUMENT))
            .as("a defect of the grammar after a value is refused before the scope, with its position")
            .isEqualTo(new QueryModel.Unreadable(20));
        assertThat(waiting("values/a eq 'x' and title eq 'a'", QueryModel.Target.DOCUMENT).against(FIELDS)
            .refusal()).as("a literal of the wrong type of a declared field before the end waits for the fields "
            + "and is refused there, naming the filter")
            .contains(new Filter.Refusal(DocumentsException.Reason.ARGUMENT_INVALID, List.of("filter")));
    }

    @Test
    void a_folder_without_fields_refuses_every_name_under_values() {
        assertThat(waiting("values/a eq 1", QueryModel.Target.DOCUMENT).against(List.of()).refusal())
            .contains(new Filter.Refusal(DocumentsException.Reason.PREDICATE_UNKNOWN, List.of("filter.values.a")));
        assertThat(waiting("document/values/a eq 1", QueryModel.Target.SECTION).against(List.of()).refusal())
            .contains(new Filter.Refusal(DocumentsException.Reason.PREDICATE_UNKNOWN,
                List.of("filter.document.values.a")));
    }

    @Test
    void the_fingerprint_tells_fields_and_literals_apart_and_a_filter_without_values_keeps_its_own() {
        String a1 = waiting("values/a eq 1", QueryModel.Target.DOCUMENT).fingerprint();
        String b1 = waiting("values/b eq 1", QueryModel.Target.DOCUMENT).fingerprint();
        String a2 = waiting("values/a eq 2", QueryModel.Target.DOCUMENT).fingerprint();
        assertThat(List.of(a1, b1, a2)).doesNotHaveDuplicates();
        assertThat(waiting("values/a eq 1", QueryModel.Target.DOCUMENT).against(FIELDS).fingerprint())
            .as("read again, it keeps the fingerprint its cursor was bound with").isEqualTo(a1);
        assertThat(waiting("values/c eq 1", QueryModel.Target.DOCUMENT).fingerprint())
            .as("a filter on an unknown field shares no fingerprint with a valid one").isNotIn(a1, b1, a2);
        Filter plain = (Filter) QueryModel.parseQuery("title eq 'a'", QueryModel.Target.DOCUMENT);
        assertThat(plain.deferred()).isEmpty();
        assertThat(plain.fingerprint()).as("a filter without values keeps the fingerprint it had before the values, "
            + "measured on the base of this change, so that a cursor handed out then stays valid")
            .isEqualTo("add9b68c6b73925b8dce7e9eed4a9c388908e46eaf1d7d76d34b1f851610723d");
        assertThat(plain.fingerprint()).isNotIn(a1, b1, a2);
    }

    @Test
    void the_member_values_compared_on_its_own_names_no_field_and_is_invalid_naming_the_filter() {
        assertThat(waiting("values eq 1", QueryModel.Target.DOCUMENT).refusal())
            .contains(Filter.Refusal.invalid("filter"));
        assertThat(waiting("document/values eq 1", QueryModel.Target.SECTION).refusal())
            .contains(Filter.Refusal.invalid("filter"));
        assertThat(QueryModel.parseQuery("values eq 1 and title eq 'a'", QueryModel.Target.DOCUMENT))
            .as("a type the parser refuses before the end is a defect of the grammar, as on a system field")
            .isEqualTo(new QueryModel.Unreadable(13));
    }

    @Test
    void the_filter_of_expand_and_of_the_export_knows_no_values() {
        for (QueryModel.Target target : QueryModel.Target.values()) {
            assertThat(QueryModel.parse("values/a eq 1", target)).as(target.toString())
                .isInstanceOfSatisfying(Filter.class, filter -> {
                    assertThat(filter.deferred()).isEmpty();
                    assertThat(filter.refusal()).contains(new Filter.Refusal(
                        DocumentsException.Reason.PREDICATE_UNKNOWN, List.of("filter.values")));
                });
        }
    }

    private static Filter waiting(String text, QueryModel.Target target) {
        QueryModel.Reading read = QueryModel.parseQuery(text, target);
        assertThat(read).as(text).isInstanceOf(Filter.class);
        return (Filter) read;
    }
}
