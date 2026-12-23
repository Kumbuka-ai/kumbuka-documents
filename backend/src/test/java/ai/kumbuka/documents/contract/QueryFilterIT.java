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
 * The filter of query (REA-0001 S8; the concept of the documents, section 6),
 * against the running service and PostgreSQL under the real roles, with the
 * platform's read contract staged (C22.3): every field of this step with every
 * operator it takes, at least once, the same on {@code GET}, on
 * {@code POST .../$query} and on the tool; {@code null}, {@code in}, the text
 * functions with {@code %} and {@code _} in the value found literally, the
 * lambdas over the tags with a token the scope does not declare; the trash
 * view as a filter on the existence, over every folder of the scope
 * ({@code *}); and a value with quotes, semicolons, comment marks and
 * keywords compared as a value, the statement unchanged. The documents are
 * laid down past every policy in a scope of their own, so that the test
 * chooses every value a filter compares.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
class QueryFilterIT {

    private static final String SCOPE = "query-filter";
    private static final String BARE = "query-filter-bare";
    private static final String DEFAULT = "default";
    private static final String ROUTER = "component:router";

    private static String scopeId = "";

    @BeforeAll
    static void layDownTheDocuments() {
        scopeId = DatabaseResource.scope(SCOPE);
        DatabaseResource.declare(scopeId, ROUTER, "declared");
        DatabaseResource.declare(scopeId, "team:a", "declared");
        DatabaseResource.declare(scopeId, "team:b", "declared");
        QueryCalls.seeded(scopeId, DEFAULT, "alpha", Map.of("title", "'Alpha guide'", "purpose", "'Install'",
            "summary", "'50%_off sale'", "version", "1", "created_at", "'2026-01-01T00:00:00Z'", "updated_at",
            "'2026-01-02T00:00:00Z'"), List.of(ROUTER, "team:a"));
        QueryCalls.seeded(scopeId, DEFAULT, "bravo", Map.of("title", "'Bravo'", "purpose", "'Operate'", "language",
            "'de'", "version", "3", "created_at", "'2026-02-01T00:00:00Z'", "updated_at", "'2026-02-05T00:00:00Z'"),
            List.of(ROUTER));
        QueryCalls.seeded(scopeId, DEFAULT, "charlie", Map.of("title", "'Charlie notes'", "purpose", "'Install'",
            "summary", "'5000 off'", "version", "7", "created_at", "'2026-03-01T00:00:00Z'", "updated_at",
            "'2026-03-02T00:00:00Z'"), List.of("team:b"));
        QueryCalls.seeded(scopeId, DEFAULT, "delta", Map.of("title", "'Delta'", "existence", "'trashed'",
            "trashed_by", "'" + DatabaseResource.WRITER + "'", "trashed_at", "'2026-04-02T00:00:00Z'", "created_at",
            "'2026-04-01T00:00:00Z'"), List.of(ROUTER));
        QueryCalls.seeded(scopeId, "reports", "echo", Map.of("title", "'Echo'", "version", "2", "created_at",
            "'2026-05-01T00:00:00Z'"), List.of("team:a"));
        String bareId = DatabaseResource.scope(BARE);
        DatabaseResource.declare(bareId, ROUTER, "declared");
        QueryCalls.seeded(bareId, DEFAULT, "golf", Map.of("title", "'Golf'"), List.of());
        QueryCalls.seeded(bareId, DEFAULT, "hotel", Map.of("title", "'Hotel'"), List.of(ROUTER));
        QueryCalls.seeded(scopeId, "reports", "foxtrot", Map.of("title", "'Foxtrot'", "existence", "'trashed'",
            "trashed_by", "'" + DatabaseResource.WRITER + "'", "trashed_at", "'2026-05-03T00:00:00Z'"), List.of());
    }

