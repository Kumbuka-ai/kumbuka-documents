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

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The paging of a query of the target {@code section} (ADR-0049, REA-0001 S8),
 * against the running service and PostgreSQL under the real roles (C22.3): a
 * walk over several pages without repeat and without gap, in the order the
 * store holds -- the sort key, then the folder with {@code *}, the slug of the
 * document and the slug of the section --, by both sorts and in both
 * directions, over one folder and over two ({@code *}); with two documents that
 * carry sections of the same slugs, two folders that hold documents of the
 * same slug, and sections laid down at the same time; with a filter and
 * without; and {@code count} on every page equal to the number of sections the
 * walk hands out. A section of a document in the trash and a section that is
 * not live are on no page.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
class QuerySectionPagingIT {

    private static final String SCOPE = "query-section-paging";
    private static final String TAG = "paged:yes";
    private static final String FILTER = "tags/any(t: t eq '" + TAG + "')";
    private static final String LIVE = "s.existence = 'live' AND d.existence = 'live'";
    private static final String TAGGED = LIVE + " AND EXISTS (SELECT 1 FROM tag_attachment a WHERE a.section_id = s.id"
        + " AND a.token = '" + TAG + "')";

    private static String scopeId = "";

    @BeforeAll
    static void layDownTheSections() {
        scopeId = DatabaseResource.scope(SCOPE);
        DigestCalls.folderRow(DatabaseResource.TENANT, scopeId, "reports", "Reports", "A second folder.");
        for (String document : new String[] {"alpha", "bravo", "charlie", "zulu"}) {
            QueryCalls.seeded(scopeId, "default", document, "zulu".equals(document) ? Map.of("existence",
                "'trashed'", "trashed_by", "'" + DatabaseResource.WRITER + "'", "trashed_at", "now()") : Map.of(),
                List.of());
        }
        QueryCalls.seeded(scopeId, "reports", "alpha", Map.of(), List.of());
        section("default", "alpha", "intro", "2026-12-01");
        section("default", "alpha", "notes", "2026-12-02");
        section("default", "alpha", "setup", "2026-12-01");
        section("default", "bravo", "intro", "2026-12-01");
        section("default", "bravo", "notes", "2026-12-01");
        section("default", "bravo", "setup", "2026-12-01");
        section("default", "charlie", "intro", "2026-12-03");
        QueryCalls.seededSection(scopeId, "default", "charlie", "appendix", Map.of("created_at",
            "'2026-12-03T06:00:00Z'"), List.of());
        section("default", "zulu", "intro", "2026-12-01");
        section("reports", "alpha", "intro", "2026-12-01");
        section("reports", "alpha", "setup", "2026-12-02");
        QueryCalls.seededSection(scopeId, "default", "alpha", "gone", Map.of("existence", "'removed'"), List.of(TAG));
    }

    @Test
    void a_walk_over_one_folder_hands_out_every_section_once_in_the_order_the_store_holds() {
        for (Way way : Way.values()) {
            List<JsonPath> pages = QueryCalls.walk(way, SCOPE, "default", 2, sections(Map.of()));
            assertThat(QueryCalls.sectionPaths(pages)).as(way + ": by the slug of the section, then of the document")
                .isEqualTo(QueryCalls.storedSections(scopeId, "d.folder = 'default' AND " + LIVE,
                    "ORDER BY s.slug ASC, d.slug ASC"))
                .hasSize(8);
            assertThat(pages.size()).as("several pages").isGreaterThanOrEqualTo(4);
            assertThat(QueryCalls.sectionPaths(QueryCalls.walk(way, SCOPE, "default", 3, sections(Map.of(
                "direction", "desc", "filter", FILTER))))).as(way + ": descending, filtered")
                .isEqualTo(QueryCalls.storedSections(scopeId, "d.folder = 'default' AND " + TAGGED,
                    "ORDER BY s.slug DESC, d.slug DESC"));
        }
        assertThat(QueryCalls.sectionPaths(QueryCalls.walk(Way.GET, SCOPE, "default", 2, sections(Map.of("sort",
            "created_at", "direction", "desc"))))).as("by the time it was laid down, ties by the slugs")
            .isEqualTo(QueryCalls.storedSections(scopeId, "d.folder = 'default' AND " + LIVE,
                "ORDER BY s.created_at DESC, d.slug DESC, s.slug DESC"));
        assertThat(QueryCalls.sectionPaths(QueryCalls.walk(Way.BODY, SCOPE, "default", 1, sections(Map.of("sort",
            "created_at"))))).isEqualTo(QueryCalls.storedSections(scopeId, "d.folder = 'default' AND " + LIVE,
                "ORDER BY s.created_at ASC, d.slug ASC, s.slug ASC"));
    }

