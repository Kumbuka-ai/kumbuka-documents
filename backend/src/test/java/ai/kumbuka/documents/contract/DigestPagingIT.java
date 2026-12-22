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
import ai.kumbuka.documents.platform.CallerPermissions;
import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import io.quarkus.test.security.TestSecurity;
import io.restassured.path.json.JsonPath;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

import static ai.kumbuka.documents.contract.DigestCalls.page;
import static ai.kumbuka.documents.contract.DigestCalls.slugs;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The pages of the catalogue of a scope ({@code digest}, REA-0001 S8, A4) on
 * REST and on MCP, against the running service and PostgreSQL under the real
 * roles (C22.3): a walk hands out every live document once, by folder and
 * slug, with the rest after each page and the folders on the first page
 * alone; the page size may change from page to page; a page that holds the
 * last document hands out no cursor; a document laid down behind the cursor
 * comes, one laid down before it does not, and none comes twice; and the
 * last document of a page moved into the trash before the next page leaves
 * the walk whole. The slugs share a prefix and differ in one letter, so that
 * their order is the same by bytes and by the collation of the database.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
class DigestPagingIT {

    private static final List<String> SEVEN = List.of("entry-a", "entry-b", "entry-c", "entry-d", "entry-e",
        "entry-f", "entry-g");

    @Test
    void a_walk_hands_out_every_live_document_once_by_folder_and_slug_on_rest() {
        walk(Surface.REST);
    }

    @Test
    void a_walk_hands_out_every_live_document_once_by_folder_and_slug_on_mcp() {
        walk(Surface.MCP);
    }

    /** Seven documents laid down out of their order, walked three a page. */
    private static void walk(Surface surface) {
        String scope = "digest-walk-" + surface.name().toLowerCase(Locale.ROOT);
        DatabaseResource.scope(scope);
        DigestCalls.created(scope, List.of("entry-d", "entry-a", "entry-g", "entry-c", "entry-f", "entry-b",
            "entry-e"));

        List<JsonPath> pages = DigestCalls.walk(surface, scope, List.of(3));

        assertThat(pages).hasSize(3);
        assertThat(slugs(pages.get(0))).containsExactly("entry-a", "entry-b", "entry-c");
        assertThat(slugs(pages.get(1))).containsExactly("entry-d", "entry-e", "entry-f");
        assertThat(slugs(pages.get(2))).containsExactly("entry-g");
        assertThat(pages.stream().map(page -> page.getLong("remaining")).toList()).as("the rest after each page")
            .containsExactly(4L, 1L, 0L);
        assertThat(pages.get(0).getList("folders")).as("the folders on the first page").hasSize(1);
        assertThat(pages.get(1).getMap("$")).as("and on no further page").doesNotContainKey("folders");
        assertThat(pages.get(2).getMap("$")).doesNotContainKey("folders").doesNotContainKey("next_cursor");
    }

    @Test
    void the_page_size_may_change_during_a_walk() {
        String scope = "digest-sizes";
        DatabaseResource.scope(scope);
        DigestCalls.created(scope, SEVEN);
        for (Surface surface : Surface.values()) {
            List<JsonPath> pages = DigestCalls.walk(surface, scope, List.of(2, 4, 5));
            assertThat(pages.stream().map(DigestCalls::slugs).toList()).as(surface.name()).containsExactly(
                List.of("entry-a", "entry-b"), List.of("entry-c", "entry-d", "entry-e", "entry-f"),
                List.of("entry-g"));
            assertThat(pages.stream().map(page -> page.getLong("remaining")).toList()).containsExactly(5L, 1L, 0L);
        }
    }

    @Test
    void exactly_one_full_page_hands_out_no_cursor() {
        String scope = "digest-full";
        DatabaseResource.scope(scope);
        DigestCalls.created(scope, List.of("entry-a", "entry-b", "entry-c"));
        for (Surface surface : Surface.values()) {
            JsonPath page = page(surface, scope, Optional.of(3), Optional.empty());
            assertThat(slugs(page)).as(surface.name()).containsExactly("entry-a", "entry-b", "entry-c");
            assertThat(page.getLong("remaining")).isZero();
            assertThat(page.getMap("$")).as("the page holds the last document: no cursor")
                .doesNotContainKey("next_cursor");
        }
    }

    @Test
    void a_page_without_a_page_size_holds_fifty_documents() {
        String scope = "digest-standard";
        String scopeId = DatabaseResource.scope(scope);
        DatabaseResource.execute("INSERT INTO documents.document (id, tenant_id, scope_id, folder, slug, title, "
            + "purpose, language, existence, version, conflict_token, created_at, updated_at) SELECT "
            + "gen_random_uuid(), '" + DatabaseResource.TENANT + "', '" + scopeId + "', 'default', 'bulk-' || "
            + "lpad(n::text, 3, '0'), 't', 'p', 'en', 'live', 1, now(), now(), now() FROM generate_series(1, 51) n");
        for (Surface surface : Surface.values()) {
            JsonPath page = page(surface, scope, Optional.empty(), Optional.empty());
            assertThat(slugs(page)).as(surface + ": the standard page").hasSize(50).startsWith("bulk-001")
                .endsWith("bulk-050");
            assertThat(page.getLong("remaining")).isEqualTo(1);
            assertThat(page.getString("next_cursor")).isNotBlank();
        }
    }

    @Test
    void a_document_laid_down_behind_the_cursor_comes_and_one_laid_down_before_it_does_not() {
        for (Surface surface : Surface.values()) {
            String scope = "digest-during-" + surface.name().toLowerCase(Locale.ROOT);
            DatabaseResource.scope(scope);
            DigestCalls.created(scope, List.of("entry-b", "entry-d", "entry-f"));
            JsonPath first = page(surface, scope, Optional.of(2), Optional.empty());
            assertThat(slugs(first)).containsExactly("entry-b", "entry-d");
            assertThat(first.getLong("remaining")).isEqualTo(1);

            DigestCalls.created(scope, List.of("entry-a", "entry-e"));

            List<String> seen = new ArrayList<>(slugs(first));
            JsonPath second = page(surface, scope, Optional.of(2), Optional.of(first.getString("next_cursor")));
            seen.addAll(slugs(second));
            assertThat(slugs(second)).as(surface + ": the one behind the cursor comes, the one before it does not")
                .containsExactly("entry-e", "entry-f");
            assertThat(second.getLong("remaining")).isZero();
            assertThat(seen).as("no document twice").doesNotHaveDuplicates();
        }
    }

    @Test
    void the_last_document_of_a_page_moved_into_the_trash_before_the_next_page_leaves_the_walk_whole() {
        for (Surface surface : Surface.values()) {
            String scope = "digest-trashed-" + surface.name().toLowerCase(Locale.ROOT);
            DatabaseResource.scope(scope);
            DigestCalls.created(scope, List.of("entry-a", "entry-b", "entry-c", "entry-d"));
            JsonPath first = page(surface, scope, Optional.of(2), Optional.empty());
            assertThat(slugs(first)).containsExactly("entry-a", "entry-b");

            DigestCalls.trashed(scope, "entry-b");

            JsonPath second = page(surface, scope, Optional.of(2), Optional.of(first.getString("next_cursor")));
            assertThat(slugs(second)).as(surface + ": the cursor of a document in the trash goes on after it")
                .containsExactly("entry-c", "entry-d");
            assertThat(second.getLong("remaining")).isZero();
        }
    }
}
