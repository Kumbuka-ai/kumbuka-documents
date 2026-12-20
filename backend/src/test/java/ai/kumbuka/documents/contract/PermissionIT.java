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

import java.util.HashMap;
import java.util.Map;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The permission before the object rule (C8.7, REA-0001 S2 and S9): the
 * permissions come from the system roles of the token (platform.SystemRoles),
 * the scopes from the platform's read contract. A caller with the role that
 * writes is refused by the lock and the retirement of a scope with
 * {@code SCOPE_LOCKED}, on create and on edit. A caller who holds
 * {@code documents-reader} alone reads and lists, and a create and an edit it
 * attempts in a scope it sees are refused with {@code SCOPE_READ_ONLY} -- in a
 * locked scope too, since the permission is decided before the lock -- except
 * an edit of an absent document, which answers {@code NOT_FOUND}: the target is
 * resolved before the permission. A caller
 * who is a member of the tenant, and so in the view, but holds no role of this
 * service, holds no permission of it in any scope and is answered
 * {@code NOT_FOUND} on every call (C8.7, REQ-0017), never {@code SCOPE_LOCKED}.
 * The same holds for write and remove of a section (REA-0001 S9): the reader
 * reads a section and is refused a write and a remove of a target that stands
 * with {@code SCOPE_READ_ONLY}, also where an object rule would refuse it
 * otherwise -- a locked scope, a section in a document in the trash -- since
 * the permission is decided before every rule of the object. The target itself
 * is resolved before the permission: a write to an absent document and a
 * remove of an absent section of a document that stands answer the reader
 * {@code NOT_FOUND}.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
class PermissionIT {

    private static final String SEEDED = "permission-seeded";
    private static final String TOKEN = "2026-12-14T06:00:00Z";
    private static final String SECTION = "intro";
    private static final String TRASHED = "permission-trashed";

    @BeforeAll
    static void layDownADocument() {
        seed(DatabaseResource.VISIBLE_ID, TRASHED);
        for (String scope : new String[] {DatabaseResource.VISIBLE_ID, DatabaseResource.LOCKED_ID,
                DatabaseResource.ARCHIVED_ID}) {
            seed(scope, SEEDED);
        }
    }

