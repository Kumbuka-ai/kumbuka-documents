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
import io.restassured.path.json.JsonPath;
import io.restassured.response.Response;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;

import static ai.kumbuka.documents.DatabaseResource.OTHER_ID;
import static ai.kumbuka.documents.DatabaseResource.OTHER_MEMBER;
import static ai.kumbuka.documents.DatabaseResource.OTHER_TENANT;
import static ai.kumbuka.documents.DatabaseResource.TENANT;
import static ai.kumbuka.documents.DatabaseResource.WRITER;
import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The guard of the separation of the values of declared fields between the
 * scopes and the tenants (V10; REA-0002 S3), observed red on every build. Two
 * scopes of the tenant declare the same folder with the same field name, one
 * as a text and one as a number, and hold a document of the same name; a
 * third copy of the three names lies in a scope of another tenant. The values
 * of one scope are neither read nor written through the other, and the check
 * of a write in one scope sees the schema version of its own folder alone.
 * The walls, each observed red: the row level security of the element, which
 * keeps the other tenant's row out of a session of the tenant; and the
 * composite key and the trigger of the applicable schema, which keep a value
 * of one scope off the document of another -- without both, the database lays
 * it down, and the read of the scope, which binds its own scope in its
 * statement, still does not show it.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
@OidcSecurity(claims = @Claim(key = "azp", value = WithoutRealm.CONSOLE))
class FieldValueSeparationGuardIT {

    private static final String A = "guard-values-a";
    private static final String B = "guard-values-b";

    @AfterEach
    void clear() {
        clearOtherTenant();
    }

    @Test
    void the_values_of_one_scope_and_one_tenant_stay_out_of_every_other() {
        String scopeA = DatabaseResource.scope(A);
        String scopeB = DatabaseResource.scope(B);
        declare(A, "{\"note\":{\"type\":\"text\"}}");
        declare(B, "{\"note\":{\"type\":\"number\"}}");
        seedOtherTenant();

        Response inA = create(A, "{\"note\":\"of scope a\"}");
        assertThat(inA.statusCode()).as(inA.asString()).isEqualTo(201);
        Response textInB = create(B, "{\"note\":\"of scope a\"}");
        assertThat(textInB.jsonPath().getString("reason"))
            .as("the check in B sees the version of B, whose note is a number: " + textInB.asString())
            .isEqualTo("ARGUMENT_INVALID");
        Response inB = create(B, "{\"note\":2}");
        assertThat(inB.statusCode()).as(inB.asString()).isEqualTo(201);

        Response edited = given().contentType("application/json").header("If-Match", "\""
            + inA.jsonPath().getString("conflict_token") + "\"").body("{\"values\":{\"note\":\"changed in a\"}}")
            .patch("/api/" + A + "/reports/q4");
        assertThat(edited.statusCode()).as(edited.asString()).isEqualTo(200);
        assertThat(read(A).getString("fields.values.note")).isEqualTo("changed in a");
        assertThat(read(B).getInt("fields.values.note")).as("the edit in A wrote nothing in B").isEqualTo(2);
        assertThat(read(A).getString("fields.values.note")).as("nor does A read the other tenant's value")
            .doesNotContain("other tenant");

        String elements = "SELECT count(*) FROM field_value_item WHERE tenant_id = '" + OTHER_TENANT + "'";
        assertThat(DatabaseResource.asRuntime(OTHER_TENANT, OTHER_MEMBER, elements))
            .as("the element of the other tenant stands, in its own session").isEqualTo(1);
        assertThat(DatabaseResource.asRuntime(TENANT, WRITER, elements)).as("a session of the tenant reads none")
            .isZero();
        DatabaseResource.asMigrator("ALTER TABLE documents.field_value_item DISABLE ROW LEVEL SECURITY");
        try {
            assertThat(DatabaseResource.asRuntime(TENANT, WRITER, elements))
                .as("RED STATE: without row level security a session of the tenant reads the element of the other "
                    + "tenant").isEqualTo(1);
        } finally {
            DatabaseResource.asMigrator("ALTER TABLE documents.field_value_item ENABLE ROW LEVEL SECURITY");
        }
        assertThat(DatabaseResource.asRuntime(TENANT, WRITER, elements)).as("the policy is back in force").isZero();

        String documentA = "(SELECT id FROM documents.document WHERE scope_id = '" + scopeA + "' AND slug = 'q4')";
        String noteB = "(SELECT d.id FROM documents.field_definition d JOIN documents.folder f ON f.id = d.folder_id "
            + "WHERE f.scope_id = '" + scopeB + "' AND d.name = 'note')";
        String strayed = "INSERT INTO documents.field_value (id, tenant_id, scope_id, document_id, section_id, "
            + "field_definition_id) SELECT gen_random_uuid(), '" + TENANT + "', '" + scopeB + "', " + documentA
            + ", NULL, " + noteB;
        assertThat(refusal(strayed)).as("the composite key refuses a value of B on the document of A first")
            .contains("fk_field_value_document_scope");
        DatabaseResource.asMigrator("ALTER TABLE documents.field_value DROP CONSTRAINT fk_field_value_document_scope");
        try {
            assertThat(refusal(strayed)).as("without the key, the trigger of the applicable schema refuses it")
                .contains("a field value belongs to a member of the schema version its owner carries");
            DatabaseResource.asMigrator("DROP TRIGGER field_value_applicable ON documents.field_value");
            try {
                DatabaseResource.execute(strayed);
                assertThat(DatabaseResource.countPastPolicies("SELECT count(*) FROM documents.field_value WHERE "
                    + "scope_id = '" + scopeB + "' AND document_id = " + documentA))
                    .as("RED STATE: without the key and the trigger the database lays a value of B down on the "
                        + "document of A").isEqualTo(1);
                assertThat(read(A).getString("fields.values.note"))
                    .as("the read of A binds its scope in its statement and still shows its own value alone")
                    .isEqualTo("changed in a");
            } finally {
                DatabaseResource.execute("DELETE FROM documents.field_value WHERE scope_id = '" + scopeB
                    + "' AND document_id = " + documentA);
                DatabaseResource.asMigrator("CREATE TRIGGER field_value_applicable AFTER INSERT ON "
                    + "documents.field_value FOR EACH ROW EXECUTE FUNCTION documents.field_value_applicable()");
            }
        } finally {
            DatabaseResource.asMigrator("ALTER TABLE documents.field_value ADD CONSTRAINT "
                + "fk_field_value_document_scope FOREIGN KEY (document_id, scope_id) REFERENCES documents.document "
                + "(id, scope_id) ON DELETE CASCADE");
        }
        assertThat(refusal(strayed)).as("the key is back in force").contains("fk_field_value_document_scope");
    }

