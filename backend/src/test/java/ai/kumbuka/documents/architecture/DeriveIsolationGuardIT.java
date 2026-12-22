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

import java.util.Map;
import java.util.UUID;

import static ai.kumbuka.documents.DatabaseResource.OTHER_MEMBER;
import static ai.kumbuka.documents.DatabaseResource.OTHER_TENANT;
import static ai.kumbuka.documents.DatabaseResource.PRIVATE;
import static ai.kumbuka.documents.DatabaseResource.PRIVATE_ID;
import static ai.kumbuka.documents.DatabaseResource.TENANT;
import static ai.kumbuka.documents.DatabaseResource.VISIBLE;
import static ai.kumbuka.documents.DatabaseResource.VISIBLE_ID;
import static ai.kumbuka.documents.DatabaseResource.WRITER;
import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The guards that {@code derive} neither writes nor shows a machine field of
 * an object of another scope or of another tenant (REA-0001 S2, S3; C19.4),
 * each observed red on every build (C22.4). A field reaches the read of an
 * object only by the owner it hangs on, and the database keeps the owner in
 * the scope of the field (the composite keys of V6) and the field in its
 * tenant (the forced tenant policy of V6, and the tenant filter of the ORM
 * beside it): the protection is taken away for the one reading, the field of
 * the other scope or tenant then shows, and the protection is put back. A
 * derive in the scope it addresses leaves the field of the other scope or
 * tenant as it stands, and a derive on an address of a scope the caller does
 * not see answers {@code NOT_FOUND} and writes nothing.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
class DeriveIsolationGuardIT {

    private static final String FOLDER = "/api/" + VISIBLE + "/default";
    private static final String TABLE = "documents.machine_field";
    private static final String KEY = "fk_machine_field_document_scope";
    private static final String TIME = "'2026-12-22T06:00:00Z'";

    @Test
    void derive_neither_writes_nor_shows_a_field_of_an_object_of_another_scope() {
        String own = created("guard-derive-scope");
        String foreign = seeded(PRIVATE_ID, "guard-derive-scope");
        DatabaseResource.execute(field(TENANT, PRIVATE_ID, foreign, "summary", "\"foreign\"", "guard-foreign"));
        String standing = foreignRows(TENANT, WRITER);

        assertThat(derive(VISIBLE, "guard-derive-scope").statusCode()).isEqualTo(200);
        assertThat(read("guard-derive-scope").getString("fields.derived.summary.value")).isEqualTo("own");
        Response unseen = derive(PRIVATE, "guard-derive-scope");
        assertThat(unseen.statusCode()).as("the scope of another member: " + unseen.asString()).isEqualTo(404);
        assertThat(foreignRows(TENANT, WRITER)).as("the field of the other scope stands as it stood")
            .isEqualTo(standing);

        String planted = field(TENANT, PRIVATE_ID, own, "tag_suggestions", "[\"guard-planted\"]", "guard-planted");
        DatabaseResource.asMigrator("ALTER TABLE " + TABLE + " DROP CONSTRAINT " + KEY);
        try {
            DatabaseResource.execute(planted);
            assertThat(read("guard-derive-scope").getList("fields.derived.tag_suggestions.value"))
                .as("RED STATE: without the composite key " + KEY + ", a field of another scope hangs on the document "
                    + "and its read shows it").containsExactly("guard-planted");
        } finally {
            DatabaseResource.execute("DELETE FROM " + TABLE + " WHERE written_by = 'guard-planted'");
            DatabaseResource.asMigrator("ALTER TABLE " + TABLE + " ADD CONSTRAINT " + KEY + " FOREIGN KEY "
                + "(document_id, scope_id) REFERENCES documents.document (id, scope_id) ON DELETE CASCADE");
        }
        assertThatThrownBy(() -> DatabaseResource.execute(planted)).as("the key is back in force")
            .hasMessageContaining(KEY);
        assertThat(read("guard-derive-scope").getMap("fields.derived")).as("the read shows its own field alone")
            .containsOnlyKeys("summary");
    }

    @Test
    void derive_neither_writes_nor_shows_a_field_of_another_tenant() {
        String own = created("guard-derive-tenant");
        DatabaseResource.execute(field(OTHER_TENANT, VISIBLE_ID, own, "tag_suggestions", "[\"guard-other\"]",
            "guard-other-tenant"));
        String count = "SELECT count(*) FROM machine_field WHERE written_by = 'guard-other-tenant'";
        try {
            isolatedFromTheOtherTenant(count);
        } finally {
            DatabaseResource.execute("DELETE FROM " + TABLE + " WHERE written_by = 'guard-other-tenant'");
        }
    }

