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
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The reading of the grammar of a filter of {@code query} that names the
 * values of declared fields, before the scope is looked at: a defect of the
 * grammar anywhere in the text, after a name under {@code values/} too, is
 * refused there with its position; and no text is refused there that some
 * declaration of the folder takes. The second half is checked by trying,
 * for each text, every declaration of its names among the ten types of the
 * community catalogue, single and {@code many}: where one declaration reads
 * the text without a refusal, the reading before the scope waits for the
 * fields and refuses nothing; where every declaration refuses it, that
 * reading may refuse it or wait.
 */
class QueryModelGrammarTest {

    private static final List<String> TYPES = List.of("boolean", "number", "date", "datetime", "time", "duration",
        "text", "choice", "ref", "secret_ref");
    private static final Pattern NAME = Pattern.compile("values/([a-z][a-z0-9_]*)");

    @Test
    void a_defect_of_the_grammar_after_a_name_under_values_is_refused_before_the_scope_with_its_position() {
        assertThat(QueryModel.parseQuery("values/a eq 1 and (", QueryModel.Target.DOCUMENT))
            .isEqualTo(new QueryModel.Unreadable(20));
        assertThat(QueryModel.parseQuery("document/values/a eq 1 and values/b eq 2 and )", QueryModel.Target.SECTION))
            .isEqualTo(new QueryModel.Unreadable(46));
        assertThat(QueryModel.parseQuery("values/labels/any(v: v eq 'a') and values/b gt 2026-01-01 and (",
            QueryModel.Target.DOCUMENT)).isEqualTo(new QueryModel.Unreadable(64));
        assertThat(QueryModel.parseQuery("values/a eq 1 and nope eq 2 and (", QueryModel.Target.DOCUMENT))
            .as("past a system name the model does not know as well").isEqualTo(new QueryModel.Unreadable(34));
        assertThat(QueryModel.parseQuery("values/a eq 1 and title eq [\"x\"]", QueryModel.Target.DOCUMENT))
            .as("a JSON literal is never read").isEqualTo(new QueryModel.Unreadable(28));
        assertThat(QueryModel.parseQuery("values/a eq 1 and " + String.join(" and ",
            java.util.Collections.nCopies(33, "slug ne 'x'")), QueryModel.Target.DOCUMENT))
            .as("a bound").isEqualTo(new QueryModel.Unreadable(0));
    }

    @Test
    void what_only_the_fields_of_the_folder_decide_waits_for_them() {
        for (String text : List.of("values/a eq 1", "values/nope eq 1", "values/a eq 'x' and title eq 'a'",
            "values/flag gt true", "values/labels eq 'a'", "values/labels/$count gt 1", "values/labels/any()",
            "values/a eq 1 and document/values/x eq 1", "values/a eq 1 and nope eq 2",
            "values/a eq 1 and nope/any(t: t eq 1)")) {
            assertThat(QueryModel.parseQuery(text, QueryModel.Target.DOCUMENT)).as(text)
                .isInstanceOfSatisfying(Filter.class, filter -> assertThat(filter.deferred()).isPresent());
        }
    }

