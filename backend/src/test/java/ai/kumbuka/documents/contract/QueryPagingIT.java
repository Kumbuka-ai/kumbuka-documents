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
import ai.kumbuka.documents.platform.CallerPermissions;
import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import io.quarkus.test.security.TestSecurity;
import io.restassured.path.json.JsonPath;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The paging of a filtered query and of the folder {@code *} (ADR-0049,
 * REA-0001 S8), against the running service and PostgreSQL under the real
 * roles (C22.3): a walk over several pages without repeat and without gap, in
 * the order the store holds, by both sorts and in both directions, over one
 * folder and over two ({@code *}, the second folder laid down as a row, as
 * DigestIT does); {@code count} on every page equal to the number of objects
 * the walk hands out, and absent where the call does not ask; and a cursor of
 * the former form, without a filter, paging on.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
class QueryPagingIT {

    private static final String SCOPE = "query-paging";
    private static final String TAG = "paged:yes";
    private static final String FILTER = "tags/any(t: t eq '" + TAG + "')";
    private static final String WHERE = "existence = 'live' AND EXISTS (SELECT 1 FROM tag_attachment a WHERE "
        + "a.document_id = d.id AND a.token = '" + TAG + "')";

    private static String scopeId = "";

    @BeforeAll
    static void layDownTheDocuments() {
        scopeId = DatabaseResource.scope(SCOPE);
        DigestCalls.folderRow(DatabaseResource.TENANT, scopeId, "reports", "Reports", "A second folder.");
        for (int i = 0; i < 7; i++) {
            QueryCalls.seeded(scopeId, "default", "doc-" + i, Map.of("created_at",
                "'2026-12-0" + (1 + i % 3) + "T06:00:00Z'"), List.of(TAG));
            QueryCalls.seeded(scopeId, "default", "plain-" + i, Map.of(), List.of());
        }
        for (int i = 0; i < 5; i++) {
            QueryCalls.seeded(scopeId, "reports", "doc-" + i, Map.of("created_at",
                "'2026-12-0" + (1 + i % 2) + "T06:00:00Z'"), List.of(TAG));
        }
        QueryCalls.seeded(scopeId, "reports", "doc-trashed", Map.of("existence", "'trashed'", "trashed_by",
            "'" + DatabaseResource.WRITER + "'", "trashed_at", "now()"), List.of(TAG));
    }

    @Test
    void a_filtered_walk_over_one_folder_hands_out_every_document_once_in_the_order_the_store_holds() {
        for (Way way : Way.values()) {
            assertThat(QueryCalls.paths(QueryCalls.walk(way, SCOPE, "default", 2, Map.of("filter", FILTER))))
                .as(way.toString())
                .isEqualTo(QueryCalls.stored(scopeId, "folder = 'default' AND " + WHERE, "ORDER BY slug ASC"));
        }
        assertThat(QueryCalls.paths(QueryCalls.walk(Way.GET, SCOPE, "default", 3, Map.of("filter", FILTER,
            "sort", "created_at", "direction", "desc"))))
            .isEqualTo(QueryCalls.stored(scopeId, "folder = 'default' AND " + WHERE,
                "ORDER BY created_at DESC, slug DESC"));
    }

    @Test
    void a_walk_over_every_folder_orders_by_the_sort_key_then_the_folder_then_the_slug() {
        String where = WHERE;
        for (Way way : Way.values()) {
            List<JsonPath> ascending = QueryCalls.walk(way, SCOPE, "*", 2, Map.of("filter", FILTER));
            assertThat(QueryCalls.paths(ascending)).as(way + ": by slug, then folder")
                .isEqualTo(QueryCalls.stored(scopeId, where, "ORDER BY slug ASC, folder ASC"))
                .hasSize(12);
            assertThat(ascending.size()).as("several pages").isGreaterThanOrEqualTo(3);
        }
        assertThat(QueryCalls.paths(QueryCalls.walk(Way.BODY, SCOPE, "*", 2, Map.of("filter", FILTER,
            "direction", "desc")))).isEqualTo(QueryCalls.stored(scopeId, where, "ORDER BY slug DESC, folder DESC"));
        assertThat(QueryCalls.paths(QueryCalls.walk(Way.GET, SCOPE, "*", 4, Map.of("filter", FILTER,
            "sort", "created_at")))).isEqualTo(QueryCalls.stored(scopeId, where,
                "ORDER BY created_at ASC, folder ASC, slug ASC"));
        assertThat(QueryCalls.paths(QueryCalls.walk(Way.MCP, SCOPE, "*", 5, Map.of("filter", FILTER,
            "sort", "created_at", "direction", "desc")))).isEqualTo(QueryCalls.stored(scopeId, where,
                "ORDER BY created_at DESC, folder DESC, slug DESC"));
    }

    @Test
    void the_count_on_every_page_is_the_number_the_walk_hands_out_and_absent_where_not_asked() {
        for (Way way : Way.values()) {
            for (String folder : new String[] {"default", "*"}) {
                List<JsonPath> pages = QueryCalls.walk(way, SCOPE, folder, 3, Map.of("filter", FILTER, "count",
                    true));
                int handed = QueryCalls.paths(pages).size();
                assertThat(pages).as(way + " " + folder + ": every page carries the count")
                    .allSatisfy(page -> assertThat(page.getLong("count")).isEqualTo(handed));
            }
            JsonPath uncounted = QueryCalls.page(way, SCOPE, "*", Map.of("filter", FILTER, "page_size", 2));
            assertThat(uncounted.getMap("$")).as(way + ": no count where the call does not ask")
                .doesNotContainKey("count");
            JsonPath unasked = QueryCalls.page(way, SCOPE, "*", Map.of("filter", FILTER, "count", false));
            assertThat(unasked.getMap("$")).doesNotContainKey("count");
        }
        JsonPath all = QueryCalls.page(Way.GET, SCOPE, "*", Map.of("count", true, "page_size", 1));
        assertThat(all.getLong("count")).as("without a filter, the live documents of every folder")
            .isEqualTo(QueryCalls.stored(scopeId, "existence = 'live'", "").size());
    }

    @Test
    void a_cursor_of_the_former_form_pages_on_a_named_folder_without_a_filter() {
        List<String> stored = QueryCalls.stored(scopeId, "folder = 'default' AND existence = 'live'",
            "ORDER BY slug ASC");
        String last = stored.get(2).substring("default/".length());
        String former = Base64.getUrlEncoder().withoutPadding().encodeToString(String.join("|", "d1",
            DatabaseResource.TENANT, SCOPE, "default", "document", "slug", "asc", "2026-12-14T06:00:00Z", last)
            .getBytes(StandardCharsets.UTF_8));
        Map<String, Object> arguments = new LinkedHashMap<>();
        arguments.put("after", former);
        arguments.put("page_size", 2);

        JsonPath next = QueryCalls.page(Way.GET, SCOPE, "default", arguments);

        assertThat(QueryCalls.paths(next)).isEqualTo(stored.subList(3, 5));
        MoveCalls.Answer filtered = QueryCalls.query(Way.GET, SCOPE, "default", Map.of("after", former,
            "filter", FILTER));
        MoveCalls.refused(OutlineCalls.Surface.REST, filtered, "CURSOR_FOREIGN", 400);
        MoveCalls.Answer every = QueryCalls.query(Way.GET, SCOPE, "*", Map.of("after", former));
        MoveCalls.refused(OutlineCalls.Surface.REST, every, "CURSOR_FOREIGN", 400);
    }
}
