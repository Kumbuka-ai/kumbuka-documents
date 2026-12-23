/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.architecture;

import ai.kumbuka.documents.DatabaseResource;
import ai.kumbuka.documents.WithoutRealm;
import ai.kumbuka.documents.platform.CallerPermissions;
import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import io.quarkus.test.security.TestSecurity;
import io.restassured.path.json.JsonPath;
import io.restassured.response.Response;
import org.junit.jupiter.api.Test;

import java.util.List;

import static ai.kumbuka.documents.DatabaseResource.OTHER_MEMBER;
import static ai.kumbuka.documents.DatabaseResource.OTHER_TENANT;
import static ai.kumbuka.documents.DatabaseResource.PRIVATE_ID;
import static ai.kumbuka.documents.DatabaseResource.TENANT;
import static ai.kumbuka.documents.DatabaseResource.WRITER;
import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The guard of the filter of query (REA-0001 S8, S9), observed red on every
 * build: a filter -- with {@code tags/any} and over every folder of the scope
 * ({@code *}) -- takes no document and no tag of another scope or of another
 * tenant, and {@code count} counts none. The database keeps none of them out
 * of a read of the runtime role by the scope -- the tenant policies bind the
 * tenant, and the restrictive policies {@code *_scope_visible} hold for
 * INSERT alone --, so it is the binding of each statement, the subquery of
 * the tags included, to the scope read that does, and the binding of the
 * tenant by the ORM and the tenant policy. The red state shows both halves:
 * the runtime role, bound to the tenant and the writer, reads the document
 * and the tag of a scope the writer does not see, and bound to the other
 * tenant the document and the tag of that tenant that name the scope read;
 * and the document of the other scope, moved into the scope read for one
 * call, comes into the page and into the count, and is moved back. And
 * {@code tags/all}, which a single foreign token on a document would turn to
 * false, reads a tag of another tenant on a document of the scope read as
 * absent: the same tag, moved into the tenant of the call for one call,
 * leaves the document out, and is moved back.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
class QueryGuardIT {

    private static final String SCOPE = "guard-query";
    private static final String TAG = "guard:query";
    private static final String FILTER = "tags/any(t: t eq '" + TAG + "')";

    @Test
    void a_filter_over_every_folder_takes_no_document_and_no_tag_of_another_scope_or_tenant_and_counts_none() {
        String scopeId = DatabaseResource.scope(SCOPE);
        seeded(TENANT, scopeId, "guard-query-own");
        seeded(TENANT, PRIVATE_ID, "guard-query-private");
        seeded(OTHER_TENANT, scopeId, "guard-query-tenant");
        try {
            assertThat(DatabaseResource.asRuntime(TENANT, WRITER, "SELECT count(*) FROM tag_attachment a JOIN "
                + "document d ON d.id = a.document_id WHERE d.scope_id = '" + PRIVATE_ID + "' AND a.token = '" + TAG
                + "'")).as("RED STATE: the runtime role, bound to the tenant and the writer, reads the tagged "
                + "document of a scope the writer does not see; no policy keeps it out of a read").isEqualTo(1L);
            assertThat(DatabaseResource.asRuntime(OTHER_TENANT, OTHER_MEMBER, "SELECT count(*) FROM tag_attachment a "
                + "JOIN document d ON d.id = a.document_id WHERE d.scope_id = '" + scopeId + "' AND a.token = '"
                + TAG + "'")).as("RED STATE: and bound to the other tenant, the tagged document of that tenant that "
                + "names the scope read; the binding of the tenant alone keeps it out").isEqualTo(1L);

            JsonPath kept = page();
            assertThat(slugs(kept)).as("the scope read gives its own document alone").containsExactly(
                "guard-query-own");
            assertThat(kept.getLong("count")).as("and counts it alone").isEqualTo(1L);

            move(PRIVATE_ID, scopeId);
            try {
                JsonPath leaked = page();
                assertThat(slugs(leaked)).as("RED STATE: the same document in the scope read comes into the page: "
                    + leaked.prettify()).containsExactly("guard-query-own", "guard-query-private");
                assertThat(leaked.getLong("count")).as("RED STATE: and into the count").isEqualTo(2L);
            } finally {
                move(scopeId, PRIVATE_ID);
            }
            JsonPath back = page();
            assertThat(slugs(back)).as("moved back, the page holds its own document again")
                .containsExactly("guard-query-own");
            assertThat(back.getLong("count")).isEqualTo(1L);
        } finally {
            DatabaseResource.execute("DELETE FROM documents.document WHERE slug IN ('guard-query-private', "
                + "'guard-query-tenant')");
        }
    }