    @Test
    void every_field_with_every_operator_it_takes_selects_the_same_documents_on_every_way_in() {
        Map<String, List<String>> expected = new LinkedHashMap<>();
        expected.put("slug eq 'alpha'", List.of("alpha"));
        expected.put("title ne 'Bravo'", List.of("alpha", "charlie"));
        expected.put("'Bravo' eq title", List.of("bravo"));
        expected.put("purpose eq 'Install'", List.of("alpha", "charlie"));
        expected.put("not (purpose eq 'Install')", List.of("bravo"));
        expected.put("language in ('de', 'fr')", List.of("bravo"));
        expected.put("language gt 'da' and language lt 'en'", List.of("bravo"));
        expected.put("summary eq null", List.of("bravo"));
        expected.put("summary ne null", List.of("alpha", "charlie"));
        expected.put("summary ne '5000 off'", List.of("alpha", "bravo"));
        expected.put("contains(summary, '%_')", List.of("alpha"));
        expected.put("startswith(title, 'Al')", List.of("alpha"));
        expected.put("endswith(title, 'notes')", List.of("charlie"));
        expected.put("version gt 1", List.of("bravo", "charlie"));
        expected.put("version ge 3", List.of("bravo", "charlie"));
        expected.put("version lt 3", List.of("alpha"));
        expected.put("version le 3", List.of("alpha", "bravo"));
        expected.put("version eq 7", List.of("charlie"));
        expected.put("created_at gt 2026-01-15T00:00:00Z", List.of("bravo", "charlie"));
        expected.put("created_at le 2026-02-01T00:00:00Z", List.of("alpha", "bravo"));
        expected.put("updated_at lt 2026-02-01T00:00:00+01:00", List.of("alpha"));
        expected.put("updated_at ge 2026-03-02T00:00:00Z", List.of("charlie"));
        expected.put("trashed_by eq null", List.of("alpha", "bravo", "charlie"));
        expected.put("trashed_at eq null and folder eq 'default'", List.of("alpha", "bravo", "charlie"));
        expected.put("existence eq 'live'", List.of("alpha", "bravo", "charlie"));
        expected.put("existence eq 'trashed' and trashed_by eq '" + DatabaseResource.WRITER + "'",
            List.of("delta"));
        expected.put("existence ne 'live' and trashed_at gt 2026-04-01T00:00:00Z", List.of("delta"));
        expected.put("existence eq 'trashed' and trashed_by ne null", List.of("delta"));
        expected.put("existence eq 'gone'", List.of());
        expected.put("tags/any(t: t eq '" + ROUTER + "')", List.of("alpha", "bravo"));
        expected.put("tags/all(t: t eq '" + ROUTER + "')", List.of("bravo"));
        expected.put("tags/any(t: t in ('team:a', 'team:b'))", List.of("alpha", "charlie"));
        expected.put("tags/any(t: t eq 'team:a') and tags/any(t: t eq '" + ROUTER + "')", List.of("alpha"));
        expected.put("tags/any(t: t eq 'never:declared')", List.of());
        expected.put("tags/all(t: t eq 'never:declared')", List.of());
        expected.forEach((filter, slugs) -> {
            for (Way way : Way.values()) {
                JsonPath page = QueryCalls.page(way, SCOPE, DEFAULT, Map.of("filter", filter));
                assertThat(QueryCalls.paths(page)).as(way + ": " + filter)
                    .containsExactlyElementsOf(slugs.stream().map(slug -> DEFAULT + "/" + slug).toList());
            }
        });
    }

    @Test
    void the_folder_field_and_the_folder_star_select_over_every_folder_of_the_scope() {
        for (Way way : Way.values()) {
            assertThat(QueryCalls.paths(QueryCalls.page(way, SCOPE, "*", Map.of("filter", "folder eq 'reports'"))))
                .as(way.toString()).containsExactly("reports/echo");
            assertThat(QueryCalls.paths(QueryCalls.page(way, SCOPE, "*", Map.of("filter",
                "tags/any(t: t eq 'team:a')")))).as(way.toString()).containsExactly("default/alpha", "reports/echo");
            assertThat(QueryCalls.paths(QueryCalls.page(way, SCOPE, "*", Map.of()))).as(way + ": every live one")
                .containsExactly("default/alpha", "default/bravo", "default/charlie", "reports/echo");
        }
    }

    @Test
    void any_leaves_out_a_document_without_tags_and_all_names_it_whether_the_token_is_declared_or_not() {
        for (Way way : Way.values()) {
            for (String token : new String[] {ROUTER, "never:declared"}) {
                assertThat(QueryCalls.paths(QueryCalls.page(way, BARE, DEFAULT, Map.of("filter",
                    "tags/any(t: t eq '" + token + "')")))).as(way + ": any " + token)
                    .doesNotContain("default/golf");
                assertThat(QueryCalls.paths(QueryCalls.page(way, BARE, DEFAULT, Map.of("filter",
                    "tags/all(t: t eq '" + token + "')")))).as(way + ": all " + token).contains("default/golf");
            }
            assertThat(QueryCalls.paths(QueryCalls.page(way, BARE, DEFAULT, Map.of("filter",
                "tags/any(t: t eq '" + ROUTER + "')")))).as(way.toString()).containsExactly("default/hotel");
            assertThat(QueryCalls.paths(QueryCalls.page(way, BARE, DEFAULT, Map.of("filter",
                "tags/all(t: t eq '" + ROUTER + "')")))).as(way.toString())
                .containsExactly("default/golf", "default/hotel");
            assertThat(QueryCalls.paths(QueryCalls.page(way, BARE, DEFAULT, Map.of("filter",
                "tags/any(t: t eq 'never:declared')")))).as(way.toString()).isEmpty();
            assertThat(QueryCalls.paths(QueryCalls.page(way, BARE, DEFAULT, Map.of("filter",
                "tags/all(t: t eq 'never:declared')")))).as(way + ": exactly the documents without tags")
                .containsExactly("default/golf");
        }
    }

