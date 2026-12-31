/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.contract;

import ai.kumbuka.documents.DatabaseResource;
import ai.kumbuka.documents.WithoutRealm;
import ai.kumbuka.documents.contract.OutlineCalls.Surface;
import ai.kumbuka.documents.contract.QueryCalls.Way;
import ai.kumbuka.documents.platform.CallerPermissions;
import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import org.jboss.logmanager.ExtLogRecord;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.logging.SimpleFormatter;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The refusals of query that the filter by the values of declared fields and
 * the sort by a value add, each raised on this verb (C8.8), on {@code GET}, on
 * {@code POST .../$query} and on the tool, against the running service and
 * PostgreSQL under the real roles (C22.3): the code, the status and the path
 * as the order names them, and neither the answer nor a log line of the call
 * repeating a value the call sent (C13.1). A field the folder does not
 * define, every name under {@code values/} with the folder {@code *} and with
 * {@code default}, a literal of the wrong type of each type (refused by the
 * parser, which names {@code filter}), an operator, a function or a form the
 * service does not carry on a value, a time outside the years 1 to 9999; the
 * sort by a value, decided before the scope is looked at; a scope the caller
 * does not see, which answers {@code NOT_FOUND} before any field is resolved
 * (C1.3); and the cursor, bound to the fingerprint of its filter, so that a
 * cursor of {@code values/a eq 1} is foreign to {@code values/b eq 1} and to
 * {@code values/a eq 2}.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
@OidcSecurity(claims = @Claim(key = "azp", value = WithoutRealm.CONSOLE))
class QueryValueRefusalIT {

    private static final String SCOPE = "query-values-refusal";
    private static final String FOLDER = "ledger";
    private static final String SENT = "sent7f3d";
    private static final String DECLARATION = "{\"a\":{\"type\":\"number\"},\"b\":{\"type\":\"number\"},"
        + "\"flag\":{\"type\":\"boolean\"},\"day\":{\"type\":\"date\"},\"at\":{\"type\":\"datetime\"},"
        + "\"clock\":{\"type\":\"time\"},\"span\":{\"type\":\"duration\"},\"note\":{\"type\":\"text\"},"
        + "\"level\":{\"type\":\"choice\",\"choices\":[{\"name\":\"open\"}]},\"link\":{\"type\":\"ref\"},"
        + "\"secret\":{\"type\":\"secret_ref\"},\"labels\":{\"type\":\"text\",\"many\":true}}";

    private static boolean laid;

    private final List<String> lines = new CopyOnWriteArrayList<>();
    private final Handler catcher = new Handler() {
        private final SimpleFormatter format = new SimpleFormatter();

        @Override
        public void publish(LogRecord line) {
            String message = line instanceof ExtLogRecord formatted ? formatted.getFormattedMessage()
                : format.formatMessage(line);
            lines.add(message + " " + Arrays.toString(line.getParameters()) + (line.getThrown() == null ? ""
                : " " + line.getThrown()));
        }

        @Override
        public void flush() {
            // every line is held as it comes
        }

        @Override
        public void close() {
            // nothing to release
        }
    };

    private static synchronized void ready() {
        if (laid) {
            return;
        }
        DatabaseResource.scope(SCOPE);
        ValueCalls.declared(SCOPE, FOLDER, DECLARATION);
        ValueCalls.created(Surface.REST, SCOPE, FOLDER, "one", "{\"a\":1,\"b\":1}");
        ValueCalls.created(Surface.REST, SCOPE, FOLDER, "two", "{\"a\":1,\"b\":1}");
        ValueCalls.created(Surface.REST, SCOPE, FOLDER, "three", "{\"a\":2}");
        laid = true;
    }

    @BeforeEach
    void catchTheLines() {
        catcher.setLevel(Level.ALL);
        Logger.getLogger("").addHandler(catcher);
    }

    @AfterEach
    void release() {
        Logger.getLogger("").removeHandler(catcher);
        assertThat(lines).as("no log line repeats a value the calls sent")
            .noneMatch(line -> line.contains(SENT) || line.contains(SENT.toUpperCase()));
    }

