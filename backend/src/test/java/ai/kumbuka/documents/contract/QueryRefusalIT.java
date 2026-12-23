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
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The refusals of the filter, of {@code count}, of the cursor of a filtered
 * query and of {@code POST .../$query}, each raised on this verb (C8.8),
 * against the running service and PostgreSQL under the real roles (C22.3):
 * the code, the status and the offenders as the order of the step names
 * them, on every way in, and no refusal repeating a value the call sent. A
 * scope the caller does not see, or that does not exist, answers
 * {@code NOT_FOUND} before a field is resolved (C1.3).
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
class QueryRefusalIT {

    private static final String SCOPE = "query-refusal";
    private static final String SENT = "sent4e9c";

    @BeforeAll
    static void layDownTheDocuments() {
        String scopeId = DatabaseResource.scope(SCOPE);
        for (int i = 0; i < 3; i++) {
            QueryCalls.seeded(scopeId, "default", "refusal-" + i, Map.of(), List.of("refusal:tag"));
        }
    }

    @Test
    void a_filter_the_parser_does_not_take_is_invalid_and_its_message_names_the_character_it_stopped_at() {
        for (Way way : Way.values()) {
            MoveCalls.Answer refused = QueryCalls.query(way, SCOPE, "default", Map.of("filter",
                "slug eq '" + SENT + "';drop"));
            refusedNaming(way, refused, "ARGUMENT_INVALID", 400, "filter");
            assertThat(refused.body().getString("message")).as(way.toString()).contains("character 19");
            refusedNaming(way, QueryCalls.query(way, SCOPE, "default", Map.of("filter",
                "slug eq '" + SENT + "' and (")), "ARGUMENT_INVALID", 400, "filter");
            MoveCalls.Answer json = QueryCalls.query(way, SCOPE, "default", Map.of("filter",
                "title eq [\"" + SENT + "\"]"));
            refusedNaming(way, json, "ARGUMENT_INVALID", 400, "filter");
            assertThat(json.body().getString("message")).as(way + ": a JSON literal is never read")
                .contains("character 10");
        }
    }

    @Test
    void a_filter_over_a_bound_is_invalid() {
        String comparisons = String.join(" and ", Collections.nCopies(33, "slug ne '" + SENT + "'"));
        String nesting = "not (".repeat(9) + "slug eq '" + SENT + "'" + ")".repeat(9);
        String list = "slug in (" + String.join(",", Collections.nCopies(51, "'" + SENT + "'")) + ")";
        String length = "slug eq '" + SENT + "x".repeat(2000) + "'";
        String brackets = "(".repeat(900) + "slug eq '" + SENT + "'" + ")".repeat(900);
        String chain = "'" + SENT + "'" + " in 1".repeat(300);
        for (Way way : Way.values()) {
            for (String filter : new String[] {comparisons, nesting, list, length, brackets, chain}) {
                refusedNaming(way, QueryCalls.query(way, SCOPE, "default", Map.of("filter", filter)),
                    "ARGUMENT_INVALID", 400, "filter");
            }
        }
        refusedNaming(Way.GET, QueryCalls.query(Way.GET, "no-such-scope", "default", Map.of("filter", brackets)),
            "ARGUMENT_INVALID", 400, "filter");
        refusedNaming(Way.GET, QueryCalls.query(Way.GET, "no-such-scope", "default", Map.of("filter", chain)),
            "ARGUMENT_INVALID", 400, "filter");
    }

    @Test
    void a_filter_the_parser_throws_on_or_an_in_without_a_list_is_invalid_and_no_unexpected_failure() {
        Map<String, String> cases = Map.of(
            "null in ('" + SENT + "')", "filter",
            "title in '" + SENT + "'", "filter.title",
            "(1 in (1)) eq true", "filter");
        for (Way way : Way.values()) {
            cases.forEach((filter, offender) -> refusedNaming(way, QueryCalls.query(way, SCOPE, "default",
                Map.of("filter", filter)), "ARGUMENT_INVALID", 400, offender));
        }
        refusedNaming(Way.GET, QueryCalls.query(Way.GET, "no-such-scope", "default", Map.of("filter",
            "null in ('" + SENT + "')")), "ARGUMENT_INVALID", 400, "filter");
    }