    @Test
    void a_tag_of_another_tenant_on_the_document_changes_no_result_of_all() {
        String scopeId = DatabaseResource.scope("guard-query-all");
        seeded(TENANT, scopeId, "guard-query-all");
        DatabaseResource.execute("INSERT INTO documents.tag_attachment (id, tenant_id, scope_id, document_id, "
            + "section_id, token, created_at) SELECT gen_random_uuid(), '" + OTHER_TENANT + "', d.scope_id, d.id, "
            + "NULL, 'guard:foreign', now() FROM documents.document d WHERE d.tenant_id = '" + TENANT
            + "' AND d.scope_id = '" + scopeId + "' AND d.slug = 'guard-query-all' ON CONFLICT DO NOTHING");
        try {
            assertThat(DatabaseResource.asRuntime(OTHER_TENANT, OTHER_MEMBER, "SELECT count(*) FROM tag_attachment "
                + "WHERE scope_id = '" + scopeId + "' AND token = 'guard:foreign'")).as("RED STATE: bound to the "
                + "other tenant, the runtime role reads its tag on the document of the scope read")
                .isEqualTo(1L);
            Response all = given().queryParam("target", "document").queryParam("filter",
                "tags/all(t: t eq '" + TAG + "')").queryParam("count", true).get("/api/guard-query-all/*");
            assertThat(all.statusCode()).as(all.asString()).isEqualTo(200);
            assertThat(slugs(all.jsonPath())).as("the tag of the other tenant changes nothing")
                .containsExactly("guard-query-all");
            assertThat(all.jsonPath().getLong("count")).isEqualTo(1L);
            Response any = given().queryParam("target", "document").queryParam("filter",
                "tags/any(t: t eq 'guard:foreign')").get("/api/guard-query-all/*");
            assertThat(slugs(any.jsonPath())).as("nor is it found by any").isEmpty();

            DatabaseResource.execute("UPDATE documents.tag_attachment SET tenant_id = '" + TENANT
                + "' WHERE token = 'guard:foreign'");
            try {
                Response leaked = given().queryParam("target", "document").queryParam("filter",
                    "tags/all(t: t eq '" + TAG + "')").get("/api/guard-query-all/*");
                assertThat(slugs(leaked.jsonPath())).as("RED STATE: the same tag in the tenant of the call leaves "
                    + "the document out of all: " + leaked.asString()).isEmpty();
            } finally {
                DatabaseResource.execute("UPDATE documents.tag_attachment SET tenant_id = '" + OTHER_TENANT
                    + "' WHERE token = 'guard:foreign'");
            }
            Response back = given().queryParam("target", "document").queryParam("filter",
                "tags/all(t: t eq '" + TAG + "')").get("/api/guard-query-all/*");
            assertThat(slugs(back.jsonPath())).as("moved back, all names the document again")
                .containsExactly("guard-query-all");
        } finally {
            DatabaseResource.execute("DELETE FROM documents.tag_attachment WHERE token = 'guard:foreign'");
        }
    }

    /**
     * Lays down, past every policy, the live document {@code slug} in the
     * scope {@code scopeId} of {@code tenant}, tagged {@value #TAG}.
     */
    private static void seeded(String tenant, String scopeId, String slug) {
        DatabaseResource.execute("INSERT INTO documents.document (id, tenant_id, scope_id, folder, slug, title, "
            + "purpose, language, existence, version, conflict_token, created_at, updated_at) VALUES "
            + "(gen_random_uuid(), '" + tenant + "', '" + scopeId + "', 'default', '" + slug + "', 't', 'p', 'en', "
            + "'live', 1, now(), now(), now()) ON CONFLICT DO NOTHING",
            "INSERT INTO documents.tag_attachment (id, tenant_id, scope_id, document_id, section_id, token, "
                + "created_at) SELECT gen_random_uuid(), d.tenant_id, d.scope_id, d.id, NULL, '" + TAG + "', now() "
                + "FROM documents.document d WHERE d.tenant_id = '" + tenant + "' AND d.scope_id = '" + scopeId
                + "' AND d.slug = '" + slug + "' ON CONFLICT DO NOTHING");
    }

    /**
     * Moves the document of the other scope and its tag from the scope
     * {@code from} to {@code to}: the tag is taken off, the document moved and
     * the tag laid down again in its new scope, as the foreign key of the tag
     * on the document and its scope asks.
     */
    private static void move(String from, String to) {
        DatabaseResource.execute("DELETE FROM documents.tag_attachment WHERE scope_id = '" + from + "' AND token = '"
            + TAG + "' AND document_id IN (SELECT id FROM documents.document WHERE slug = 'guard-query-private')",
            "UPDATE documents.document SET scope_id = '" + to + "' WHERE scope_id = '" + from
                + "' AND slug = 'guard-query-private'");
        seeded(TENANT, to, "guard-query-private");
    }

    private static JsonPath page() {
        Response answer = given().queryParam("target", "document").queryParam("filter", FILTER)
            .queryParam("count", true).get("/api/" + SCOPE + "/*");
        assertThat(answer.statusCode()).as(answer.asString()).isEqualTo(200);
        return answer.jsonPath();
    }

    private static List<String> slugs(JsonPath page) {
        List<String> addresses = page.getList("objects.address");
        return addresses.stream().map(address -> address.substring(address.lastIndexOf('/') + 1)).toList();
    }
}
