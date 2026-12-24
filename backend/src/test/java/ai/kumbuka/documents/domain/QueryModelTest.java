/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The model the filter of {@code query} is read against (REA-0001 S8): the
 * fields of a document and of a section, each named as the member of the
 * answer, the fields that name a person ({@code trashed_by}, {@code creator}
 * and {@code contributor} of a document, {@code creator} and
 * {@code contributor} of a section), the navigation of a section to
 * its document, Olingo's parser reading the grammar, the refusals it keeps for
 * the resolution of the fields, the bounds of a filter, and the fingerprint of
 * the form the parser delivered.
 */
class QueryModelTest {

    @Test
    void the_fields_are_the_system_fields_named_as_the_members_of_an_answer() {
        assertThat(List.of(QueryModel.Field.values())).extracting(QueryModel.Field::member).containsExactly("slug",
            "title", "purpose", "language", "summary", "existence", "trashed_by", "trashed_at", "created_at",
            "updated_at", "creator", "contributor", "version", "folder", "tags", "derived_summary_state");
        assertThat(List.of(QueryModel.Field.values())).filteredOn(QueryModel.Field::actor).as("the person fields")
            .extracting(QueryModel.Field::member).containsExactly("trashed_by", "creator", "contributor");
        assertThat(List.of(QueryModel.Field.values())).filteredOn(QueryModel.Field::absent)
            .extracting(QueryModel.Field::member)
            .containsExactly("summary", "trashed_by", "trashed_at", "creator", "contributor");
        assertThat(QueryModel.Field.named("creator")).as("resolved").map(QueryModel.Field::attribute)
            .contains("creator");
        assertThat(QueryModel.Field.named("contributor")).map(QueryModel.Field::attribute).contains("contributor");
        assertThat(QueryModel.Field.named("author")).as("no field of the model").isEmpty();
    }

    @Test
    void the_fields_of_a_section_are_named_as_the_members_of_its_object_and_creator_and_contributor_name_a_person() {
        assertThat(List.of(QueryModel.SectionField.values())).extracting(QueryModel.SectionField::member)
            .containsExactly("slug", "title", "ordinal", "size", "language_effective", "availability", "valid_from",
                "valid_until", "protected", "existence", "version", "created_at", "updated_at", "creator",
                "contributor", "tags", "derived_summary_state");
        assertThat(List.of(QueryModel.SectionField.values())).filteredOn(QueryModel.SectionField::absent)
            .extracting(QueryModel.SectionField::member)
            .containsExactly("valid_from", "valid_until", "creator", "contributor");
        assertThat(List.of(QueryModel.SectionField.values())).filteredOn(QueryModel.SectionField::actor)
            .as("the person fields of a section").extracting(QueryModel.SectionField::member)
            .containsExactly("creator", "contributor");
        assertThat(QueryModel.SectionField.named("creator")).map(QueryModel.SectionField::attribute)
            .contains("creator");
        assertThat(QueryModel.SectionField.named("contributor")).map(QueryModel.SectionField::attribute)
            .contains("contributor");
        assertThat(QueryModel.SectionField.named("body")).as("the text is no field of a filter").isEmpty();
        assertThat(QueryModel.Target.spellings()).containsExactly("document", "section");
        assertThat(QueryModel.Target.spelled("sections")).isEmpty();
    }

    @Test
    void the_parser_reads_every_field_of_a_section_and_every_field_of_its_document_under_document() {
        for (String text : new String[] {"slug eq 'a'", "title ne 'a'", "ordinal gt 1", "size le 10",
            "language_effective in ('en', 'de')", "availability eq 'expired'", "valid_from eq null",
            "valid_until lt 2026-12-22T10:00:00Z", "protected eq true", "false ne protected",
            "existence eq 'trashed'", "version ge 2", "created_at gt 2026-12-22T10:00:00Z",
            "updated_at le 2026-12-22T10:00:00+01:00", "tags/any(t: t eq 'a')", "tags/all(t: t in ('a', 'b'))",
            "derived_summary_state in ('absent', 'stale')", "document/slug eq 'handbuch'",
            "document/folder in ('default')", "document/tags/any(t: t eq 'component:router')",
            "document/derived_summary_state eq 'stale'", "document/trashed_by eq null", "creator eq 'a'",
            "contributor ne null", "creator eq null", "document/creator eq 'a'", "document/contributor in ('a')",
            "contains(document/title, 'a') and startswith(title, 'b')", "document/existence ne 'live'"}) {
            assertThat(QueryModel.parse(text, QueryModel.Target.SECTION)).as(text)
                .isInstanceOfSatisfying(Filter.class, filter -> {
                    assertThat(filter.expression()).isPresent();
                    assertThat(filter.refusal()).isEmpty();
                });
        }
    }