    @Test
    void a_field_the_model_does_not_know_is_predicate_unknown_naming_it() {
        for (Way way : Way.values()) {
            for (String field : new String[] {"creator", "contributor", "body", "ordinal", "availability"}) {
                refusedNaming(way, QueryCalls.query(way, SCOPE, "default", Map.of("filter",
                    field + " eq '" + SENT + "'")), "PREDICATE_UNKNOWN", 422, "filter." + field);
            }
            refusedNaming(way, QueryCalls.query(way, SCOPE, "*", Map.of("filter",
                "slug eq '" + SENT + "' or creator eq '" + SENT + "'")), "PREDICATE_UNKNOWN", 422, "filter.creator");
        }
    }

    @Test
    void an_operator_a_function_or_a_literal_the_service_does_not_carry_is_invalid_naming_the_field() {
        Map<String, String> cases = Map.of(
            "tolower(title) eq '" + SENT + "'", "filter.title",
            "year(created_at) eq 2026", "filter.created_at",
            "version add 1 eq 2", "filter.version",
            "version eq 1.5", "filter.version",
            "title eq null", "filter.title",
            "tags/any(t: contains(t, '" + SENT + "'))", "filter.tags",
            "tags/any()", "filter.tags",
            "title eq 5", "filter",
            "created_at gt '" + SENT + "'", "filter");
        for (Way way : Way.values()) {
            cases.forEach((filter, offender) -> refusedNaming(way, QueryCalls.query(way, SCOPE, "default",
                Map.of("filter", filter)), "ARGUMENT_INVALID", 400, offender));
        }
    }

    @Test
    void a_count_over_a_filter_that_touches_who_trashed_is_invalid_in_any_branch() {
        for (Way way : Way.values()) {
            for (String filter : new String[] {"trashed_by eq '" + SENT + "'",
                "slug eq '" + SENT + "' or trashed_by eq '" + SENT + "'", "not (trashed_by ne '" + SENT + "')",
                "existence eq 'trashed' and trashed_by ne null"}) {
                refusedNaming(way, QueryCalls.query(way, SCOPE, "*", Map.of("filter", filter, "count", true)),
                    "ARGUMENT_INVALID", 400, "count");
                QueryCalls.page(way, SCOPE, "*", Map.of("filter", filter));
                QueryCalls.page(way, SCOPE, "*", Map.of("filter", filter, "count", false));
            }
            refusedNaming(way, QueryCalls.query(way, SCOPE, "default", Map.of("count", SENT)), "ARGUMENT_INVALID",
                400, "count");
        }
    }

    @Test
    void a_cursor_of_another_filter_folder_or_star_is_foreign() {
        Map<String, Object> filtered = Map.of("filter", "tags/any(t: t eq 'refusal:tag')", "page_size", 1);
        String cursor = QueryCalls.page(Way.GET, SCOPE, "default", filtered).getString("next_cursor");
        assertThat(cursor).isNotBlank();
        for (Way way : Way.values()) {
            refusedNaming(way, QueryCalls.query(way, SCOPE, "default", Map.of("after", cursor, "filter",
                "tags/any(t: t eq 'other:tag')")), "CURSOR_FOREIGN", 400, "after");
            refusedNaming(way, QueryCalls.query(way, SCOPE, "default", Map.of("after", cursor)), "CURSOR_FOREIGN",
                400, "after");
            refusedNaming(way, QueryCalls.query(way, SCOPE, "*", Map.of("after", cursor, "filter",
                "tags/any(t: t eq 'refusal:tag')")), "CURSOR_FOREIGN", 400, "after");
            assertThat(QueryCalls.page(way, SCOPE, "default", Map.of("after", cursor, "filter",
                "tags/any(t:t eq 'refusal:tag')")).getList("objects")).as(way + ": the same filter, other blanks")
                .isNotEmpty();
            assertThat(QueryCalls.page(way, SCOPE, "default", Map.of("after", cursor, "filter",
                "tags/any(t: t eq 'refusal:tag')", "count", true)).getLong("count")).as(way + ": count is no binding")
                .isEqualTo(3L);
        }
        String every = QueryCalls.page(Way.GET, SCOPE, "*", Map.of("page_size", 1)).getString("next_cursor");
        refusedNaming(Way.GET, QueryCalls.query(Way.GET, SCOPE, "default", Map.of("after", every)),
            "CURSOR_FOREIGN", 400, "after");
    }