    /** A document {@code slug} with one section in the scope {@code scope}, laid down once. */
    private static void seed(String scope, String slug) {
        DatabaseResource.execute("INSERT INTO documents.document (id, tenant_id, scope_id, folder, slug, title, "
            + "purpose, language, existence, version, conflict_token, created_at, updated_at) SELECT "
            + "gen_random_uuid(), '" + DatabaseResource.TENANT + "', '" + scope + "', 'default', '" + slug
            + "', 't', 'p', 'en', 'live', 1, '" + TOKEN + "', '" + TOKEN + "', '" + TOKEN + "' WHERE NOT EXISTS "
            + "(SELECT 1 FROM documents.document WHERE scope_id = '" + scope + "' AND slug = '" + slug + "')");
        DatabaseResource.execute("INSERT INTO documents.section (id, tenant_id, scope_id, document_id, slug, "
            + "ordinal, title, body, language_effective, availability, protected, existence, version, "
            + "conflict_token, created_at, updated_at) SELECT gen_random_uuid(), d.tenant_id, d.scope_id, d.id, '"
            + SECTION + "', 1, 't', 'b', 'en', 'active', false, 'live', 1, '" + TOKEN + "', '" + TOKEN + "', '"
            + TOKEN + "' FROM documents.document d WHERE d.scope_id = '" + scope + "' AND d.slug = '" + slug
            + "' AND NOT EXISTS (SELECT 1 FROM documents.section s WHERE s.document_id = d.id)");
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
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    void the_role_that_writes_is_refused_a_write_and_a_remove_of_a_section_by_a_locked_and_a_retired_scope() {
        for (String scope : new String[] {DatabaseResource.LOCKED, DatabaseResource.ARCHIVED}) {
            for (Response refused : new Response[] {write(scope, SEEDED), remove(scope, SEEDED)}) {
                assertThat(refused.statusCode()).as(scope + ": " + refused.asString()).isEqualTo(409);
                assertThat(refused.jsonPath().getString("reason")).isEqualTo("SCOPE_LOCKED");
            }
        }
        Response tool = SectionCalls.mcp("documents_write", Map.of("address", "documents://"
            + DatabaseResource.LOCKED + "/default/" + SEEDED + "/" + SECTION, "conflict_token", TOKEN, "fields",
            Map.of("title", "changed")));
        assertThat(tool.jsonPath().getString("result.structuredContent.reason")).isEqualTo("SCOPE_LOCKED");
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.READER,
        augmentors = CallerPermissions.class)
    void the_reader_reads_a_section_and_is_refused_its_write_and_remove_before_every_object_rule() {
        Response read = given().queryParam("include", "body").get("/api/" + DatabaseResource.VISIBLE + "/default/"
            + SEEDED + "/" + SECTION);
        assertThat(read.statusCode()).as("the reader reads the section: " + read.asString()).isEqualTo(200);
        for (String scope : new String[] {DatabaseResource.VISIBLE, DatabaseResource.LOCKED}) {
            for (Response refused : new Response[] {write(scope, SEEDED), remove(scope, SEEDED)}) {
                assertThat(refused.statusCode()).as(scope + ": " + refused.asString()).isEqualTo(403);
                assertThat(refused.jsonPath().getString("reason")).isEqualTo("SCOPE_READ_ONLY");
            }
        }
        Response free = given().contentType("application/json").body("{\"fields\":{\"title\":\"t\",\"body\":\"b\"}}")
            .put("/api/" + DatabaseResource.VISIBLE + "/default/" + SEEDED + "/permission-free");
        assertThat(free.statusCode()).as("a free address: " + free.asString()).isEqualTo(403);
        assertThat(free.jsonPath().getString("reason")).isEqualTo("SCOPE_READ_ONLY");
        for (String tool : new String[] {"documents_write", "documents_remove"}) {
            Map<String, Object> arguments = new HashMap<>(Map.of("address",
                "documents://" + DatabaseResource.VISIBLE + "/default/" + SEEDED + "/" + SECTION, "conflict_token",
                TOKEN));
            if (tool.equals("documents_write")) {
                arguments.put("fields", Map.of("title", "changed"));
            }
            Response refused = SectionCalls.mcp(tool, arguments);
            assertThat(refused.jsonPath().getString("result.structuredContent.reason")).as(tool + ": "
                + refused.asString()).isEqualTo("SCOPE_READ_ONLY");
        }
        for (Response absent : new Response[] {write(DatabaseResource.VISIBLE, "permission-absent"),
                given().header("If-Match", "\"" + TOKEN + "\"").post("/api/" + DatabaseResource.VISIBLE + "/default/"
                    + SEEDED + "/permission-absent:remove")}) {
            assertThat(absent.statusCode()).as("an absent target is resolved before the permission: "
                + absent.asString()).isEqualTo(404);
            assertThat(absent.jsonPath().getString("reason")).isEqualTo("NOT_FOUND");
        }
        for (String address : new String[] {"/permission-absent/" + SECTION, "/" + SEEDED + "/permission-absent"}) {
            String tool = address.startsWith("/permission-absent") ? "documents_write" : "documents_remove";
            Map<String, Object> arguments = new HashMap<>(Map.of("address", "documents://" + DatabaseResource.VISIBLE
                + "/default" + address, "conflict_token", TOKEN));
            if (tool.equals("documents_write")) {
                arguments.put("fields", Map.of("title", "changed"));
            }
            Response absent = SectionCalls.mcp(tool, arguments);
            assertThat(absent.jsonPath().getString("result.structuredContent.reason")).as(tool
                + " of an absent target: " + absent.asString()).isEqualTo("NOT_FOUND");
        }
        DatabaseResource.execute("UPDATE documents.document SET existence = 'trashed' WHERE slug = '" + TRASHED
            + "'");
        for (Response refused : new Response[] {write(DatabaseResource.VISIBLE, TRASHED),
                remove(DatabaseResource.VISIBLE, TRASHED)}) {
            assertThat(refused.statusCode()).as("the trash is an object rule, decided after the permission: "
                + refused.asString()).isEqualTo(403);
            assertThat(refused.jsonPath().getString("reason")).isEqualTo("SCOPE_READ_ONLY");
        }
        assertThat(DatabaseResource.asRuntime(DatabaseResource.TENANT, DatabaseResource.WRITER,
            "SELECT count(*) FROM section s JOIN document d ON d.id = s.document_id WHERE d.slug IN ('" + SEEDED
                + "', '" + TRASHED + "') AND (s.slug = 'permission-free' OR s.version > 1)"))
            .as("the reader laid down and changed no section").isEqualTo(0);
        assertThat(DatabaseResource.asRuntime(DatabaseResource.TENANT, DatabaseResource.WRITER,
            "SELECT count(*) FROM section s JOIN document d ON d.id = s.document_id WHERE d.slug IN ('" + SEEDED
                + "', '" + TRASHED + "') AND d.scope_id = '" + DatabaseResource.VISIBLE_ID + "'"))
            .as("the reader removed no section").isEqualTo(2);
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
        assertThat(write(DatabaseResource.VISIBLE, SEEDED).statusCode()).as("a write without a permission")
            .isEqualTo(404);
        assertThat(remove(DatabaseResource.VISIBLE, SEEDED).statusCode()).as("a remove without a permission")
            .isEqualTo(404);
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

    private static Response write(String scope, String document) {
        return given().contentType("application/json").header("If-Match", "\"" + TOKEN + "\"")
            .body("{\"fields\":{\"title\":\"changed\"}}")
            .put("/api/" + scope + "/default/" + document + "/" + SECTION);
    }

    private static Response remove(String scope, String document) {
        return given().header("If-Match", "\"" + TOKEN + "\"")
            .post("/api/" + scope + "/default/" + document + "/" + SECTION + ":remove");
    }

    private static Response read() {
        return given().queryParam("include", "meta").get("/api/" + DatabaseResource.VISIBLE + "/default/" + SEEDED);
    }
}