    @Test
    void a_field_the_model_of_the_target_does_not_know_is_predicate_unknown_naming_it_under_its_object() {
        Map<String, String> sections = new LinkedHashMap<>();
        for (String name : new String[] {"author", "body", "purpose", "summary", "language",
            "folder", "trashed_by", "trashed_at"}) {
            sections.put(name + " eq 'x'", "filter." + name);
        }
        sections.put("document/author eq 'x'", "filter.document.author");
        sections.put("document/editor eq 'x'", "filter.document.editor");
        sections.put("document/body eq 'x'", "filter.document.body");
        sections.put("document/ordinal eq 1", "filter.document.ordinal");
        sections.put("document/availability eq 'x'", "filter.document.availability");
        sections.put("slug eq 'a' or document/author eq 'x'", "filter.document.author");
        sections.forEach((text, offender) -> assertThat(QueryModel.parse(text, QueryModel.Target.SECTION)).as(text)
            .isInstanceOfSatisfying(Filter.class, filter -> assertThat(filter.refusal()).contains(new Filter.Refusal(
                DocumentsException.Reason.PREDICATE_UNKNOWN, List.of(offender)))));
        Map<String, String> documents = new LinkedHashMap<>();
        for (String name : new String[] {"ordinal", "size", "availability", "protected", "valid_until",
            "language_effective"}) {
            documents.put(name + " eq 'x'", "filter." + name);
        }
        documents.put("document/slug eq 'x'", "filter.document");
        documents.forEach((text, offender) -> assertThat(QueryModel.parse(text)).as(text)
            .isInstanceOfSatisfying(Filter.class, filter -> assertThat(filter.refusal()).contains(new Filter.Refusal(
                DocumentsException.Reason.PREDICATE_UNKNOWN, List.of(offender)))));
    }

    @Test
    void an_in_on_the_navigation_itself_is_unreadable_and_the_bounds_hold_under_document_too() {
        assertThat(QueryModel.parse("document in ('a')", QueryModel.Target.SECTION))
            .isInstanceOf(QueryModel.Unreadable.class);
        String navigated = String.join(" and ", Collections.nCopies(32, "document/version gt 1"));
        assertThat(QueryModel.parse(navigated, QueryModel.Target.SECTION)).isInstanceOf(Filter.class);
        assertThat(QueryModel.parse(navigated + " and document/version gt 1", QueryModel.Target.SECTION))
            .isEqualTo(new QueryModel.Unreadable(0));
        assertThat(QueryModel.parse(String.join(" and ", Collections.nCopies(33,
            "document/tags/any(t: t eq 'a')")), QueryModel.Target.SECTION)).isEqualTo(new QueryModel.Unreadable(0));
    }

    @Test
    void the_parser_reads_every_operator_and_function_of_this_step() {
        for (String text : new String[] {"slug eq 'a'", "title ne 'a'", "version gt 1", "version ge 1",
            "created_at lt 2026-12-22T10:00:00Z", "updated_at le 2026-12-22T10:00:00+01:00",
            "summary eq null", "trashed_by ne null", "trashed_at eq null", "language in ('en', 'de')",
            "contains(title, 'a')", "startswith(purpose, 'a')", "endswith(folder, 'a')",
            "slug eq 'a' and (title eq 'b' or not (version gt 2))", "tags/any(t: t eq 'component:router')",
            "tags/all(t: t in ('a', 'b'))", "tags/any(t:t eq 'a')", "existence eq 'trashed'"}) {
            assertThat(QueryModel.parse(text)).as(text).isInstanceOfSatisfying(Filter.class, filter -> {
                assertThat(filter.expression()).isPresent();
                assertThat(filter.refusal()).isEmpty();
            });
        }
    }

    @Test
    void a_text_that_holds_u0000_anywhere_is_unreadable_without_a_position_on_both_targets() {
        String nul = "\u0000";
        for (String text : new String[] {"slug eq '" + nul + "'", "contains(title,'" + nul + "')",
            "title in ('a','" + nul + "')", "tags/any(t: t eq '" + nul + "')", nul + "slug eq 'a'"}) {
            for (QueryModel.Target target : QueryModel.Target.values()) {
                assertThat(QueryModel.parse(text, target)).as(target + ": " + text.replace(nul, "<NUL>"))
                    .isEqualTo(new QueryModel.Unreadable(0));
            }
        }
        assertThat(QueryModel.parse("document/slug eq '" + nul + "'", QueryModel.Target.SECTION))
            .isEqualTo(new QueryModel.Unreadable(0));
        assertThat(QueryModel.parse("slug eq 'a\u0001'")).as("another control character is a value like any")
            .isInstanceOf(Filter.class);
    }