    @Test
    void a_scope_the_caller_does_not_see_answers_not_found_before_a_field_is_resolved() {
        for (Way way : Way.values()) {
            for (String scope : new String[] {DatabaseResource.PRIVATE, "no-such-scope"}) {
                MoveCalls.Answer refused = QueryCalls.query(way, scope, "*", Map.of("filter",
                    "creator eq '" + SENT + "'", "count", true));
                MoveCalls.refused(way == Way.MCP ? OutlineCalls.Surface.MCP : OutlineCalls.Surface.REST, refused,
                    "NOT_FOUND", 404);
                MoveCalls.Answer counted = QueryCalls.query(way, scope, "default", Map.of("filter",
                    "trashed_by eq '" + SENT + "'", "count", true));
                MoveCalls.refused(way == Way.MCP ? OutlineCalls.Surface.MCP : OutlineCalls.Surface.REST, counted,
                    "NOT_FOUND", 404);
            }
        }
    }

    @Test
    void the_query_in_the_body_closes_its_members_its_query_and_its_body() {
        String path = "/api/" + SCOPE + "/default/$query";
        Response unknown = SectionCalls.json().body("{\"target\":\"document\",\"" + SENT + "\":1}").post(path);
        refusedOnRest(unknown, "ARGUMENT_UNKNOWN", 400);
        assertThat(unknown.jsonPath().getList("data.accepts")).contains("filter", "count");
        Response beside = SectionCalls.json().queryParam("filter", "slug eq '" + SENT + "'")
            .body("{\"target\":\"document\"}").post(path);
        refusedOnRest(beside, "ARGUMENT_UNKNOWN", 400);
        Response besideOwn = SectionCalls.json().queryParam("target", "document").body("{\"target\":\"document\"}")
            .post(path);
        refusedOnRest(besideOwn, "ARGUMENT_UNKNOWN", 400);
        for (String body : new String[] {"", "{}"}) {
            Response empty = SectionCalls.json().body(body).post(path);
            refusedOnRest(empty, "ARGUMENT_MISSING", 400);
            assertThat(empty.jsonPath().getList("data.offenders")).containsExactly("target");
        }
        Response nested = SectionCalls.json().body("{\"target\":\"document\",\"filter\":{\"" + SENT + "\":1}}")
            .post(path);
        refusedOnRest(nested, "ARGUMENT_INVALID", 400);
        assertThat(nested.jsonPath().getList("data.offenders")).containsExactly("filter");
        refusedOnRest(SectionCalls.json().body("[\"" + SENT + "\"]").post(path), "PAYLOAD_MALFORMED", 400);
        Response read = given().get(path);
        refusedOnRest(read, "VERB_NOT_CARRIED", 405);
        assertThat(read.header("Allow")).isEqualTo("POST");
        assertThat(read.jsonPath().getList("data.accepts")).containsExactly("query");
        Response answered = SectionCalls.json().body("{\"target\":\"document\",\"page_size\":2,\"count\":true,"
            + "\"filter\":\"tags/any(t: t eq 'refusal:tag')\"}").post(path);
        assertThat(answered.statusCode()).as(answered.asString()).isEqualTo(200);
        assertThat(answered.jsonPath().getLong("count")).isEqualTo(3L);
        assertThat(answered.jsonPath().getList("objects")).hasSize(2);
    }

