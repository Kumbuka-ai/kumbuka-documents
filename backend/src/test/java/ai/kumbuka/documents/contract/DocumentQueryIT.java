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
import ai.kumbuka.documents.platform.CallerPermissions;
import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import io.quarkus.test.security.TestSecurity;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The listing of the documents of a folder on REST and on MCP, against the
 * running service and PostgreSQL under the real roles, with the platform's
 * read contract staged (C22.3): a first page without a cursor that says
 * whether more follows, a walk over several pages without gap and without
 * repeat in the order the store holds, in both directions and by both sorts
 * (ADR-0049), the refusals of the paging arguments, a scope without a
 * permission of the service answered {@code NOT_FOUND} and never an empty
 * page, and no row of another tenant.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
class DocumentQueryIT {

    private static final String FOLDER = "/api/" + DatabaseResource.VISIBLE + "/default";
    private static final List<String> SEEDED = List.of("query-a", "query-b", "query-c", "query-d", "query-e",
        "query-f", "query-g");
    private static final String FOREIGN_ROW = "query-foreign-tenant";

    /**
     * Lays down the documents of the walk, and a document of the other tenant
     * whose row names the scope of the bound tenant, past every policy, so that
     * only the tenancy of the store keeps it out of the listing.
     */
    @BeforeAll
    static void layDownTheDocuments() {
        for (String slug : SEEDED) {
            DatabaseResource.execute(insert(DatabaseResource.TENANT, slug));
        }
        DatabaseResource.execute(insert(DatabaseResource.OTHER_TENANT, FOREIGN_ROW));
    }

    @Test
    void the_first_page_without_a_cursor_holds_the_page_and_says_whether_more_follows() {
        Response first = page(Map.of("page_size", 2));

        assertThat(first.statusCode()).as(first.asString()).isEqualTo(200);
        assertThat(first.jsonPath().getList("objects")).hasSize(2);
        assertThat(first.jsonPath().getString("next_cursor")).as("more follows").isNotBlank();
        assertThat(first.jsonPath().getMap("$").keySet()).as("the standard selection names what it left out")
            .containsExactlyInAnyOrder("objects", "omitted", "next_cursor");
        assertThat(page(Map.of("page_size", 2, "select", "*")).jsonPath().getMap("$").keySet())
            .as("the complete object leaves out nothing").containsExactlyInAnyOrder("objects", "next_cursor");
        assertThat(first.jsonPath().getString("objects[0].address")).startsWith("documents://probe-documents/default/");
        assertThat(first.jsonPath().getString("objects[0].conflict_token")).isNotBlank();
        assertThat(first.jsonPath().getList("objects[0].next.call")).containsExactly("read");

        Response all = page(Map.of("page_size", 200));
        assertThat(all.jsonPath().getList("objects").size()).as("this folder holds fewer than 200 documents")
            .isLessThan(200);
        assertThat(all.jsonPath().getString("next_cursor")).as("the last page hands out no cursor").isNull();
        assertThat(all.jsonPath().getMap("$").keySet()).containsExactlyInAnyOrder("objects", "omitted");
        assertThat(page(Map.of("page_size", 200, "select", "*")).jsonPath().getMap("$").keySet())
            .containsExactly("objects");
    }

    @Test
    void a_walk_by_slug_goes_over_every_page_without_gap_and_without_repeat() {
        List<String> ascending = walk("slug", "asc", 2);

        assertThat(ascending).as("in the order the store holds")
            .isEqualTo(stored("ORDER BY slug ASC"));
        assertThat(ascending).containsAll(SEEDED).doesNotHaveDuplicates().doesNotContain(FOREIGN_ROW);
        List<String> descending = walk("slug", "desc", 3);
        assertThat(descending).isEqualTo(stored("ORDER BY slug DESC"));
    }

    @Test
    void a_walk_by_creation_time_ends_every_tie_in_the_slug() {
        List<String> ascending = walk("created_at", "asc", 2);

        assertThat(ascending).isEqualTo(stored("ORDER BY created_at ASC, slug ASC"));
        assertThat(ascending).containsAll(SEEDED).doesNotHaveDuplicates();
        assertThat(walk("created_at", "desc", 2)).isEqualTo(stored("ORDER BY created_at DESC, slug DESC"));
    }