    @Test
    void a_text_out_of_the_grammar_is_unreadable_with_the_character_the_parser_stopped_at() {
        assertThat(QueryModel.parse("slug eq 'a';drop")).isEqualTo(new QueryModel.Unreadable(12));
        assertThat(QueryModel.parse("slug eq 'a' and (")).isEqualTo(new QueryModel.Unreadable(18));
        assertThat(QueryModel.parse("title eq")).isEqualTo(new QueryModel.Unreadable(7));
        assertThat(QueryModel.parse("tags/any(t: t eq 'a');x")).as("a position in the text sent, blanks counted")
            .isEqualTo(new QueryModel.Unreadable(22));
        assertThat(QueryModel.parse("")).isInstanceOf(QueryModel.Unreadable.class);
    }

    @Test
    void a_field_the_model_does_not_know_is_kept_as_predicate_unknown_naming_it() {
        for (String name : new String[] {"author", "editor", "body", "Slug", "Creator"}) {
            assertThat(QueryModel.parse(name + " eq 'x'")).as(name).isInstanceOfSatisfying(Filter.class, filter -> {
                assertThat(filter.expression()).isEmpty();
                assertThat(filter.refusal()).contains(new Filter.Refusal(DocumentsException.Reason.PREDICATE_UNKNOWN,
                    List.of("filter." + name)));
            });
        }
        assertThat(QueryModel.parse("slug eq 'a' and author eq 'x'")).as("in a later branch")
            .isInstanceOfSatisfying(Filter.class, filter -> assertThat(filter.refusal().map(Filter.Refusal::offenders))
                .contains(List.of("filter.author")));
    }

    @Test
    void a_literal_of_the_wrong_type_is_kept_as_argument_invalid_on_the_filter() {
        for (String text : new String[] {"title eq 5", "created_at gt '2026'", "tags eq 'a'"}) {
            assertThat(QueryModel.parse(text)).as(text).isInstanceOfSatisfying(Filter.class, filter ->
                assertThat(filter.refusal()).contains(new Filter.Refusal(DocumentsException.Reason.ARGUMENT_INVALID,
                    List.of("filter"))));
        }
    }

    @Test
    void the_bounds_of_a_filter_hold_at_their_limit_and_refuse_beyond_it() {
        assertThat(QueryModel.parse(comparisons(32))).isInstanceOf(Filter.class);
        assertThat(QueryModel.parse(comparisons(33))).isEqualTo(new QueryModel.Unreadable(0));
        assertThat(QueryModel.parse(lambdas(32))).as("32 lambdas with one eq each").isInstanceOf(Filter.class);
        assertThat(QueryModel.parse(lambdas(33))).as("33 lambdas: one comparison each, over the bound")
            .isEqualTo(new QueryModel.Unreadable(0));
        assertThat(QueryModel.parse(negations(7))).as("seven negations and a comparison: nesting 8")
            .isInstanceOf(Filter.class);
        assertThat(QueryModel.parse(negations(8))).isEqualTo(new QueryModel.Unreadable(0));
        assertThat(QueryModel.parse(list(50))).isInstanceOf(Filter.class);
        assertThat(QueryModel.parse(list(51))).isEqualTo(new QueryModel.Unreadable(0));
        String padded = "slug eq '" + "a".repeat(QueryModel.TEXT_MAXIMUM - 10) + "'";
        assertThat(padded).hasSize(QueryModel.TEXT_MAXIMUM);
        assertThat(QueryModel.parse(padded)).isInstanceOf(Filter.class);
        assertThat(QueryModel.parse(padded + " ")).isEqualTo(new QueryModel.Unreadable(0));
    }

    @Test
    void the_brackets_held_open_at_once_are_bounded_before_the_parser() {
        assertThat(QueryModel.parse(grouped(32))).as("32 brackets open at once").isInstanceOf(Filter.class);
        assertThat(QueryModel.parse(grouped(33))).isEqualTo(new QueryModel.Unreadable(0));
        assertThat(QueryModel.parse("title in (" + "(".repeat(32) + "'a'" + ")".repeat(32) + ")"))
            .as("a list after in opens a bracket too").isEqualTo(new QueryModel.Unreadable(0));
        assertThat(QueryModel.parse("tags/any(t: t in ('a'))")).isInstanceOf(Filter.class);
    }