    @Test
    void every_code_the_declaration_names_for_query_is_raised_on_it_and_none_beyond() {
        Set<String> raised = new LinkedHashSet<>();
        String foreign = new PageCursor(UUID.fromString(DatabaseResource.TENANT), SENT, "default", "document",
            SortKey.SLUG, false, PageCursor.UNFILTERED, Instant.parse("2026-12-14T06:00:00Z"), "default", SENT).write();
        for (Way way : Way.values()) {
            raise(raised, way, call(way, SCOPE, "default", Map.of("target", "document", SENT, 1)),
                "ARGUMENT_UNKNOWN", 400);
            raise(raised, way, call(way, SCOPE, "default", Map.of("filter", "slug eq '" + SENT + "'")),
                "ARGUMENT_MISSING", 400);
            raise(raised, way, call(way, SCOPE, "default", Map.of("target", "document", "filter",
                "slug eq '" + SENT + "' and (")), "ARGUMENT_INVALID", 400);
            raise(raised, way, call(way, "Query-" + SENT, "default", Map.of("target", "document")),
                "ADDRESS_MALFORMED", 400);
            raise(raised, way, call(way, SCOPE, "Folder-" + SENT, Map.of("target", "document")),
                "ADDRESS_MALFORMED", 400);
            raise(raised, way, call(way, "no-" + SENT, "default", Map.of("target", "document")), "NOT_FOUND", 404);
            raise(raised, way, call(way, SCOPE, "x" + SENT, Map.of("target", "document")), "SELECTOR_UNDECLARED",
                422);
            raise(raised, way, call(way, SCOPE, "*", Map.of("target", "document", "filter",
                "creator eq '" + SENT + "'")), "PREDICATE_UNKNOWN", 422);
            raise(raised, way, call(way, SCOPE, "default", Map.of("target", "document", "page_size", SENT)),
                "PAGE_SIZE_REJECTED", 400);
            raise(raised, way, call(way, SCOPE, "default", Map.of("target", "document", "after", foreign)),
                "CURSOR_FOREIGN", 400);
            raise(raised, way, call(way, SCOPE, "default", Map.of("target", "document", "after", SENT)),
                "CURSOR_MALFORMED", 400);
            raise(raised, way, call(way, SCOPE, "default", Map.of("target", "document", "sort", SENT)),
                "SORT_UNDECLARED", 400);
        }
        DatabaseResource.execute("REVOKE SELECT ON documents.document FROM " + DatabaseResource.RUNTIME);
        try {
            for (Way way : Way.values()) {
                raise(raised, way, call(way, SCOPE, "default", Map.of("target", "document", "filter",
                    "slug ne '" + SENT + "'")), "UNEXPECTED_FAILURE", 500);
            }
        } finally {
            DatabaseResource.execute("GRANT SELECT ON documents.document TO " + DatabaseResource.RUNTIME);
        }
        assertThat(QueryCalls.page(Way.GET, SCOPE, "default", Map.of()).getList("objects"))
            .as("the grant back, the query answers").isNotEmpty();

        List<String> declared = given().get("/api/declaration").jsonPath()
            .getList("calls.find { it.rest_name == 'query' }.refusals");
        assertThat(new ArrayList<>(raised)).as("every code declared for query, and none beyond")
            .containsExactlyInAnyOrderElementsOf(declared);
    }

    @Test
    void a_text_the_database_cannot_hold_is_refused_and_is_no_unexpected_failure() {
        String nul = SENT + "\u0000";
        List<String> forms = List.of("slug eq '" + nul + "'", "contains(title,'" + nul + "')",
            "title in ('a','" + nul + "')", "tags/any(t: t eq '" + nul + "')");
        for (Way way : Way.values()) {
            for (String target : new String[] {"document", "section"}) {
                List<String> filters = new ArrayList<>(forms);
                if (target.equals("section")) {
                    filters.add("document/slug eq '" + nul + "'");
                }
                for (String filter : filters) {
                    MoveCalls.Answer answer = call(way, SCOPE, "default", Map.of("target", target, "filter", filter));
                    assertThat(answer.status()).as(way + " " + target + ": no failure of the service")
                        .isLessThan(500);
                    refusedNaming(way, answer, "ARGUMENT_INVALID", 400, "filter");
                }
            }
        }
        UUID tenant = UUID.fromString(DatabaseResource.TENANT);
        Instant far = Instant.parse("+294277-01-01T00:00:00Z");
        Instant laid = Instant.parse("2026-12-14T06:00:00Z");
        Map<String, Map<String, Object>> cursors = new LinkedHashMap<>();
        cursors.put("d2, U+0000", Map.of("target", "document", "after", new PageCursor(tenant, SCOPE, "default",
            "document", SortKey.SLUG, false, PageCursor.UNFILTERED, laid, "default", nul).write()));
        cursors.put("d2, year 294277", Map.of("target", "document", "sort", "created_at", "after", new PageCursor(
            tenant, SCOPE, "default", "document", SortKey.CREATED_AT, false, PageCursor.UNFILTERED, far, "default",
            SENT).write()));
        cursors.put("d3, U+0000", Map.of("target", "section", "after", new PageCursor(tenant, SCOPE, "default",
            "section", SortKey.SLUG, false, PageCursor.UNFILTERED, laid, "default", "refusal-0", nul).write()));
        cursors.put("d3, year 294277", Map.of("target", "section", "sort", "created_at", "after", new PageCursor(
            tenant, SCOPE, "default", "section", SortKey.CREATED_AT, false, PageCursor.UNFILTERED, far, "default",
            "refusal-0", SENT).write()));
        for (Way way : Way.values()) {
            cursors.forEach((name, arguments) -> {
                MoveCalls.Answer answer = call(way, SCOPE, "default", arguments);
                assertThat(answer.status()).as(way + " " + name + ": no failure of the service").isLessThan(500);
                refusedNaming(way, answer, "CURSOR_MALFORMED", 400, "after");
            });
        }
    }

