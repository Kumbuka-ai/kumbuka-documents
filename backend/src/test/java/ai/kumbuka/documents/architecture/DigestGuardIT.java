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
import java.util.Map;

import static ai.kumbuka.documents.DatabaseResource.PRIVATE_ID;
import static ai.kumbuka.documents.DatabaseResource.TENANT;
import static ai.kumbuka.documents.DatabaseResource.WRITER;
import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The guards of the catalogue of a scope ({@code digest}, REA-0001 S8), each
 * observed red on every build. Neither the documents, nor the count of the
 * rest, nor the settings row of a folder of another scope come into the
 * answer: the database keeps none of them out of a read of the runtime role
 * -- the tenant policies bind the tenant, and the restrictive policies
 * {@code *_scope_visible} hold for INSERT alone --, so it is the binding of
 * each statement to the scope read that does. The red state shows both
 * halves: the runtime role, bound to the tenant and the writer, reads the
 * rows of a scope the writer does not even see; and the same rows, moved into
 * the scope read for one call, come into the page, the rest and the folders,
 * and are moved back. And the runtime role reads the folder rows through the
 * SELECT grant of V3, revoked for one call.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
class DigestGuardIT {

    private static final String SCOPE = "guard-digest";

    @Test
    void neither_the_documents_nor_the_rest_nor_the_folder_row_of_another_scope_come_into_the_catalogue() {
        String scopeId = DatabaseResource.scope(SCOPE);
        created("guard-own");
        DatabaseResource.execute("INSERT INTO documents.document (id, tenant_id, scope_id, folder, slug, title, "
            + "purpose, language, existence, version, conflict_token, created_at, updated_at) VALUES "
            + "(gen_random_uuid(), '" + TENANT + "', '" + PRIVATE_ID + "', 'default', 'guard-private', 'Private', "
            + "'Of a scope the writer does not see.', 'en', 'live', 1, now(), now(), now())",
            "INSERT INTO documents.folder (id, tenant_id, scope_id, selector, title, purpose, withdrawn, "
                + "conflict_token, created_at, updated_at) VALUES (gen_random_uuid(), '" + TENANT + "', '"
                + PRIVATE_ID + "', 'default', 'Private folder', 'Of a scope the writer does not see.', false, "
                + "now(), now(), now())");
        try {
            assertThat(DatabaseResource.asRuntime(TENANT, WRITER, "SELECT count(*) FROM document WHERE scope_id = '"
                + PRIVATE_ID + "' AND slug = 'guard-private'")).as("RED STATE: the runtime role, bound to the "
                + "tenant and the writer, reads the document of a scope the writer does not see").isEqualTo(1L);
            assertThat(DatabaseResource.asRuntime(TENANT, WRITER, "SELECT count(*) FROM folder WHERE scope_id = '"
                + PRIVATE_ID + "'")).as("RED STATE: and its folder row; no policy keeps either out of a read")
                .isEqualTo(1L);

            JsonPath kept = digest();
            assertThat(slugs(kept)).as("the catalogue of the scope read holds its own document alone")
                .containsExactly("guard-own");
            assertThat(kept.getLong("remaining")).isZero();
            assertThat(kept.getList("folders")).containsExactly(Map.of("folder", "default", "withdrawn", false));
            Response counted = given().contentType("application/json").body("{\"page_size\":1}")
                .post("/api/" + SCOPE + ":digest");
            assertThat(counted.jsonPath().getLong("remaining")).as("nor does the rest count another scope's")
                .isZero();

            move(PRIVATE_ID, scopeId);
            try {
                JsonPath leaked = digest();
                assertThat(slugs(leaked)).as("RED STATE: the same document in the scope read comes into the page: "
                    + leaked.prettify()).containsExactly("guard-own", "guard-private");
                Response first = given().contentType("application/json").body("{\"page_size\":1}")
                    .post("/api/" + SCOPE + ":digest");
                assertThat(first.jsonPath().getLong("remaining")).as("RED STATE: and into the rest: "
                    + first.asString()).isEqualTo(1L);
                assertThat(leaked.getString("folders[0].title")).as("RED STATE: and its folder row into the "
                    + "folders").isEqualTo("Private folder");
            } finally {
                move(scopeId, PRIVATE_ID);
            }
            JsonPath back = digest();
            assertThat(slugs(back)).as("moved back, the catalogue holds its own document again")
                .containsExactly("guard-own");
            assertThat(back.getList("folders")).containsExactly(Map.of("folder", "default", "withdrawn", false));
        } finally {
            DatabaseResource.execute("DELETE FROM documents.document WHERE scope_id = '" + PRIVATE_ID
                + "' AND slug = 'guard-private'", "DELETE FROM documents.folder WHERE scope_id = '" + PRIVATE_ID
                + "' AND selector = 'default'");
        }
    }

    @Test
    void the_runtime_role_reads_the_folder_rows_through_the_select_grant_on_the_folders() {
        DatabaseResource.scope(SCOPE);
        DatabaseResource.execute("REVOKE SELECT ON documents.folder FROM " + DatabaseResource.RUNTIME);
        try {
            Response refused = given().post("/api/" + SCOPE + ":digest");
            assertThat(refused.statusCode()).as("RED STATE: without the SELECT grant on the folders the first page "
                + "reads no folder row: " + refused.asString()).isEqualTo(500);
            assertThat(refused.jsonPath().getString("reason")).isEqualTo("UNEXPECTED_FAILURE");
        } finally {
            DatabaseResource.execute("GRANT SELECT ON documents.folder TO " + DatabaseResource.RUNTIME);
        }
        Response read = given().post("/api/" + SCOPE + ":digest");
        assertThat(read.statusCode()).as("the grant back, the same digest answers: " + read.asString())
            .isEqualTo(200);
    }

    /** Moves the seeded document and the folder row default from the scope {@code from} to {@code to}. */
    private static void move(String from, String to) {
        DatabaseResource.execute("UPDATE documents.document SET scope_id = '" + to + "' WHERE scope_id = '" + from
            + "' AND slug = 'guard-private'", "UPDATE documents.folder SET scope_id = '" + to + "' WHERE scope_id = '"
            + from + "' AND selector = 'default'");
    }

    private static JsonPath digest() {
        Response answer = given().post("/api/" + SCOPE + ":digest");
        assertThat(answer.statusCode()).as(answer.asString()).isEqualTo(200);
        return answer.jsonPath();
    }

    private static List<String> slugs(JsonPath page) {
        List<String> addresses = page.getList("documents.address");
        return addresses.stream().map(address -> address.substring(address.lastIndexOf('/') + 1)).toList();
    }

    private static void created(String slug) {
        Response created = given().contentType("application/json").body("{\"slug\":\"" + slug + "\",\"fields\":"
            + "{\"title\":\"t\",\"purpose\":\"p\",\"language\":\"en\"}}").post("/api/" + SCOPE + "/default");
        assertThat(created.statusCode()).as(created.asString()).isIn(201, 409);
    }
}