    @Test
    void brackets_in_a_text_literal_count_nothing_also_after_a_doubled_quote() {
        String brackets = "(".repeat(40) + "[{";
        assertThat(QueryModel.depth("title eq '" + brackets + "'")).isZero();
        assertThat(QueryModel.depth("title eq 'it''s " + brackets + "'")).isZero();
        assertThat(QueryModel.parse("title eq 'it''s " + brackets + "'")).isInstanceOf(Filter.class);
        assertThat(QueryModel.depth("(title eq 'a(') and (slug eq ')')")).isEqualTo(1);
    }

    @Test
    void the_forms_that_overflowed_the_parser_are_refused_on_a_small_stack_and_nothing_is_thrown()
            throws InterruptedException {
        Map<String, Object> forms = new LinkedHashMap<>();
        Object unreadable = new QueryModel.Unreadable(0);
        forms.put(grouped(900), unreadable);
        forms.put("(".repeat(1990), unreadable);
        forms.put("title in (" + "(".repeat(900) + "'a'" + ")".repeat(900) + ")", unreadable);
        forms.put("tolower(".repeat(220) + "title" + ")".repeat(220) + " eq 'a'", unreadable);
        forms.put(grouped(300), unreadable);
        forms.put("1" + " in 1".repeat(399), unreadable);
        forms.put("true" + " eq true".repeat(249), unreadable);
        forms.put("1" + " add 1".repeat(332) + " gt 1", unreadable);
        forms.put("true" + " and true".repeat(221), unreadable);
        forms.put("slug" + " in slug".repeat(249), unreadable);
        forms.put("true" + " or true".repeat(249), unreadable);
        forms.put("[\"'\"," + "[".repeat(990), new QueryModel.Unreadable(1));
        forms.put("tolower(".repeat(32) + "1" + ")".repeat(32) + " in 1".repeat(90), new QueryModel.Unreadable(258));
        forms.put("not ".repeat(400) + "slug eq 'a'", new Filter.Refusal(DocumentsException.Reason.PREDICATE_UNKNOWN,
            List.of("filter.not")));
        forms.put("title eq geography'SRID=0;Collection(Point(1 2),Point(3 4))'", new Filter.Refusal(
            DocumentsException.Reason.PREDICATE_UNKNOWN, List.of("filter.geography")));
        assertThat(forms.keySet()).allSatisfy(form -> assertThat(form).hasSizeLessThanOrEqualTo(
            QueryModel.TEXT_MAXIMUM));
        Map<String, Object> read = Collections.synchronizedMap(new LinkedHashMap<>());
        List<Throwable> thrown = Collections.synchronizedList(new ArrayList<>());
        Thread small = new Thread(null, () -> forms.keySet().forEach(form -> read.put(form, answer(
            QueryModel.parse(form)))), "small-stack", 256 * 1024);
        small.setUncaughtExceptionHandler((thread, error) -> thrown.add(error));
        small.start();
        small.join();
        assertThat(thrown).as("nothing is thrown on 256 KB").isEmpty();
        forms.forEach((form, expected) -> assertThat(read.get(form)).as(form.substring(0, Math.min(40,
            form.length()))).isEqualTo(expected));
    }

    @Test
    void the_operators_are_bounded_while_the_parser_reads() {
        String negated = String.join(" and ", Collections.nCopies(32, "not tags/any(t:t eq 'a')"));
        assertThat(QueryModel.parse(negated)).as("32 comparisons, 31 and, 32 not").isInstanceOf(Filter.class);
        assertThat(QueryModel.parse(negated + " and slug eq 'a'")).as("one comparison more")
            .isEqualTo(new QueryModel.Unreadable(0));
        assertThat(QueryModel.parse("(" + String.join(" or ", Collections.nCopies(32,
            "not (tags/any(t: t in ('a','b')))")) + ")")).isInstanceOf(Filter.class);
        assertThat(QueryModel.parse("true" + " and true".repeat(64))).as("64 operators beside the comparisons")
            .isInstanceOf(Filter.class);
        assertThat(QueryModel.parse("true" + " and true".repeat(65))).isEqualTo(new QueryModel.Unreadable(0));
    }

