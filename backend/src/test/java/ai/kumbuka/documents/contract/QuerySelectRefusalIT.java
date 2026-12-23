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
import ai.kumbuka.documents.contract.QueryCalls.Way;
import ai.kumbuka.documents.domain.PageCursor;
import ai.kumbuka.documents.domain.SortKey;
import ai.kumbuka.documents.platform.CallerPermissions;
import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import io.quarkus.test.security.TestSecurity;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The refusals of {@code select} of query, each raised on this verb (C8.8),
 * against the running service and PostgreSQL under the real roles (C22.3):
 * a text outside the form of {@code select} -- empty, blanks alone, U+0000,
 * over 2000 characters, over 64 names, an empty entry, a path, a nested
 * option, a namespace, {@code *} beside a name, a name outside the grammar
 * -- is {@code ARGUMENT_INVALID} naming {@code select}, before the scope's
 * visibility, on every way in and for both targets, and so is a value that
 * is no text, sent in the body of {@code $query} and on MCP, the two ways
 * that carry one; none of these refusals repeats the value sent. A name in
 * the grammar that is no member of the target is {@code ARGUMENT_INVALID}
 * naming {@code select.<name>} -- the offender names the member path, the
 * message repeats nothing of it --, where the fields of the filter are
 * resolved: after a scope the caller does not see ({@code NOT_FOUND}), an
 * undeclared folder and a foreign cursor. And {@code as_of}, an argument of
 * the enterprise edition, stays one the call does not take, beside
 * {@code select} and {@code expand}, which it takes.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
class QuerySelectRefusalIT {

    private static final String SCOPE = "query-select-refusal";
    private static final String SENT = "sent4c9e";

    @BeforeAll
    static void layDownTheDocuments() {
        String scopeId = DatabaseResource.scope(SCOPE);
        QueryCalls.seeded(scopeId, "default", "refusal", Map.of(), List.of());
        QueryCalls.seededSection(scopeId, "default", "refusal", "part", Map.of(), List.of());
    }

    @Test
    void a_select_outside_its_form_is_invalid_naming_select_before_the_scope_is_looked_at() {
        String names = IntStream.range(0, 65).mapToObj(n -> SENT + n).collect(Collectors.joining(","));
        List<String> texts = List.of("", "   ", "\t", SENT + "\u0000", SENT + ",title".repeat(400), names,
            "title,," + SENT, SENT + ",", "," + SENT, "document/" + SENT, "document($select=" + SENT + ")", "ns.*",
            "ns." + SENT, "*," + SENT, SENT + ",*", "Title" + SENT, "1" + SENT, SENT + "-x",
            SENT + "x".repeat(60), SENT + " title");
        for (Way way : Way.values()) {
            for (String target : new String[] {"document", "section"}) {
                for (String text : texts) {
                    refusedNaming(way, select(way, SCOPE, "default", target, text), "ARGUMENT_INVALID", 400, "select");
                }
                refusedNaming(way, select(way, "no-" + SENT, "default", target, "document/" + SENT),
                    "ARGUMENT_INVALID", 400, "select");
            }
        }
        for (Object value : new Object[] {1, true, List.of("title"), Map.of("title", SENT)}) {
            for (Way way : new Way[] {Way.BODY, Way.MCP}) {
                Map<String, Object> arguments = new LinkedHashMap<>();
                arguments.put("select", value);
                refusedNaming(way, QueryCalls.query(way, SCOPE, "default", arguments), "ARGUMENT_INVALID", 400,
                    "select");
            }
        }
    }

