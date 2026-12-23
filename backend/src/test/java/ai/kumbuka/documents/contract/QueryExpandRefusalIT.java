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
 * The refusals of {@code expand} of query, each raised on this verb (C8.8),
 * against the running service and PostgreSQL under the real roles (C22.3): a
 * text outside the form of {@code expand} -- empty, blanks alone, U+0000,
 * over 2000 characters, an empty entry, {@code *}, a path, a namespace, a
 * relation twice, an empty, another or a repeated option, {@code levels} 0,
 * 5, {@code max}, {@code +2} or {@code 02}, a selection of a relation outside
 * the form of {@code select} (empty, blanks, a comma at either end, {@code *}
 * beside a name, a path, a namespace, a bracket, 65 names), {@code $select},
 * {@code SELECT}, {@code $filter}, {@code FILTER}, an open bracket, a bracket
 * closed twice, text after the bracket, a name outside the grammar, over 64
 * entries -- is {@code ARGUMENT_INVALID} naming
 * {@code expand}, before the scope's visibility, on every way in and for both
 * targets, and so is a value that is no text, sent in the body of
 * {@code $query} and on MCP, the two ways that carry one; none of these
 * refusals repeats the value sent. A name in the grammar that is no relation
 * is {@code ARGUMENT_INVALID} naming {@code expand.<name>}, every such name in
 * the order sent, the message repeating none of them, where the names of
 * {@code select} are resolved and after them: after a scope the caller does
 * not see ({@code NOT_FOUND}), an undeclared folder, a foreign cursor and an
 * unknown name of {@code select}. A name of the selection of a relation that
 * is a member of neither a document nor a section is {@code ARGUMENT_INVALID}
 * naming {@code expand.<relation>.select.<name>}, in the same refusal as an
 * unknown relation and in the order of the entries and names sent, at the same
 * place of the order of the checks.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
class QueryExpandRefusalIT {

    private static final String SCOPE = "query-expand-refusal";
    private static final String SENT = "sent7d1a";

    @BeforeAll
    static void layDownTheDocuments() {
        String scopeId = DatabaseResource.scope(SCOPE);
        QueryCalls.seeded(scopeId, "default", "refusal", Map.of(), List.of());
        QueryCalls.seededSection(scopeId, "default", "refusal", "part", Map.of(), List.of());
    }

    @Test
    void an_expand_outside_its_form_is_invalid_naming_expand_before_the_scope_is_looked_at() {
        String entries = IntStream.range(0, 65).mapToObj(n -> SENT + n).collect(Collectors.joining(","));
        List<String> texts = List.of("", "   ", "\t", SENT + "\u0000", SENT + " ".repeat(2000), SENT + ",," + SENT,
            SENT + ",", "," + SENT, "*", "outgoing/" + SENT, "ns." + SENT, "outgoing,outgoing",
            "outgoing(levels=1),outgoing", SENT + "()", "outgoing()", "outgoing($select=" + SENT + ")",
            "outgoing($filter=" + SENT + ")", "outgoing($levels=2)", "outgoing(levels=2;levels=3)",
            "outgoing(levels=0)", "outgoing(levels=5)", "outgoing(levels=max)", "outgoing(levels=+2)",
            "outgoing(levels=02)", "outgoing(levels=2", "outgoing(", "Outgoing" + SENT, "1" + SENT, SENT + "-x",
            SENT + "x".repeat(60), SENT + " outgoing", entries, "outgoing(select=)", "outgoing(select= )",
            "outgoing(select=" + SENT + ",)", "outgoing(select=," + SENT + ")", "outgoing(select=*," + SENT + ")",
            "outgoing(select=a/" + SENT + ")", "outgoing(select=ns." + SENT + ")", "outgoing(select=" + SENT + "(x))",
            "outgoing(select=title;select=" + SENT + ")", "outgoing(levels=2;levels=3)", "outgoing(levels=2;)",
            "outgoing(;levels=2)", "outgoing(SELECT=" + SENT + ")", "outgoing(select=" + SENT,
            "outgoing(select=" + SENT + "))", "outgoing(select=" + SENT + ")x",
            "outgoing(select=" + IntStream.range(0, 65).mapToObj(n -> SENT + n).collect(Collectors.joining(","))
                + ")", "outgoing(FILTER=title eq '" + SENT + "')", "outgoing(orderby=" + SENT + ")");
        for (Way way : Way.values()) {
            for (String target : new String[] {"document", "section"}) {
                for (String text : texts) {
                    refusedNaming(way, expand(way, SCOPE, "default", target, text), "ARGUMENT_INVALID", 400,
                        "expand");
                }
                refusedNaming(way, expand(way, "no-" + SENT, "default", target, "outgoing/" + SENT),
                    "ARGUMENT_INVALID", 400, "expand");
            }
        }
        for (Object value : new Object[] {1, true, List.of("outgoing"), Map.of("outgoing", SENT)}) {
            for (Way way : new Way[] {Way.BODY, Way.MCP}) {
                Map<String, Object> arguments = new LinkedHashMap<>();
                arguments.put("expand", value);
                refusedNaming(way, QueryCalls.query(way, SCOPE, "default", arguments), "ARGUMENT_INVALID", 400,
                    "expand");
            }
        }
    }