    @Test
    void a_walk_goes_on_from_rest_to_mcp_with_the_same_cursor() {
        Response first = page(Map.of("page_size", 2));
        String cursor = first.jsonPath().getString("next_cursor");

        Response tool = mcp("{\"scope\":\"" + DatabaseResource.VISIBLE + "\",\"folder\":\"default\",\"target\":"
            + "\"document\",\"page_size\":2,\"after\":\"" + cursor + "\"}");

        assertThat(tool.jsonPath().getBoolean("result.isError")).as(tool.asString()).isFalse();
        List<String> slugs = slugs(tool.jsonPath().getList("result.structuredContent.objects.address"));
        assertThat(slugs).isEqualTo(stored("ORDER BY slug ASC").subList(2, 4));
        assertThat(tool.jsonPath().getList("result.structuredContent.objects[0].next.call"))
            .containsExactly("documents_read");
    }

    @Test
    void a_cursor_of_another_scope_sort_or_direction_is_foreign() {
        String cursor = page(Map.of("page_size", 1)).jsonPath().getString("next_cursor");

        foreign(given().queryParam("target", "document").queryParam("after", cursor)
            .get("/api/" + DatabaseResource.LOCKED + "/default"), "another scope");
        foreign(given().queryParam("target", "document").queryParam("after", cursor).queryParam("sort", "created_at")
            .get(FOLDER), "another sort");
        foreign(given().queryParam("target", "document").queryParam("after", cursor).queryParam("direction", "desc")
            .get(FOLDER), "another direction");
        foreign(given().queryParam("target", "document").queryParam("after", cursor)
            .get("/api/no-such-scope/default"), "a scope nobody sees, decided before the scope (C1.3)");
    }

    @Test
    void the_paging_arguments_are_refused_outside_their_form() {
        Response malformed = page(Map.of("after", "not-a-cursor"));
        assertThat(malformed.statusCode()).as(malformed.asString()).isEqualTo(400);
        assertThat(malformed.jsonPath().getString("reason")).isEqualTo("CURSOR_MALFORMED");
        assertThat(malformed.jsonPath().getList("data.offenders")).containsExactly("after");
        assertThat(malformed.asString()).doesNotContain("not-a-cursor");
        for (Object size : new Object[] {201, 0, "fifty"}) {
            Response rejected = page(Map.of("page_size", size));
            assertThat(rejected.statusCode()).as(size + ": " + rejected.asString()).isEqualTo(400);
            assertThat(rejected.jsonPath().getString("reason")).isEqualTo("PAGE_SIZE_REJECTED");
            assertThat(rejected.jsonPath().getList("data.offenders")).containsExactly("page_size");
        }
        Response undeclared = page(Map.of("sort", "title"));
        assertThat(undeclared.statusCode()).as(undeclared.asString()).isEqualTo(400);
        assertThat(undeclared.jsonPath().getString("reason")).isEqualTo("SORT_UNDECLARED");
        Response untargeted = given().get(FOLDER);
        assertThat(untargeted.statusCode()).as(untargeted.asString()).isEqualTo(400);
        assertThat(untargeted.jsonPath().getString("reason")).isEqualTo("ARGUMENT_MISSING");
        assertThat(untargeted.jsonPath().getList("data.offenders")).containsExactly("target");
        Response undeclaredFolder = given().queryParam("target", "document")
            .get("/api/" + DatabaseResource.VISIBLE + "/reports");
        assertThat(undeclaredFolder.statusCode()).as(undeclaredFolder.asString()).isEqualTo(422);
        assertThat(undeclaredFolder.jsonPath().getString("reason")).isEqualTo("SELECTOR_UNDECLARED");
    }

    @Test
    @TestSecurity(user = DatabaseResource.SECOND, roles = DatabaseResource.FOREIGN_ROLE,
        augmentors = CallerPermissions.class)
    void a_scope_without_a_permission_of_the_service_answers_not_found_and_never_an_empty_page() {
        Response refused = page(Map.of());

        assertThat(refused.statusCode()).as(refused.asString()).isEqualTo(404);
        assertThat(refused.jsonPath().getString("reason")).isEqualTo("NOT_FOUND");
        assertThat(refused.asString()).doesNotContain("objects");
    }