    private static void declare(String scope, String fields) {
        Response read = given().get("/api/" + scope + "/admin/folders/reports");
        if (read.statusCode() == 404) {
            Response created = given().contentType("application/json").body("{\"selector\":\"reports\",\"title\":"
                + "\"Reports\",\"purpose\":\"The reports.\"}").post("/api/" + scope + "/admin/folders");
            assertThat(created.statusCode()).as(created.asString()).isEqualTo(201);
            read = given().get("/api/" + scope + "/admin/folders/reports");
        }
        Response declared = given().contentType("application/json").header("If-Match", read.header("ETag"))
            .body("{\"title\":\"Reports\",\"purpose\":\"The reports.\",\"fields\":" + fields + "}")
            .post("/api/" + scope + "/admin/reports:declare");
        assertThat(declared.statusCode()).as(declared.asString()).isEqualTo(200);
    }

    private static Response create(String scope, String values) {
        return given().contentType("application/json").body("{\"slug\":\"q4\",\"fields\":{\"title\":\"Q4\","
            + "\"purpose\":\"p\",\"language\":\"en\"},\"values\":" + values + "}").post("/api/" + scope + "/reports");
    }

    private static JsonPath read(String scope) {
        Response read = given().queryParam("include", "meta").get("/api/" + scope + "/reports/q4");
        assertThat(read.statusCode()).as(read.asString()).isEqualTo(200);
        return read.jsonPath();
    }

    /** The message of the refusal of {@code statement}, run as the superuser past every policy and rolled back. */
    private static String refusal(String statement) {
        try (Connection connection = DatabaseResource.openAsSuperuser();
             Statement run = connection.createStatement()) {
            try {
                run.execute(statement);
                return "";
            } catch (SQLException refused) {
                return String.valueOf(refused.getMessage());
            } finally {
                connection.rollback();
            }
        } catch (SQLException unreachable) {
            throw new IllegalStateException(unreachable);
        }
    }