    @Test
    void a_name_that_is_no_relation_is_invalid_naming_it_under_expand_every_one_in_the_order_sent() {
        for (Way way : Way.values()) {
            for (String target : new String[] {"document", "section"}) {
                for (String name : new String[] {"document", "tags", "foo", "refs", "outgoing_"}) {
                    refusedNaming(way, expand(way, SCOPE, "default", target, "outgoing," + name), "ARGUMENT_INVALID",
                        400, "expand." + name);
                }
                MoveCalls.Answer unknown = expand(way, SCOPE, "*", target, SENT + "(levels=1),incoming,tags");
                MoveCalls.refused(surface(way), unknown, "ARGUMENT_INVALID", 400);
                assertThat(unknown.body().getList("data.offenders")).as(way + ": " + unknown.raw())
                    .containsExactly("expand." + SENT, "expand.tags");
                assertThat(unknown.body().getString("message")).as(way + ": the message repeats nothing of the "
                    + "names sent").isNotBlank().doesNotContain(SENT);
            }
        }
    }

    @Test
    void an_invisible_scope_an_undeclared_folder_a_foreign_cursor_and_select_answer_before_an_unknown_relation() {
        String foreign = new PageCursor(UUID.fromString(DatabaseResource.TENANT), SCOPE + "-other", "default",
            "document", SortKey.SLUG, false, PageCursor.UNFILTERED, Instant.parse("2026-12-14T06:00:00Z"), "default",
            "refusal").write();
        for (Way way : Way.values()) {
            for (String target : new String[] {"document", "section"}) {
                MoveCalls.refused(surface(way), expand(way, "no-such-scope", "default", target,
                    "document"), "NOT_FOUND", 404);
                MoveCalls.refused(surface(way), expand(way, DatabaseResource.PRIVATE, "default", target,
                    "document"), "NOT_FOUND", 404);
                MoveCalls.refused(surface(way), expand(way, SCOPE, "undeclared", target, "document"),
                    "SELECTOR_UNDECLARED", 422);
                Map<String, Object> both = new LinkedHashMap<>();
                both.put("target", target);
                both.put("select", "title," + SENT);
                both.put("expand", "document");
                MoveCalls.Answer select = QueryCalls.query(way, SCOPE, "default", both);
                MoveCalls.refused(surface(way), select, "ARGUMENT_INVALID", 400);
                assertThat(select.body().getList("data.offenders")).as(way + ": the names of select first: "
                    + select.raw()).containsExactly("select." + SENT);
            }
            Map<String, Object> arguments = new LinkedHashMap<>();
            arguments.put("expand", "document");
            arguments.put("after", foreign);
            refusedNaming(way, QueryCalls.query(way, SCOPE, "default", arguments), "CURSOR_FOREIGN", 400, "after");
        }
    }