    @Test
    void a_field_the_folder_does_not_define_is_predicate_unknown_and_with_every_folder_and_default_every_one_is() {
        ready();
        for (Way way : Way.values()) {
            refusedNaming(way, QueryCalls.query(way, SCOPE, FOLDER, Map.of("filter", "values/nope eq '" + SENT + "'")),
                "PREDICATE_UNKNOWN", 422, "filter.values.nope");
            refusedNaming(way, QueryCalls.query(way, SCOPE, FOLDER, Map.of("filter", "values/a eq 1 and values/zz eq '"
                + SENT + "'")), "PREDICATE_UNKNOWN", 422, "filter.values.zz");
            for (String folder : List.of("*", "default")) {
                refusedNaming(way, QueryCalls.query(way, SCOPE, folder, Map.of("filter", "values/a eq 1")),
                    "PREDICATE_UNKNOWN", 422, "filter.values.a");
                refusedNaming(way, QueryCalls.query(way, SCOPE, folder, Map.of("target", "section", "filter",
                    "document/values/a eq 1")), "PREDICATE_UNKNOWN", 422, "filter.document.values.a");
            }
            refusedNaming(way, QueryCalls.query(way, SCOPE, FOLDER, Map.of("target", "section", "filter",
                "document/values/nope eq '" + SENT + "'")), "PREDICATE_UNKNOWN", 422, "filter.document.values.nope");
            refusedNaming(way, QueryCalls.query(way, SCOPE, FOLDER, Map.of("target", "section", "filter",
                "values/nope eq '" + SENT + "'")), "PREDICATE_UNKNOWN", 422, "filter.values.nope");
        }
    }

    @Test
    void a_literal_of_the_wrong_type_of_each_type_is_refused_by_the_parser_naming_the_filter() {
        ready();
        List<String> filters = List.of("values/a eq '" + SENT + "'", "values/flag eq '" + SENT + "'",
            "values/day eq '" + SENT + "'", "values/at eq '" + SENT + "'", "values/clock eq '" + SENT + "'",
            "values/span eq '" + SENT + "'", "values/note eq 98765", "values/level eq 98765", "values/link eq 98765",
            "values/secret eq 98765", "values/labels/any(v: v eq 98765)",
            "values/flag eq '" + SENT + "' and title eq 'x'");
        for (Way way : Way.values()) {
            for (String filter : filters) {
                refusedNaming(way, QueryCalls.query(way, SCOPE, FOLDER, Map.of("filter", filter)),
                    "ARGUMENT_INVALID", 400, "filter");
            }
            refusedNaming(way, QueryCalls.query(way, SCOPE, FOLDER, Map.of("target", "section", "filter",
                "document/values/a eq '" + SENT + "'")), "ARGUMENT_INVALID", 400, "filter");
        }
    }

    @Test
    void an_operator_a_function_or_a_form_the_service_does_not_carry_on_a_value_is_invalid_naming_the_field() {
        ready();
        Map<String, String> cases = new LinkedHashMap<>();
        cases.put("values/level gt '" + SENT + "'", "filter.values.level");
        cases.put("values/flag gt true", "filter.values.flag");
        cases.put("values/flag in (true)", "filter.values.flag");
        cases.put("values/labels/$count gt 1", "filter.values.labels");
        cases.put("values/labels/any()", "filter.values.labels");
        cases.put("values/labels/any(v: v gt '" + SENT + "')", "filter.values.labels");
        cases.put("values/at gt 9999-12-31T23:59:59-01:00", "filter.values.at");
        cases.put("values/at lt 0001-01-01T00:00:00+01:00", "filter.values.at");
        cases.put("contains(values/level, '" + SENT + "')", "filter.values.level");
        Map<String, String> parsed = new LinkedHashMap<>();
        parsed.put("contains(values/a, '" + SENT + "')", "filter");
        parsed.put("values/labels eq '" + SENT + "'", "filter");
        for (Way way : Way.values()) {
            cases.forEach((filter, offender) -> refusedNaming(way, QueryCalls.query(way, SCOPE, FOLDER,
                Map.of("filter", filter)), "ARGUMENT_INVALID", 400, offender));
            parsed.forEach((filter, offender) -> refusedNaming(way, QueryCalls.query(way, SCOPE, FOLDER,
                Map.of("filter", filter)), "ARGUMENT_INVALID", 400, offender));
            refusedNaming(way, QueryCalls.query(way, SCOPE, FOLDER, Map.of("target", "section", "filter",
                "document/values/flag gt true")), "ARGUMENT_INVALID", 400, "filter.document.values.flag");
        }
    }

    @Test
    void a_sort_by_a_value_is_sort_undeclared_naming_the_field_before_the_scope_is_looked_at() {
        ready();
        for (Way way : Way.values()) {
            for (String name : List.of("a", "labels", "never_declared")) {
                refusedNaming(way, QueryCalls.query(way, SCOPE, FOLDER, Map.of("sort", "values/" + name)),
                    "SORT_UNDECLARED", 400, "sort.values." + name);
            }
            refusedNaming(way, QueryCalls.query(way, DatabaseResource.PRIVATE, FOLDER, Map.of("sort", "values/a")),
                "SORT_UNDECLARED", 400, "sort.values.a");
            MoveCalls.Answer upper = QueryCalls.query(way, SCOPE, FOLDER, Map.of("sort", "values/"
                + SENT.toUpperCase()));
            refusedNaming(way, upper, "SORT_UNDECLARED", 400, "sort");
            assertThat(upper.raw()).as(way + ": the name sent is not repeated").doesNotContain(SENT.toUpperCase());
        }
    }