    @Test
    void no_text_some_declaration_of_the_folder_takes_is_refused_before_the_scope() {
        List<String> texts = List.of(
            "values/a eq 1", "values/a ne 1.5", "values/a gt -1", "values/a ge 0.12345678901234567890",
            "values/a lt 1e3", "values/a le 10", "values/a in (1, 2.5)", "10 gt values/a", "values/a eq null",
            "values/a ne null", "values/a eq true", "values/a ne false", "values/a eq 2026-01-10",
            "values/a gt 2026-06-01T12:00:00+02:00", "values/a in (2026-06-01T00:00:00Z)", "values/a lt 12:00:00",
            "values/a ge 08:30:00.000", "values/a gt duration'PT90M'", "values/a in (duration'PT120M')",
            "values/a eq 'Alpha note'", "values/a in ('a', 'b')", "contains(values/a, '%_')",
            "startswith(values/a, 'Al')", "endswith(values/a, 'note')", "values/a gt 'B'",
            "values/a/any(v: v eq 'red')", "values/a/any(v: v in ('blue', 'green'))",
            "values/a/all(v: v eq 'red')", "values/a/any(v: v eq 'red' and not (v eq 'blue'))",
            "values/a/any(v: v eq 2.00)", "values/a/all(v: v in (1.5, 2))", "values/a/any(v: v eq true)",
            "values/a/any(v: v eq 2026-01-01)", "values/a/all(v: v in (2026-06-01T00:00:00Z))",
            "values/a eq true or values/b lt 0", "not (values/a gt 1)", "values/a eq 'open' and values/b gt 100",
            "values/a gt 0 and slug ne 'alpha'", "values/a eq 'open' and version ge 1 and existence eq 'live'",
            "values/a ne 10 and values/a ne 9 and values/a ne null", "values/a eq true and values/a eq false",
            "document/values/a eq 1 and values/b eq 2", "document/values/a/any(v: v eq 'x')",
            "values/a eq 5 and document/values/a eq 10", "contains(document/values/a, 'x') and values/b ne null",
            "values/a eq 1 and tags/any(t: t eq 'x')", "values/a eq 1 and derived_summary_state in ('present')");
        for (String text : texts) {
            QueryModel.Target target = text.contains("document/") ? QueryModel.Target.SECTION
                : QueryModel.Target.DOCUMENT;
            List<String> names = names(text);
            List<List<QueryField>> declarations = declarations(names);
            boolean taken = declarations.stream().anyMatch(fields -> QueryModel.parse(text, target, fields)
                instanceof Filter filter && filter.refusal().isEmpty());
            assertThat(taken).as("some declaration takes it: " + text).isTrue();
            assertThat(QueryModel.parseQuery(text, target)).as(text)
                .isInstanceOfSatisfying(Filter.class, filter -> assertThat(filter.deferred()).isPresent());
        }
    }

    @Test
    void a_text_the_reading_before_the_scope_refuses_is_refused_by_every_declaration() {
        List<String> refused = List.of("values/a eq 1 and (", "values/a eq 1 and values/a/any(v: v eq 1)",
            "values/x/foo eq 1", "values/a eq 1 and title eq 5 and slug eq 'x'",
            "values/a/any(v: v eq 1) and values/a eq 1 and title eq 'a'");
        for (String text : refused) {
            assertThat(QueryModel.parseQuery(text, QueryModel.Target.DOCUMENT)).as(text)
                .isInstanceOf(QueryModel.Unreadable.class);
            for (List<QueryField> fields : declarations(names(text))) {
                QueryModel.Reading reading = QueryModel.parse(text, QueryModel.Target.DOCUMENT, fields);
                assertThat(reading instanceof Filter filter && filter.refusal().isEmpty())
                    .as(text + " under " + fields).isFalse();
            }
        }
    }

    /** The distinct names a text spells under {@code values/}, in their order. */
    private static List<String> names(String text) {
        Set<String> names = new LinkedHashSet<>();
        Matcher matcher = NAME.matcher(text);
        while (matcher.find()) {
            names.add(matcher.group(1));
        }
        return List.copyOf(names);
    }

    /** Every declaration of {@code names} among the ten types, single and many. */
    private static List<List<QueryField>> declarations(List<String> names) {
        List<List<QueryField>> declarations = new ArrayList<>();
        declarations.add(List.of());
        for (String name : names) {
            List<List<QueryField>> next = new ArrayList<>();
            for (List<QueryField> partial : declarations) {
                for (String type : TYPES) {
                    for (boolean many : new boolean[] {false, true}) {
                        List<QueryField> fields = new ArrayList<>(partial);
                        fields.add(new QueryField(UUID.nameUUIDFromBytes((name + type + many).getBytes(
                            java.nio.charset.StandardCharsets.UTF_8)), name, type, many));
                        next.add(fields);
                    }
                }
            }
            declarations = next;
        }
        return declarations;
    }
}