    @Test
    void a_name_of_the_selection_of_a_relation_that_is_no_member_of_either_kind_is_invalid_naming_its_path() {
        for (Way way : Way.values()) {
            for (String target : new String[] {"document", "section"}) {
                for (String name : new String[] {SENT, "body", "address", "fields", "derived"}) {
                    MoveCalls.Answer unknown = expand(way, SCOPE, "default", target, "outgoing(select=title," + name
                        + ")");
                    MoveCalls.refused(surface(way), unknown, "ARGUMENT_INVALID", 400);
                    assertThat(unknown.body().getList("data.offenders")).as(way + ": " + unknown.raw())
                        .containsExactly("expand.outgoing.select." + name);
                    assertThat(unknown.body().getString("data.attempted")).as(unknown.raw())
                        .isEqualTo(way == Way.MCP ? "documents_query" : "query");
                    assertThat(unknown.body().getString("message")).as(way + ": the message repeats nothing of the "
                        + "marker sent, which no fixed text holds").isNotBlank().doesNotContain(SENT);
                }
                MoveCalls.Answer both = expand(way, SCOPE, "*", target, "incoming(levels=1;select=" + SENT
                    + "a,purpose," + SENT + "b)," + SENT + "(select=" + SENT + "c),outgoing(select=slug," + SENT
                    + "d)");
                MoveCalls.refused(surface(way), both, "ARGUMENT_INVALID", 400);
                assertThat(both.body().getList("data.offenders")).as(way + ": every defect in the order of the "
                    + "entries and of the names sent, the selection of a name that is no relation not looked at: "
                    + both.raw()).containsExactly("expand.incoming.select." + SENT + "a", "expand.incoming.select."
                    + SENT + "b", "expand." + SENT, "expand.outgoing.select." + SENT + "d");
                assertThat(both.body().getString("message")).isNotBlank().doesNotContain(SENT);
            }
        }
    }

    @Test
    void an_invisible_scope_an_undeclared_folder_a_foreign_cursor_and_select_answer_before_a_name_of_a_selection() {
        String foreign = new PageCursor(UUID.fromString(DatabaseResource.TENANT), SCOPE + "-other", "default",
            "document", SortKey.SLUG, false, PageCursor.UNFILTERED, Instant.parse("2026-12-14T06:00:00Z"), "default",
            "refusal").write();
        for (Way way : Way.values()) {
            Map<String, Object> cursor = new LinkedHashMap<>();
            cursor.put("expand", "outgoing(select=" + SENT + ")");
            cursor.put("after", foreign);
            refusedNaming(way, QueryCalls.query(way, SCOPE, "default", cursor), "CURSOR_FOREIGN", 400, "after");
            for (String target : new String[] {"document", "section"}) {
                MoveCalls.refused(surface(way), expand(way, "no-such-scope", "default", target,
                    "outgoing(select=" + SENT + ")"), "NOT_FOUND", 404);
                MoveCalls.refused(surface(way), expand(way, DatabaseResource.PRIVATE, "default", target,
                    "outgoing(select=" + SENT + ")"), "NOT_FOUND", 404);
                MoveCalls.refused(surface(way), expand(way, SCOPE, "undeclared", target,
                    "outgoing(select=" + SENT + ")"), "SELECTOR_UNDECLARED", 422);
                Map<String, Object> both = new LinkedHashMap<>();
                both.put("target", target);
                both.put("select", "title," + SENT);
                both.put("expand", "outgoing(select=" + SENT + "x)," + SENT + "y");
                MoveCalls.Answer select = QueryCalls.query(way, SCOPE, "default", both);
                MoveCalls.refused(surface(way), select, "ARGUMENT_INVALID", 400);
                assertThat(select.body().getList("data.offenders")).as(way + ": the names of select first: "
                    + select.raw()).containsExactly("select." + SENT);
            }
        }
    }

    /** A query of {@code target} in {@code folder} of {@code scope} with {@code expand} on {@code way}. */
    private static MoveCalls.Answer expand(Way way, String scope, String folder, String target, String expand) {
        Map<String, Object> arguments = new LinkedHashMap<>();
        arguments.put("target", target);
        arguments.put("expand", expand);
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