    @Test
    void a_walk_over_every_folder_orders_by_the_sort_key_then_the_folder_then_the_document_then_the_section() {
        for (Way way : Way.values()) {
            List<JsonPath> ascending = QueryCalls.walk(way, SCOPE, "*", 2, sections(Map.of()));
            assertThat(QueryCalls.sectionPaths(ascending)).as(way + ": by slug, then folder, then document")
                .isEqualTo(QueryCalls.storedSections(scopeId, LIVE, "ORDER BY s.slug ASC, d.folder ASC, d.slug ASC"))
                .contains("default/alpha/intro", "reports/alpha/intro").hasSize(10);
            assertThat(QueryCalls.sectionPaths(QueryCalls.walk(way, SCOPE, "*", 3, sections(Map.of("sort",
                "created_at", "direction", "desc", "filter", FILTER))))).as(way + ": by time, descending, filtered")
                .isEqualTo(QueryCalls.storedSections(scopeId, TAGGED,
                    "ORDER BY s.created_at DESC, d.folder DESC, d.slug DESC, s.slug DESC"));
        }
        assertThat(QueryCalls.sectionPaths(QueryCalls.walk(Way.GET, SCOPE, "*", 3, sections(Map.of("sort",
            "created_at"))))).isEqualTo(QueryCalls.storedSections(scopeId, LIVE,
                "ORDER BY s.created_at ASC, d.folder ASC, d.slug ASC, s.slug ASC"));
        assertThat(QueryCalls.sectionPaths(QueryCalls.walk(Way.MCP, SCOPE, "*", 4, sections(Map.of("direction",
            "desc"))))).isEqualTo(QueryCalls.storedSections(scopeId, LIVE,
                "ORDER BY s.slug DESC, d.folder DESC, d.slug DESC"));
    }

    @Test
    void the_count_on_every_page_is_the_number_of_sections_the_walk_hands_out_and_absent_where_not_asked() {
        for (Way way : Way.values()) {
            for (String folder : new String[] {"default", "*"}) {
                for (Map<String, Object> filter : List.<Map<String, Object>>of(Map.of(), Map.of("filter", FILTER))) {
                    Map<String, Object> arguments = new LinkedHashMap<>(filter);
                    arguments.put("count", true);
                    List<JsonPath> pages = QueryCalls.walk(way, SCOPE, folder, 3, sections(arguments));
                    int handed = QueryCalls.sectionPaths(pages).size();
                    assertThat(pages).as(way + " " + folder + " " + filter + ": every page carries the count")
                        .allSatisfy(page -> assertThat(page.getLong("count")).isEqualTo(handed));
                }
            }
            assertThat(QueryCalls.page(way, SCOPE, "*", sections(Map.of("page_size", 2))).getMap("$"))
                .as(way + ": no count where the call does not ask").doesNotContainKey("count");
        }
        assertThat(QueryCalls.page(Way.GET, SCOPE, "*", sections(Map.of("count", true, "page_size", 1)))
            .getLong("count")).as("the live sections of the live documents of every folder").isEqualTo(10L);
    }

    /** Lays down the section {@code slug} of {@code document} in {@code folder}, laid down on {@code day}, tagged. */
    private static void section(String folder, String document, String slug, String day) {
        QueryCalls.seededSection(scopeId, folder, document, slug, Map.of("created_at", "'" + day + "T06:00:00Z'"),
            List.of(TAG));
    }

    /** The arguments of a query of sections with {@code arguments} beside the target. */
    private static Map<String, Object> sections(Map<String, Object> arguments) {
        Map<String, Object> sent = new LinkedHashMap<>(arguments);
        sent.put("target", "section");
        return sent;
    }
}