    @Test
    void a_name_that_is_no_member_of_the_target_is_invalid_naming_it_under_select() {
        for (Way way : Way.values()) {
            for (String name : new String[] {"body", "derived", "foo", "tokens_estimated", "document"}) {
                refusedNaming(way, select(way, SCOPE, "default", "document", "title," + name), "ARGUMENT_INVALID",
                    400, "select." + name);
            }
            for (String name : new String[] {"body", "derived", "foo", "totals", "purpose"}) {
                refusedNaming(way, select(way, SCOPE, "*", "section", name + ",title"), "ARGUMENT_INVALID", 400,
                    "select." + name);
            }
            for (String target : new String[] {"document", "section"}) {
                MoveCalls.Answer unknown = select(way, SCOPE, "default", target, "title," + SENT);
                MoveCalls.refused(surface(way), unknown, "ARGUMENT_INVALID", 400);
                assertThat(unknown.body().getList("data.offenders")).as(way + ": " + unknown.raw())
                    .containsExactly("select." + SENT);
                assertThat(unknown.body().getString("message")).as(way + ": the message repeats nothing of the "
                    + "name sent").isNotBlank().doesNotContain(SENT);
            }
        }
    }

    @Test
    void a_scope_the_caller_does_not_see_an_undeclared_folder_and_a_foreign_cursor_answer_before_an_unknown_name() {
        String foreign = new PageCursor(UUID.fromString(DatabaseResource.TENANT), SCOPE + "-other", "default",
            "document", SortKey.SLUG, false, PageCursor.UNFILTERED, Instant.parse("2026-12-14T06:00:00Z"), "default",
            "refusal").write();
        for (Way way : Way.values()) {
            for (String target : new String[] {"document", "section"}) {
                MoveCalls.refused(surface(way), select(way, "no-such-scope", "default", target, "body"), "NOT_FOUND",
                    404);
                MoveCalls.refused(surface(way), select(way, DatabaseResource.PRIVATE, "default", target, "body"),
                    "NOT_FOUND", 404);
                MoveCalls.refused(surface(way), select(way, SCOPE, "undeclared", target, "body"),
                    "SELECTOR_UNDECLARED", 422);
            }
            Map<String, Object> arguments = new LinkedHashMap<>();
            arguments.put("select", "body");
            arguments.put("after", foreign);
            refusedNaming(way, QueryCalls.query(way, SCOPE, "default", arguments), "CURSOR_FOREIGN", 400, "after");
        }
    }

    @Test
    void as_of_stays_an_argument_query_does_not_take() {
        for (Way way : Way.values()) {
            Map<String, Object> arguments = new LinkedHashMap<>();
            arguments.put("select", "title");
            arguments.put("as_of", "2026-12-01T00:00:00Z");
            MoveCalls.Answer refused = QueryCalls.query(way, SCOPE, "default", arguments);
            MoveCalls.refused(surface(way), refused, "ARGUMENT_UNKNOWN", 400);
            assertThat(refused.body().getList("data.accepts")).as(way + ": select and expand are taken, as_of is not")
                .contains("select", "expand").doesNotContain("as_of");
        }
    }

    /** A query of {@code target} in {@code folder} of {@code scope} with {@code select} on {@code way}. */
    private static MoveCalls.Answer select(Way way, String scope, String folder, String target, String select) {
        Map<String, Object> arguments = new LinkedHashMap<>();
        arguments.put("target", target);
        arguments.put("select", select);
        return QueryCalls.query(way, scope, folder, arguments);
    }

    private static OutlineCalls.Surface surface(Way way) {
        return way == Way.MCP ? OutlineCalls.Surface.MCP : OutlineCalls.Surface.REST;
    }

    private static void refusedNaming(Way way, MoveCalls.Answer answer, String reason, int status, String offender) {
        MoveCalls.refused(surface(way), answer, reason, status);
        assertThat(answer.body().getList("data.offenders")).as(way + ": " + answer.raw()).containsExactly(offender);
        assertThat(answer.body().getString("data.attempted")).as(answer.raw())
            .isEqualTo(way == Way.MCP ? "documents_query" : "query");
        assertThat(answer.raw()).as(way + ": no refusal repeats a value the call sent").doesNotContain(SENT);
    }
}