    @Test
    void an_operand_without_a_primitive_type_that_the_parser_throws_on_is_unreadable_with_its_position() {
        assertThat(QueryModel.parse("null in ('a')")).isEqualTo(new QueryModel.Unreadable(9));
        assertThat(QueryModel.parse("(null) in (1)")).isEqualTo(new QueryModel.Unreadable(11));
        assertThat(QueryModel.parse("@p in (1)")).isEqualTo(new QueryModel.Unreadable(7));
        assertThat(QueryModel.parse("tags/any(t:null in ('a'))")).isEqualTo(new QueryModel.Unreadable(20));
        assertThat(QueryModel.parse("$it in (1)")).isEqualTo(new QueryModel.Unreadable(8));
        assertThat(QueryModel.parse("5 in ($it)")).isEqualTo(new QueryModel.Unreadable(11));
        assertThat(QueryModel.parse("null add 'a' eq 1")).isEqualTo(new QueryModel.Unreadable(14));
        assertThat(QueryModel.parse(String.join(" and ", Collections.nCopies(32, "version gt 1"))
            + " and null in ('a')")).as("the operator over the bound is an in without a typed left operand")
            .isEqualTo(new QueryModel.Unreadable(0));
    }

    @Test
    void an_in_without_a_list_is_read_and_its_form_differs_from_the_one_with_a_list() {
        for (String text : new String[] {"title in null", "title in 'a'", "title in slug", "tags/any(t:t in 'a')"}) {
            assertThat(QueryModel.parse(text)).as(text).isInstanceOfSatisfying(Filter.class, filter ->
                assertThat(filter.refusal()).isEmpty());
        }
        assertThat(((Filter) QueryModel.parse("title in 'a'")).fingerprint())
            .isNotEqualTo(((Filter) QueryModel.parse("title in ('a')")).fingerprint());
    }

    @Test
    void a_json_literal_is_never_read_and_is_unreadable_with_its_position() {
        assertThat(QueryModel.parse("title eq [1]")).isEqualTo(new QueryModel.Unreadable(10));
        assertThat(QueryModel.parse("title eq {\"a\":1}")).isEqualTo(new QueryModel.Unreadable(10));
        assertThat(QueryModel.parse("[\"'\",[[1]]]")).isEqualTo(new QueryModel.Unreadable(1));
    }

    /** What a reading answers: the refusal of a filter that holds one, the reading itself otherwise. */
    private static Object answer(QueryModel.Reading reading) {
        return reading instanceof Filter filter && filter.refusal().isPresent() ? filter.refusal().get() : reading;
    }

    @Test
    void a_long_conjunction_is_one_level_and_a_change_of_operator_another() {
        Filter flat = (Filter) QueryModel.parse(comparisons(20));
        assertThat(QueryModel.nesting(flat.expression().orElseThrow())).isEqualTo(2);
        Filter mixed = (Filter) QueryModel.parse("slug eq 'a' and (slug eq 'b' or (slug eq 'c' and slug eq 'd'))");
        assertThat(QueryModel.nesting(mixed.expression().orElseThrow())).isEqualTo(4);
        Filter lambda = (Filter) QueryModel.parse("tags/any(t: t eq 'a' or t eq 'b')");
        assertThat(QueryModel.comparisons(lambda.expression().orElseThrow())).isEqualTo(2);
    }

    @Test
    void the_fingerprint_reads_the_form_and_not_the_whitespace() {
        String one = ((Filter) QueryModel.parse("tags/any(t: t eq 'a') and slug eq 'b'")).fingerprint();
        String spaced = ((Filter) QueryModel.parse("tags/any(t:t eq 'a')   and  slug eq 'b'")).fingerprint();
        String other = ((Filter) QueryModel.parse("tags/any(t: t eq 'a') or slug eq 'b'")).fingerprint();
        assertThat(spaced).isEqualTo(one);
        assertThat(other).isNotEqualTo(one);
        assertThat(((Filter) QueryModel.parse("slug eq 'a b'")).fingerprint())
            .isNotEqualTo(((Filter) QueryModel.parse("slug eq 'a  b'")).fingerprint())
            .as("blanks inside a literal are part of its value");
    }

    @Test
    void a_lambda_head_inside_a_literal_keeps_its_blanks() {
        Filter filter = (Filter) QueryModel.parse("title eq 'tags/any( t : x'");
        assertThat(QueryModel.canonical(filter.expression().orElseThrow())).contains("'tags/any( t : x'");
    }

    private static String grouped(int count) {
        return "(".repeat(count) + "title eq 'a'" + ")".repeat(count);
    }

    private static String comparisons(int count) {
        return String.join(" and ", Collections.nCopies(count, "version gt 1"));
    }

    private static String lambdas(int count) {
        return String.join(" and ", Collections.nCopies(count, "tags/any(t: t eq 'a')"));
    }

    private static String negations(int count) {
        return "not (".repeat(count) + "slug eq 'a'" + ")".repeat(count);
    }

    private static String list(int count) {
        return "slug in (" + String.join(", ", Collections.nCopies(count, "'a'")) + ")";
    }
}