    /** Removes what {@link #seedOtherTenant} laid down, past every policy, so that no other test counts it. */
    private static void clearOtherTenant() {
        String folder = "(SELECT id FROM documents.folder WHERE scope_id = '" + OTHER_ID
            + "' AND selector = 'reports')";
        DatabaseResource.execute("DELETE FROM documents.document WHERE scope_id = '" + OTHER_ID + "' AND folder = "
                + "'reports'",
            "DELETE FROM documents.schema_version_field WHERE schema_version_id IN (SELECT id FROM "
                + "documents.schema_version WHERE folder_id = " + folder + ")",
            "DELETE FROM documents.field_definition WHERE folder_id = " + folder,
            "DELETE FROM documents.schema_version WHERE folder_id = " + folder,
            "DELETE FROM documents.folder WHERE scope_id = '" + OTHER_ID + "' AND selector = 'reports'");
    }

    /** Lays down, past every policy, the folder reports, its note, the document q4 and its value in tenant b. */
    private static void seedOtherTenant() {
        String folder = "(SELECT id FROM documents.folder WHERE scope_id = '" + OTHER_ID
            + "' AND selector = 'reports')";
        if (DatabaseResource.countPastPolicies("SELECT count(*) FROM documents.folder WHERE scope_id = '" + OTHER_ID
                + "' AND selector = 'reports'") > 0) {
            return;
        }
        String version = "(SELECT id FROM documents.schema_version WHERE folder_id = " + folder + ")";
        String note = "(SELECT id FROM documents.field_definition WHERE folder_id = " + folder + " AND name = 'note')";
        String time = "'2026-12-28T06:00:00Z'";
        DatabaseResource.executeInOne("INSERT INTO documents.folder (id, tenant_id, scope_id, selector, title, "
                + "purpose, withdrawn, conflict_token, created_at, updated_at) VALUES (gen_random_uuid(), '"
                + OTHER_TENANT + "', '" + OTHER_ID + "', 'reports', 'Reports', 'The reports.', false, " + time + ", "
                + time + ", " + time + ")",
            "INSERT INTO documents.schema_version (id, tenant_id, scope_id, folder_id, number, meta_schema_version, "
                + "created_at) SELECT gen_random_uuid(), '" + OTHER_TENANT + "', '" + OTHER_ID + "', " + folder
                + ", 1, 1, " + time,
            "INSERT INTO documents.field_definition (id, tenant_id, scope_id, folder_id, name, type, inverse, "
                + "created_in, acyclic_from_version) SELECT gen_random_uuid(), '" + OTHER_TENANT + "', '" + OTHER_ID
                + "', " + folder + ", 'note', 'text', NULL, 1, NULL",
            "INSERT INTO documents.schema_version_field (id, tenant_id, scope_id, schema_version_id, "
                + "field_definition_id, ordinal, required, many, description, maintained, resolution_obligation) "
                + "SELECT gen_random_uuid(), '" + OTHER_TENANT + "', '" + OTHER_ID + "', " + version + ", " + note
                + ", 0, false, false, NULL, 'caller', false");
        String document = "(SELECT id FROM documents.document WHERE scope_id = '" + OTHER_ID + "' AND folder = "
            + "'reports' AND slug = 'q4')";
        DatabaseResource.execute("INSERT INTO documents.document (id, tenant_id, scope_id, folder, slug, title, "
                + "purpose, language, existence, version, conflict_token, created_at, updated_at, schema_version_id) "
                + "SELECT gen_random_uuid(), '" + OTHER_TENANT + "', '" + OTHER_ID + "', 'reports', 'q4', 'Q4', 'p', "
                + "'en', 'live', 1, " + time + ", " + time + ", " + time + ", " + version,
            "INSERT INTO documents.field_value (id, tenant_id, scope_id, document_id, section_id, field_definition_id) "
                + "SELECT gen_random_uuid(), '" + OTHER_TENANT + "', '" + OTHER_ID + "', " + document + ", NULL, "
                + note,
            "INSERT INTO documents.field_value_item (id, tenant_id, scope_id, field_value_id, position, value) "
                + "SELECT gen_random_uuid(), '" + OTHER_TENANT + "', '" + OTHER_ID + "', (SELECT id FROM "
                + "documents.field_value WHERE document_id = " + document + "), 0, 'of the other tenant'");
    }
}
