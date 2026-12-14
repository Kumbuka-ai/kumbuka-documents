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
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The permission before the object rule (C8.7, REA-0001 S2 and S9): the
 * permissions come from the system roles of the token (platform.SystemRoles),
 * the scopes from the platform's read contract. A caller with the role that
 * writes is refused by the lock and the retirement of a scope with
 * {@code SCOPE_LOCKED}, on create and on edit. A caller who holds
 * {@code documents-reader} alone reads and lists, and every create and edit it
 * attempts in a scope it sees is refused with {@code SCOPE_READ_ONLY} -- in a
 * locked scope too, since the permission is decided before the lock. A caller
 * who is a member of the tenant, and so in the view, but holds no role of this
 * service, holds no permission of it in any scope and is answered
 * {@code NOT_FOUND} on every call (C8.7, REQ-0017), never {@code SCOPE_LOCKED}.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
class PermissionIT {

    private static final String SEEDED = "permission-seeded";
    private static final String TOKEN = "2026-12-14T06:00:00Z";

    @BeforeAll
    static void layDownADocument() {
        for (String scope : new String[] {DatabaseResource.VISIBLE_ID, DatabaseResource.LOCKED_ID,
                DatabaseResource.ARCHIVED_ID}) {
            DatabaseResource.execute("INSERT INTO documents.document (id, tenant_id, scope_id, folder, slug, title, "
                + "purpose, language, existence, version, conflict_token, created_at, updated_at) SELECT "
                + "gen_random_uuid(), '" + DatabaseResource.TENANT + "', '" + scope + "', 'default', '" + SEEDED
                + "', 't', 'p', 'en', 'live', 1, '" + TOKEN + "', '" + TOKEN + "', '" + TOKEN + "' WHERE NOT EXISTS "
                + "(SELECT 1 FROM documents.document WHERE scope_id = '" + scope + "' AND slug = '" + SEEDED + "')");
        }
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    void the_role_that_writes_is_refused_by_a_locked_and_a_retired_scope_with_scope_locked() {
        for (String scope : new String[] {DatabaseResource.LOCKED, DatabaseResource.ARCHIVED}) {
            Response refused = create(scope, "permission-owner");
            assertThat(refused.statusCode()).as(scope + ": " + refused.asString()).isEqualTo(409);
            assertThat(refused.jsonPath().getString("reason")).isEqualTo("SCOPE_LOCKED");
        }
        assertThat(read().statusCode()).as("the same caller reads the document").isEqualTo(200);
        for (String scope : new String[] {DatabaseResource.LOCKED, DatabaseResource.ARCHIVED}) {
            Response refused = edit(scope);
            assertThat(refused.statusCode()).as(scope + ": " + refused.asString()).isEqualTo(409);
            assertThat(refused.jsonPath().getString("reason")).isEqualTo("SCOPE_LOCKED");
        }
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.READER,
        augmentors = CallerPermissions.class)
    void the_reader_reads_and_lists_and_is_refused_every_write_with_scope_read_only_also_in_a_locked_scope() {
        assertThat(read().statusCode()).as("the reader reads").isEqualTo(200);
        Response listed = given().queryParam("target", "document").get("/api/" + DatabaseResource.VISIBLE
            + "/default");
        assertThat(listed.statusCode()).as("the reader lists: " + listed.asString()).isEqualTo(200);
        for (String scope : new String[] {DatabaseResource.VISIBLE, DatabaseResource.LOCKED}) {
            for (Response refused : new Response[] {create(scope, "permission-reader"), edit(scope)}) {
                assertThat(refused.statusCode()).as(scope + ": " + refused.asString()).isEqualTo(403);
                assertThat(refused.jsonPath().getString("reason")).isEqualTo("SCOPE_READ_ONLY");
            }
        }
        Response absent = given().contentType("application/json").header("If-Match", "\"" + TOKEN + "\"")
            .body("{\"fields\":{\"title\":\"t\"}}").patch("/api/" + DatabaseResource.VISIBLE + "/default/absent");
        assertThat(absent.statusCode()).as("an absent document is resolved before the permission: "
            + absent.asString()).isEqualTo(404);
        assertThat(DatabaseResource.asRuntime(DatabaseResource.TENANT, DatabaseResource.WRITER,
            "SELECT count(*) FROM document WHERE slug = 'permission-reader' OR (slug = '" + SEEDED
                + "' AND version > 1)")).as("the reader laid down and changed nothing").isEqualTo(0);
    }

    @Test
    @TestSecurity(user = DatabaseResource.SECOND, roles = DatabaseResource.FOREIGN_ROLE,
        augmentors = CallerPermissions.class)
    void a_member_without_a_role_of_this_service_is_answered_not_found_and_never_scope_locked() {
        for (String scope : new String[] {DatabaseResource.LOCKED, DatabaseResource.ARCHIVED,
                DatabaseResource.VISIBLE}) {
            Response refused = create(scope, "permission-member");
            assertThat(refused.statusCode()).as(scope + ": " + refused.asString()).isEqualTo(404);
            assertThat(refused.jsonPath().getString("reason")).isEqualTo("NOT_FOUND");
        }
        Response read = read();
        assertThat(read.statusCode()).as("a read without the read permission: " + read.asString()).isEqualTo(404);
        assertThat(edit(DatabaseResource.VISIBLE).statusCode()).as("an edit without a permission").isEqualTo(404);
        assertThat(DatabaseResource.asRuntime(DatabaseResource.TENANT, DatabaseResource.SECOND,
            "SELECT count(*) FROM platform.scope_access WHERE slug = '" + DatabaseResource.LOCKED + "'"))
            .as("the member is in the view of the locked scope, so the refusal is the permission's").isEqualTo(1);
    }

    @Test
    @TestSecurity(user = DatabaseResource.SECOND, augmentors = CallerPermissions.class)
    void a_token_without_any_role_reads_and_writes_nothing() {
        assertThat(read().statusCode()).isEqualTo(404);
        assertThat(create(DatabaseResource.VISIBLE, "permission-roleless").statusCode()).isEqualTo(404);
    }

    private static Response create(String scope, String slug) {
        return given().contentType("application/json").body("{\"slug\":\"" + slug + "\",\"fields\":{\"title\":"
            + "\"t\",\"purpose\":\"p\",\"language\":\"en\"}}").post("/api/" + scope + "/default");
    }

    private static Response edit(String scope) {
        return given().contentType("application/json").header("If-Match", "\"" + TOKEN + "\"")
            .body("{\"fields\":{\"title\":\"changed\"}}").patch("/api/" + scope + "/default/" + SEEDED);
    }

    private static Response read() {
        return given().queryParam("include", "meta").get("/api/" + DatabaseResource.VISIBLE + "/default/" + SEEDED);
    }
}
