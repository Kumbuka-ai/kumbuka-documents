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
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import io.restassured.response.Response;
import org.junit.jupiter.api.Test;

import static ai.kumbuka.documents.DatabaseResource.PRIVATE_ID;
import static ai.kumbuka.documents.DatabaseResource.TENANT;
import static ai.kumbuka.documents.DatabaseResource.WRITER;
import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The guard of the separation of the folder rows between the scopes of a
 * tenant (REA-0002 S1), observed red on every build. The database keeps the
 * row of a folder of another scope out of no read of the runtime role: the
 * tenant policy binds the tenant, and the restrictive policies
 * {@code folder_scope_visible} and {@code folder_scope_visible_update} hold for
 * INSERT and UPDATE alone. So it is the binding of each statement of
 * {@code repository.FolderRepository} to the scope read that keeps the folder
 * of a scope the writer does not see out of the read of a folder, out of a
 * withdrawal, out of the create of a document and out of the catalogue of the
 * scope read. The red state shows both halves: the runtime role, bound to the
 * tenant and the writer, reads the row of a scope the writer does not even see
 * (a change of it the policy for UPDATE refuses); and the same row, moved into
 * the scope read, comes into every one of those calls, and is moved back.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
@OidcSecurity(claims = @Claim(key = "azp", value = WithoutRealm.CONSOLE))
class FolderSeparationGuardIT {

    private static final String SCOPE = "guard-folders";
    private static final String TOKEN = "2026-12-24T06:00:00Z";

    @Test
    void the_folder_of_a_scope_not_read_comes_into_no_call_on_the_scope_read() {
        String scopeId = DatabaseResource.scope(SCOPE);
        DatabaseResource.execute("INSERT INTO documents.folder (id, tenant_id, scope_id, selector, title, purpose, "
            + "withdrawn, conflict_token, created_at, updated_at) VALUES (gen_random_uuid(), '" + TENANT + "', '"
            + PRIVATE_ID + "', 'guarded', 'Private folder', 'Of a scope the writer does not see.', false, '" + TOKEN
            + "', '" + TOKEN + "', '" + TOKEN + "')");
        try {
            assertThat(DatabaseResource.asRuntime(TENANT, WRITER, "SELECT count(*) FROM folder WHERE scope_id = '"
                + PRIVATE_ID + "' AND selector = 'guarded'")).as("RED STATE: the runtime role, bound to the tenant "
                + "and the writer, reads the folder row of a scope the writer does not see").isEqualTo(1L);
            assertThat(DatabaseResource.asRuntime(TENANT, WRITER, "UPDATE folder SET withdrawn = true WHERE "
                + "scope_id = '" + PRIVATE_ID + "' AND selector = 'guarded'")).as("a change of it the restrictive "
                + "policy folder_scope_visible_update keeps out (V8), held in schema/FolderGuardIT").isZero();

            kept();

            move(PRIVATE_ID, scopeId);
            try {
                Response leaked = given().get("/api/" + SCOPE + "/admin/folders/guarded");
                assertThat(leaked.statusCode()).as("RED STATE: the same row in the scope read comes into the read "
                    + "of a folder: " + leaked.asString()).isEqualTo(200);
                assertThat(leaked.jsonPath().getString("title")).isEqualTo("Private folder");
                Response digest = given().post("/api/" + SCOPE + ":digest");
                assertThat(digest.jsonPath().getList("folders.folder")).as("RED STATE: and into the catalogue: "
                    + digest.asString()).containsExactly("default", "guarded");
                Response created = documentIn("guarded", "guard-stray");
                assertThat(created.statusCode()).as("RED STATE: and takes a document: " + created.asString())
                    .isEqualTo(201);
            } finally {
                DatabaseResource.execute("DELETE FROM documents.document WHERE scope_id = '" + scopeId
                    + "' AND folder = 'guarded'");
                move(scopeId, PRIVATE_ID);
            }

            kept();
        } finally {
            DatabaseResource.execute("DELETE FROM documents.folder WHERE scope_id = '" + PRIVATE_ID
                + "' AND selector = 'guarded'");
        }
    }

    /** That no call on the scope read reaches the folder of the scope the writer does not see. */
    private static void kept() {
        Response read = given().get("/api/" + SCOPE + "/admin/folders/guarded");
        assertThat(read.statusCode()).as("the folder of another scope is no folder of the scope read: "
            + read.asString()).isEqualTo(404);
        Response withdrawn = given().header("If-Match", "\"" + TOKEN + "\"")
            .post("/api/" + SCOPE + "/admin/guarded:withdraw");
        assertThat(withdrawn.statusCode()).as("nor is it withdrawn there: " + withdrawn.asString()).isEqualTo(404);
        Response created = documentIn("guarded", "guard-stray");
        assertThat(created.jsonPath().getString("reason")).as("nor does it take a document there: "
            + created.asString()).isEqualTo("SELECTOR_UNDECLARED");
        Response digest = given().post("/api/" + SCOPE + ":digest");
        assertThat(digest.jsonPath().getList("folders.folder")).as("nor is it in the catalogue")
            .containsExactly("default");
        assertThat(DatabaseResource.countPastPolicies("SELECT count(*) FROM documents.folder WHERE scope_id = '"
            + PRIVATE_ID + "' AND selector = 'guarded' AND NOT withdrawn")).as("the row stands, open").isEqualTo(1);
    }

    private static Response documentIn(String folder, String slug) {
        return given().contentType("application/json").body("{\"slug\":\"" + slug + "\",\"fields\":{\"title\":"
            + "\"t\",\"purpose\":\"p\",\"language\":\"en\"}}").post("/api/" + SCOPE + "/" + folder);
    }

    /** Moves the seeded folder row from the scope {@code from} to {@code to}. */
    private static void move(String from, String to) {
        DatabaseResource.execute("UPDATE documents.folder SET scope_id = '" + to + "' WHERE scope_id = '" + from
            + "' AND selector = 'guarded'");
    }
}