    @Test
    void without_a_predicate_on_the_existence_no_document_of_the_trash_comes_and_with_it_the_trash_alone() {
        for (Way way : Way.values()) {
            assertThat(QueryCalls.paths(QueryCalls.page(way, SCOPE, "*", Map.of("filter", "title ne 'none'"))))
                .as(way + ": no document of the trash").doesNotContain("default/delta", "reports/foxtrot");
            assertThat(QueryCalls.paths(QueryCalls.page(way, SCOPE, "*", Map.of("filter",
                "trashed_by eq '" + DatabaseResource.WRITER + "'")))).as(way + ": a filter on who trashed, live alone")
                .isEmpty();
            JsonPath trash = QueryCalls.page(way, SCOPE, "*", Map.of("filter", "existence eq 'trashed'", "select",
                "existence,trashed_by"));
            assertThat(QueryCalls.paths(trash)).as(way + ": the trash view of the scope")
                .containsExactly("default/delta", "reports/foxtrot");
            assertThat(trash.getList("objects.fields.existence")).containsOnly("trashed");
            assertThat(trash.getList("objects.fields.trashed_by")).containsOnly(DatabaseResource.WRITER);
        }
    }

    @Test
    void the_text_functions_find_percent_and_underscore_literally() {
        for (Way way : Way.values()) {
            assertThat(QueryCalls.paths(QueryCalls.page(way, SCOPE, DEFAULT, Map.of("filter",
                "contains(summary, '0%_')")))).as(way + ": the summary 50%_off, and not 5000 off")
                .containsExactly("default/alpha");
            assertThat(QueryCalls.paths(QueryCalls.page(way, SCOPE, DEFAULT, Map.of("filter",
                "contains(summary, '_')")))).as(way.toString()).containsExactly("default/alpha");
            assertThat(QueryCalls.paths(QueryCalls.page(way, SCOPE, DEFAULT, Map.of("filter",
                "startswith(summary, '5%')")))).as(way.toString()).isEmpty();
        }
    }

    @Test
    void a_value_with_quotes_semicolons_comments_or_keywords_is_compared_as_a_value_and_changes_no_statement() {
        long before = DatabaseResource.asRuntime(DatabaseResource.TENANT, DatabaseResource.WRITER,
            "SELECT count(*) FROM document WHERE scope_id = '" + scopeId + "'");
        String quote = "'";
        for (String value : new String[] {"alpha" + quote + quote + " or " + quote + quote + "1" + quote + quote
                + "=" + quote + quote + "1", "alpha; DELETE FROM documents.document; --", "alpha /* */ OR 1=1",
            "x) OR (1=1", "SELECT d FROM Document d", "%", "_lpha"}) {
            for (Way way : Way.values()) {
                for (String filter : new String[] {"slug eq '" + value + "'", "tags/any(t: t eq '" + value + "')",
                    "title in ('" + value + "')"}) {
                    assertThat(QueryCalls.paths(QueryCalls.page(way, SCOPE, DEFAULT, Map.of("filter", filter))))
                        .as(way + ": " + filter).isEmpty();
                }
            }
        }
        assertThat(DatabaseResource.asRuntime(DatabaseResource.TENANT, DatabaseResource.WRITER,
            "SELECT count(*) FROM document WHERE scope_id = '" + scopeId + "'")).as("no row changed")
            .isEqualTo(before);
        assertThat(QueryCalls.paths(QueryCalls.page(Way.GET, SCOPE, DEFAULT, Map.of("filter",
            "summary eq '50%_off sale'")))).as("the exact value is found").containsExactly("default/alpha");
    }

    @Test
    void a_filtered_page_answers_in_the_form_of_query() {
        JsonPath page = QueryCalls.page(Way.GET, SCOPE, DEFAULT, Map.of("filter", "slug eq 'alpha'", "select", "*"));

        assertThat(page.getMap("$").keySet()).containsExactly("objects");
        assertThat(page.getList("objects[0].fields.tags")).containsExactly(ROUTER, "team:a");
        assertThat(page.getString("objects[0].address")).isEqualTo("documents://" + SCOPE + "/default/alpha");
    }
}