    /** The guard of the tenant, on the field of the other tenant {@code count} counts, planted on the document. */
    private static void isolatedFromTheOtherTenant(String count) {
        String standing = foreignRows(OTHER_TENANT, OTHER_MEMBER);
        assertThat(DatabaseResource.asRuntime(OTHER_TENANT, OTHER_MEMBER, count))
            .as("the field of the other tenant stands, in its own session").isEqualTo(1);

        assertThat(read("guard-derive-tenant").getMap("fields")).as("the read shows no field of another tenant")
            .doesNotContainKey("derived");
        assertThat(derive(VISIBLE, "guard-derive-tenant").statusCode()).isEqualTo(200);
        assertThat(read("guard-derive-tenant").getMap("fields.derived")).containsOnlyKeys("summary");
        assertThat(foreignRows(OTHER_TENANT, OTHER_MEMBER)).as("the field of the other tenant stands as it stood")
            .isEqualTo(standing);
        assertThat(DatabaseResource.asRuntime(TENANT, WRITER, count))
            .as("a session of the bound tenant reads no field of the other").isZero();

        DatabaseResource.asMigrator("ALTER TABLE " + TABLE + " DISABLE ROW LEVEL SECURITY");
        try {
            assertThat(DatabaseResource.asRuntime(TENANT, WRITER, count))
                .as("RED STATE: without row level security on machine_field, a session of the bound tenant reads the "
                    + "field of the other tenant that hangs on its document").isEqualTo(1);
            assertThat(read("guard-derive-tenant").getMap("fields.derived"))
                .as("the tenant filter of the ORM still keeps it out of the read").containsOnlyKeys("summary");
        } finally {
            DatabaseResource.asMigrator("ALTER TABLE " + TABLE + " ENABLE ROW LEVEL SECURITY");
        }
        assertThat(DatabaseResource.asRuntime(TENANT, WRITER, count)).as("the policy is back in force").isZero();
    }

    /** Lays down the document {@code slug} in the folder default of the visible scope; its identity. */
    private static String created(String slug) {
        Response created = given().contentType("application/json").body("{\"slug\":\"" + slug + "\",\"fields\":"
            + "{\"title\":\"t\",\"purpose\":\"p\",\"language\":\"en\"}}").post(FOLDER);
        assertThat(created.statusCode()).as(created.asString()).isEqualTo(201);
        return DatabaseResource.textAsRuntime(TENANT, WRITER, "SELECT id::text FROM document WHERE slug = '" + slug
            + "' AND scope_id = '" + VISIBLE_ID + "'");
    }

    /** Lays down, past every policy, the document {@code slug} in the scope {@code scopeId}; its identity. */
    private static String seeded(String scopeId, String slug) {
        String id = UUID.randomUUID().toString();
        DatabaseResource.execute("INSERT INTO documents.document (id, tenant_id, scope_id, folder, slug, title, "
            + "purpose, language, existence, version, conflict_token, created_at, updated_at) VALUES ('" + id + "', '"
            + TENANT + "', '" + scopeId + "', 'default', '" + slug + "', 't', 'p', 'en', 'live', 1, " + TIME + ", "
            + TIME + ", " + TIME + ")");
        return id;
    }

    /** A machine field {@code name} on the document {@code document}, written by {@code writer}. */
    private static String field(String tenant, String scopeId, String document, String name, String json,
                                String writer) {
        return "INSERT INTO " + TABLE + " (id, tenant_id, scope_id, document_id, section_id, name, value, written_by, "
            + "model, node, witnessed, input_version, written_at) VALUES (gen_random_uuid(), '" + tenant + "', '"
            + scopeId + "', '" + document + "', NULL, '" + name + "', '" + json + "', '" + writer + "', "
            + "'guard-model', NULL, false, 1, " + TIME + ")";
    }

    /** The fields written by a guard writer of this class, as a session of {@code tenant} reads them. */
    private static String foreignRows(String tenant, String subject) {
        return DatabaseResource.textAsRuntime(tenant, subject, "SELECT count(*) || ':' || coalesce(string_agg(id || "
            + "'/' || value::text || '/' || model || '/' || written_at::text, ',' ORDER BY id), '') FROM machine_field "
            + "WHERE written_by IN ('guard-foreign', 'guard-other-tenant')");
    }

    private static Response derive(String scope, String slug) {
        return given().contentType("application/json")
            .body(Map.of("fields", Map.of("summary", "own"), "model", "guard-model", "input_version", 1))
            .post("/api/" + scope + "/default/" + slug + ":derive");
    }

    private static JsonPath read(String slug) {
        Response read = given().queryParam("include", "meta").get(FOLDER + "/" + slug);
        assertThat(read.statusCode()).as(read.asString()).isEqualTo(200);
        return read.jsonPath();
    }
}