    @Test
    void a_scope_the_caller_does_not_see_answers_not_found() {
        for (String scope : new String[] {DatabaseResource.PRIVATE, DatabaseResource.OTHER, "no-such-scope"}) {
            Response refused = given().queryParam("target", "document").get("/api/" + scope + "/default");
            assertThat(refused.statusCode()).as(scope + ": " + refused.asString()).isEqualTo(404);
        }
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.READER,
        augmentors = CallerPermissions.class)
    void the_reader_lists_the_folder() {
        Response listed = page(Map.of("page_size", 200));

        assertThat(listed.statusCode()).as(listed.asString()).isEqualTo(200);
        assertThat(slugs(listed.jsonPath().getList("objects.address"))).containsAll(SEEDED)
            .doesNotContain(FOREIGN_ROW);
    }

    /** Every slug of the folder, walked page by page with {@code size} per page; at least three pages. */
    private static List<String> walk(String sort, String direction, int size) {
        List<String> slugs = new ArrayList<>();
        Optional<String> after = Optional.empty();
        int pages = 0;
        do {
            RequestSpecification request = given().queryParam("target", "document").queryParam("page_size", size)
                .queryParam("sort", sort).queryParam("direction", direction);
            after.ifPresent(cursor -> request.queryParam("after", cursor));
            Response page = request.get(FOLDER);
            assertThat(page.statusCode()).as(page.asString()).isEqualTo(200);
            List<String> found = slugs(page.jsonPath().getList("objects.address"));
            assertThat(found.size()).as("a page holds at most its size").isLessThanOrEqualTo(size);
            slugs.addAll(found);
            after = Optional.ofNullable(page.jsonPath().getString("next_cursor"));
            pages++;
        } while (after.isPresent() && pages < 500);
        assertThat(pages).as("the walk runs over at least three pages").isGreaterThanOrEqualTo(3);
        assertThat(new HashSet<>(slugs)).as("no document twice").hasSize(slugs.size());
        return slugs;
    }

    /** The slugs of the live documents of the folder of the visible scope, in {@code order}, as the store holds them. */
    private static List<String> stored(String order) {
        String joined = DatabaseResource.textAsRuntime(DatabaseResource.TENANT, DatabaseResource.WRITER,
            "SELECT string_agg(slug, ',' " + order + ") FROM document WHERE scope_id = '"
                + DatabaseResource.VISIBLE_ID + "' AND folder = 'default' AND existence = 'live'");
        return List.of(joined.split(","));
    }

    private static List<String> slugs(List<String> addresses) {
        return addresses.stream().map(address -> address.substring(address.lastIndexOf('/') + 1)).toList();
    }

    private static Response page(Map<String, Object> parameters) {
        RequestSpecification request = given().queryParam("target", "document");
        parameters.forEach(request::queryParam);
        return request.get(FOLDER);
    }

    private static void foreign(Response refused, String why) {
        assertThat(refused.statusCode()).as(why + ": " + refused.asString()).isEqualTo(400);
        assertThat(refused.jsonPath().getString("reason")).as(why).isEqualTo("CURSOR_FOREIGN");
        assertThat(refused.jsonPath().getList("data.offenders")).as(why).containsExactly("after");
    }

    private static Response mcp(String arguments) {
        return given().contentType("application/json").body("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":"
            + "\"tools/call\",\"params\":{\"name\":\"documents_query\",\"arguments\":" + arguments + "}}").post("/mcp");
    }

    private static String insert(String tenant, String slug) {
        return "INSERT INTO documents.document (id, tenant_id, scope_id, folder, slug, title, purpose, language, "
            + "existence, version, conflict_token, created_at, updated_at) SELECT gen_random_uuid(), '" + tenant
            + "', '" + DatabaseResource.VISIBLE_ID + "', 'default', '" + slug + "', 't', 'p', 'en', 'live', 1, "
            + "'2026-12-14T06:00:00Z', '2026-12-14T06:00:00Z', '2026-12-14T06:00:00Z' WHERE NOT EXISTS (SELECT 1 "
            + "FROM documents.document WHERE tenant_id = '" + tenant + "' AND slug = '" + slug + "')";
    }
}