    @Test
    void a_defect_of_the_grammar_after_a_value_is_refused_before_the_scope_and_a_type_after_it() {
        ready();
        for (Way way : Way.values()) {
            for (String scope : List.of(DatabaseResource.PRIVATE, "no-such-scope", SCOPE)) {
                MoveCalls.Answer grammar = QueryCalls.query(way, scope, FOLDER, Map.of("filter",
                    "values/a eq 1 and ("));
                refusedNaming(way, grammar, "ARGUMENT_INVALID", 400, "filter");
                assertThat(grammar.body().getString("message")).as(way + " " + scope + ": the position")
                    .contains("character 20");
            }
            for (String scope : List.of(DatabaseResource.PRIVATE, "no-such-scope")) {
                for (String filter : List.of("values/a eq 1", "values/a eq '" + SENT + "' and title eq 'a'")) {
                    MoveCalls.Answer hidden = QueryCalls.query(way, scope, FOLDER, Map.of("filter", filter));
                    MoveCalls.refused(way == Way.MCP ? Surface.MCP : Surface.REST, hidden, "NOT_FOUND", 404);
                    assertThat(hidden.raw()).as(way + ": " + filter).doesNotContain(SENT);
                }
            }
            refusedNaming(way, QueryCalls.query(way, SCOPE, FOLDER, Map.of("filter", "values/nope eq 1")),
                "PREDICATE_UNKNOWN", 422, "filter.values.nope");
            refusedNaming(way, QueryCalls.query(way, SCOPE, FOLDER, Map.of("filter",
                "values/a eq '" + SENT + "' and title eq 'a'")), "ARGUMENT_INVALID", 400, "filter");
        }
    }

    @Test
    void a_scope_the_caller_does_not_see_answers_not_found_before_any_field_is_resolved() {
        ready();
        for (Way way : Way.values()) {
            for (String scope : List.of(DatabaseResource.PRIVATE, "no-such-scope")) {
                for (String filter : List.of("values/nope eq '" + SENT + "'", "values/a eq '" + SENT + "'",
                    "values/flag gt true")) {
                    MoveCalls.Answer refused = QueryCalls.query(way, scope, FOLDER, Map.of("filter", filter));
                    MoveCalls.refused(way == Way.MCP ? Surface.MCP : Surface.REST, refused, "NOT_FOUND", 404);
                    assertThat(refused.raw()).as(way + ": " + filter).doesNotContain(SENT);
                }
            }
        }
    }

    @Test
    void a_cursor_is_bound_to_the_field_and_the_literal_of_its_filter() {
        ready();
        String cursor = QueryCalls.page(Way.GET, SCOPE, FOLDER, Map.of("filter", "values/a eq 1", "page_size", 1))
            .getString("next_cursor");
        assertThat(cursor).isNotBlank();
        for (Way way : Way.values()) {
            for (String other : List.of("values/b eq 1", "values/a eq 2", "values/a eq 1 and values/b eq 1",
                "title ne 'x'")) {
                refusedNaming(way, QueryCalls.query(way, SCOPE, FOLDER, Map.of("after", cursor, "filter", other)),
                    "CURSOR_FOREIGN", 400, "after");
            }
            refusedNaming(way, QueryCalls.query(way, SCOPE, FOLDER, Map.of("after", cursor)), "CURSOR_FOREIGN",
                400, "after");
            assertThat(QueryCalls.paths(QueryCalls.page(way, SCOPE, FOLDER, Map.of("after", cursor, "filter",
                "values/a eq 1", "page_size", 1)))).as(way + ": the same filter takes the next page")
                .containsExactly("ledger/two");
        }
        String plain = QueryCalls.page(Way.GET, SCOPE, FOLDER, Map.of("filter", "title ne 'x'", "page_size", 1))
            .getString("next_cursor");
        for (Way way : Way.values()) {
            assertThat(QueryCalls.page(way, SCOPE, FOLDER, Map.of("after", plain, "filter", "title ne 'x'",
                "page_size", 1)).getList("objects")).as(way + ": a cursor without a value stays valid").hasSize(1);
        }
    }

    private static void refusedNaming(Way way, MoveCalls.Answer answer, String reason, int status, String offender) {
        MoveCalls.refused(way == Way.MCP ? Surface.MCP : Surface.REST, answer, reason, status);
        assertThat(answer.body().getList("data.offenders")).as(way + ": " + answer.raw()).containsExactly(offender);
        assertThat(answer.raw()).as(way + ": no refusal repeats a value the call sent").doesNotContain(SENT);
    }
}
