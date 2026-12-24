/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.architecture;

import ai.kumbuka.documents.DatabaseResource;
import ai.kumbuka.documents.ObjectStoreResource;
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

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;

import static ai.kumbuka.documents.DatabaseResource.OTHER_MEMBER;
import static ai.kumbuka.documents.DatabaseResource.OTHER_TENANT;
import static ai.kumbuka.documents.DatabaseResource.TENANT;
import static ai.kumbuka.documents.DatabaseResource.WRITER;
import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The guard of the separation of the scopes and the tenants in the matching of
 * the attachment store against the reference index (REA-0001 S11), observed
 * red on every build: an object of a scope that a section of another scope of
 * the tenant names, and that a section of another tenant names under the
 * identity of the same scope, is unreferenced in its own scope, listed by the
 * query and erased by an erasure there, whose answers name neither. The
 * database keeps neither foreign reference out of a read of the runtime role
 * by the scope -- the reference index carries no policy on the scope for a
 * read, and the reference of the other tenant is kept out by the binding of
 * the tenant alone --, so the red state first shows that the runtime role
 * reads each, and then that the same reference row, moved into the scope read
 * or into the tenant of the call, makes the object referenced, and, moved
 * into the tenant of the call with its section and its document, refuses its
 * erasure naming that section; each move is taken back. The rows of the other scope and of the other tenant are laid
 * down past every policy, as the superuser.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@WithTestResource(ObjectStoreResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
@OidcSecurity(claims = @Claim(key = "azp", value = WithoutRealm.CONSOLE))
class UnreferencedGuardIT {

    private static final String SCOPE = "guard-unreferenced";
    private static final String OTHER_SCOPE = "guard-unreferenced-other";

    @Test
    void a_reference_of_another_scope_or_another_tenant_makes_no_object_of_the_scope_referenced() {
        String scopeId = DatabaseResource.scope(SCOPE);
        String otherScopeId = DatabaseResource.scope(OTHER_SCOPE);
        byte[] bytes = ("%PDF-1.7\n% guard unreferenced\n").getBytes(StandardCharsets.US_ASCII);
        String digest = sha256(bytes);
        String path = "/attachments/" + SCOPE + "/file/" + digest;
        Response upload = given().contentType("application/pdf").body(bytes).post("/api/" + SCOPE
            + "/admin/attachments");
        assertThat(upload.statusCode()).as(upload.asString()).isEqualTo(201);
        seeded(TENANT, scopeId, "guard-own");
        seeded(TENANT, otherScopeId, "guard-other-scope");
        seeded(OTHER_TENANT, scopeId, "guard-other-tenant");
        referenced(TENANT, otherScopeId, "guard-other-scope", digest);
        referenced(OTHER_TENANT, scopeId, "guard-other-tenant", digest);
        String own = "documents.attachment_reference r WHERE r.sha256 = '" + digest + "'";
        try {
            assertThat(DatabaseResource.asRuntime(TENANT, WRITER, "SELECT count(*) FROM " + own
                + " AND r.scope_id = '" + otherScopeId + "'")).as("RED STATE: the runtime role, bound to the "
                + "tenant, reads the reference of the other scope that names the object; no policy keeps it out "
                + "of a read").isEqualTo(1L);
            assertThat(DatabaseResource.asRuntime(OTHER_TENANT, OTHER_MEMBER, "SELECT count(*) FROM " + own
                + " AND r.scope_id = '" + scopeId + "'")).as("RED STATE: and bound to the other tenant, the "
                + "reference of that tenant under the identity of the scope read; the binding of the tenant "
                + "alone keeps it out").isEqualTo(1L);

            assertThat(listed()).as("the object is unreferenced in its own scope").contains(path);

            move("UPDATE documents.attachment_reference SET scope_id = '" + scopeId + "', section_id = ("
                + section(TENANT, scopeId, "guard-own") + ") WHERE scope_id = '" + otherScopeId + "' AND sha256 = '"
                + digest + "'");
            try {
                assertThat(listed()).as("RED STATE: the same reference, moved into the scope read, makes the "
                    + "object referenced").doesNotContain(path);
                Response refused = given().post("/api/" + SCOPE + "/admin/attachments/file/" + digest + ":erase");
                assertThat(refused.statusCode()).as("RED STATE: and refuses its erasure: " + refused.asString())
                    .isEqualTo(409);
                assertThat(refused.jsonPath().getList("data.addresses"))
                    .containsExactly("documents://" + SCOPE + "/default/guard-own/intro");
            } finally {
                move("UPDATE documents.attachment_reference SET scope_id = '" + otherScopeId + "', section_id = ("
                    + section(TENANT, otherScopeId, "guard-other-scope") + ") WHERE scope_id = '" + scopeId
                    + "' AND tenant_id = '" + TENANT + "' AND sha256 = '" + digest + "'");
            }
            move("UPDATE documents.attachment_reference SET tenant_id = '" + TENANT + "' WHERE tenant_id = '"
                + OTHER_TENANT + "' AND scope_id = '" + scopeId + "' AND sha256 = '" + digest + "'");
            try {
                assertThat(listed()).as("RED STATE: the reference of the other tenant, moved into the tenant of the "
                    + "call, makes the object referenced").doesNotContain(path);
                move("UPDATE documents.document SET tenant_id = '" + TENANT + "' WHERE tenant_id = '" + OTHER_TENANT
                        + "' AND scope_id = '" + scopeId + "' AND slug = 'guard-other-tenant'",
                    "UPDATE documents.section SET tenant_id = '" + TENANT + "' WHERE tenant_id = '" + OTHER_TENANT
                        + "' AND scope_id = '" + scopeId + "'");
                Response refused = given().post("/api/" + SCOPE + "/admin/attachments/file/" + digest + ":erase");
                assertThat(refused.statusCode()).as("RED STATE: with its section and its document moved along, the "
                    + "reference of the other tenant refuses the erasure: " + refused.asString()).isEqualTo(409);
                assertThat(refused.jsonPath().getString("reason")).isEqualTo("ATTACHMENT_REFERENCED");
                assertThat(refused.jsonPath().getList("data.addresses"))
                    .containsExactly("documents://" + SCOPE + "/default/guard-other-tenant/intro");
            } finally {
                move("UPDATE documents.attachment_reference SET tenant_id = '" + OTHER_TENANT + "' WHERE scope_id = '"
                        + scopeId + "' AND sha256 = '" + digest + "' AND section_id IN (SELECT s.id FROM "
                        + "documents.section s JOIN documents.document d ON d.id = s.document_id WHERE d.scope_id = '"
                        + scopeId + "' AND d.slug = 'guard-other-tenant')",
                    "UPDATE documents.section SET tenant_id = '" + OTHER_TENANT + "' WHERE scope_id = '" + scopeId
                        + "' AND document_id IN (SELECT id FROM documents.document WHERE scope_id = '" + scopeId
                        + "' AND slug = 'guard-other-tenant')",
                    "UPDATE documents.document SET tenant_id = '" + OTHER_TENANT + "' WHERE scope_id = '" + scopeId
                        + "' AND slug = 'guard-other-tenant'");
            }
            assertThat(listed()).as("moved back, the object is unreferenced again").contains(path);

            Response erased = given().post("/api/" + SCOPE + "/admin/attachments/file/" + digest + ":erase");
            assertThat(erased.statusCode()).as(erased.asString()).isEqualTo(200);
            assertThat(erased.asString()).doesNotContain(OTHER_SCOPE).doesNotContain("guard-other");
            assertThat(ObjectStoreResource.keys("scope-" + scopeId)).doesNotContain("file/" + digest);
            assertThat(DatabaseResource.asRuntime(TENANT, WRITER, "SELECT count(*) FROM " + own
                + " AND r.scope_id = '" + otherScopeId + "'")).as("the reference of the other scope stands")
                .isEqualTo(1L);
        } finally {
            DatabaseResource.execute("DELETE FROM documents.document WHERE slug IN ('guard-other-scope', "
                + "'guard-other-tenant')");
        }
    }

    /** The paths the query of the unreferenced objects of {@value #SCOPE} lists on one page. */
    private static List<String> listed() {
        Response page = given().queryParam("page_size", 200).get("/api/" + SCOPE + "/admin/attachments:unreferenced");
        assertThat(page.statusCode()).as(page.asString()).isEqualTo(200);
        return page.jsonPath().getList("objects.path");
    }

    /** Runs {@code statements}, which move rows from one scope or tenant to another, past every policy. */
    private static void move(String... statements) {
        DatabaseResource.execute(statements);
    }

    /** The statement that selects the identity of the section intro of the document {@code slug}. */
    private static String section(String tenant, String scopeId, String slug) {
        return "SELECT s.id FROM documents.section s JOIN documents.document d ON d.id = s.document_id WHERE "
            + "d.tenant_id = '" + tenant + "' AND d.scope_id = '" + scopeId + "' AND d.slug = '" + slug + "'";
    }

    /**
     * Lays down, past every policy, the live document {@code slug} in the
     * scope {@code scopeId} of {@code tenant} and its one section
     * {@code intro}, naming nothing.
     */
    private static void seeded(String tenant, String scopeId, String slug) {
        DatabaseResource.execute("INSERT INTO documents.document (id, tenant_id, scope_id, folder, slug, title, "
            + "purpose, language, existence, version, conflict_token, created_at, updated_at) VALUES "
            + "(gen_random_uuid(), '" + tenant + "', '" + scopeId + "', 'default', '" + slug + "', 't', 'p', 'en', "
            + "'live', 1, now(), now(), now()) ON CONFLICT DO NOTHING",
            "INSERT INTO documents.section (id, tenant_id, scope_id, document_id, slug, ordinal, title, body, "
                + "language_effective, availability, protected, existence, version, conflict_token, created_at, "
                + "updated_at) SELECT gen_random_uuid(), d.tenant_id, d.scope_id, d.id, 'intro', 1, 't', 'b', "
                + "'en', 'active', false, 'live', 1, now(), now(), now() FROM documents.document d WHERE "
                + "d.tenant_id = '" + tenant + "' AND d.scope_id = '" + scopeId + "' AND d.slug = '" + slug
                + "' AND NOT EXISTS (SELECT 1 FROM documents.section x WHERE x.document_id = d.id)");
    }

    /** Lays down, past every policy, the reference of the section intro of {@code slug} to the file {@code digest}. */
    private static void referenced(String tenant, String scopeId, String slug, String digest) {
        DatabaseResource.execute("INSERT INTO documents.attachment_reference (id, tenant_id, scope_id, section_id, "
            + "kind, sha256, created_at) SELECT gen_random_uuid(), s.tenant_id, s.scope_id, s.id, 'file', '" + digest
            + "', now() FROM documents.section s WHERE s.id = (" + section(tenant, scopeId, slug) + ")");
    }

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException absent) {
            throw new IllegalStateException("no SHA-256 in this runtime", absent);
        }
    }
}