    @Test
    void a_time_before_the_range_of_the_service_is_refused_and_is_no_unexpected_failure() {
        String before = "-9999-01-01T00:00:00Z";
        Map<String, String> filters = new LinkedHashMap<>();
        filters.put("created_at gt " + before, "filter.created_at");
        filters.put("updated_at in (2026-12-14T06:00:00Z, " + before + ")", "filter.updated_at");
        UUID tenant = UUID.fromString(DatabaseResource.TENANT);
        Instant early = Instant.parse(before);
        Map<String, Map<String, Object>> cursors = new LinkedHashMap<>();
        cursors.put("d2", Map.of("target", "document", "sort", "created_at", "after", new PageCursor(tenant, SCOPE,
            "default", "document", SortKey.CREATED_AT, false, PageCursor.UNFILTERED, early, "default", SENT).write()));
        cursors.put("d3", Map.of("target", "section", "sort", "created_at", "after", new PageCursor(tenant, SCOPE,
            "default", "section", SortKey.CREATED_AT, false, PageCursor.UNFILTERED, early, "default", "refusal-0",
            SENT).write()));
        for (Way way : Way.values()) {
            for (String target : new String[] {"document", "section"}) {
                Map<String, String> asked = new LinkedHashMap<>(filters);
                if (target.equals("section")) {
                    asked.put("document/created_at lt " + before, "filter.document.created_at");
                }
                asked.forEach((filter, offender) -> {
                    MoveCalls.Answer answer = call(way, SCOPE, "default", Map.of("target", target, "filter", filter));
                    assertThat(answer.status()).as(way + " " + target + " " + filter + ": no failure of the service")
                        .isLessThan(500);
                    refusedNaming(way, answer, "ARGUMENT_INVALID", 400, offender);
                    assertThat(answer.raw()).as(way + ": the time sent is not repeated").doesNotContain("-9999-01-01");
                });
            }
            cursors.forEach((name, arguments) -> {
                MoveCalls.Answer answer = call(way, SCOPE, "default", arguments);
                assertThat(answer.status()).as(way + " " + name + ": no failure of the service").isLessThan(500);
                refusedNaming(way, answer, "CURSOR_MALFORMED", 400, "after");
            });
        }
    }

    /** A query on {@code way} with exactly {@code arguments}, the target among them where the test sends it. */
    private static MoveCalls.Answer call(Way way, String scope, String folder, Map<String, Object> arguments) {
        return switch (way) {
            case GET -> {
                RequestSpecification call = given().redirects().follow(false);
                arguments.forEach(call::queryParam);
                yield MoveCalls.rest(call.get("/api/" + scope + "/" + folder));
            }
            case BODY -> MoveCalls.rest(SectionCalls.json().redirects().follow(false)
                .body(SectionCalls.text(arguments)).post("/api/" + scope + "/" + folder + "/$query"));
            case MCP -> {
                Map<String, Object> tool = new LinkedHashMap<>();
                tool.put("scope", scope);
                tool.put("folder", folder);
                tool.putAll(arguments);
                yield MoveCalls.mcp("documents_query", tool);
            }
        };
    }

    /** That {@code answer} is the refusal {@code reason} of query, repeating no value sent; records the code. */
    private static void raise(Set<String> raised, Way way, MoveCalls.Answer answer, String reason, int status) {
        MoveCalls.refused(way == Way.MCP ? OutlineCalls.Surface.MCP : OutlineCalls.Surface.REST, answer, reason,
            status);
        assertThat(answer.raw()).as(way + " " + reason + ": no refusal repeats a value the call sent")
            .doesNotContain(SENT);
        if (!reason.equals("NOT_FOUND")) {
            assertThat(answer.body().getString("data.attempted")).as(answer.raw())
                .isEqualTo(way == Way.MCP ? "documents_query" : "query");
        }
        raised.add(reason);
    }

    private static void refusedNaming(Way way, MoveCalls.Answer answer, String reason, int status, String offender) {
        MoveCalls.refused(way == Way.MCP ? OutlineCalls.Surface.MCP : OutlineCalls.Surface.REST, answer, reason,
            status);
        assertThat(answer.body().getList("data.offenders")).as(way + ": " + answer.raw()).containsExactly(offender);
        assertThat(answer.raw()).as(way + ": no refusal repeats a value the call sent").doesNotContain(SENT);
    }

    private static void refusedOnRest(Response answer, String reason, int status) {
        assertThat(answer.statusCode()).as(answer.asString()).isEqualTo(status);
        assertThat(answer.jsonPath().getString("reason")).as(answer.asString()).isEqualTo(reason);
        assertThat(answer.asString()).doesNotContain(SENT);
    }
}
