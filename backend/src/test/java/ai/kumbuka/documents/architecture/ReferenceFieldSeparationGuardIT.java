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
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static ai.kumbuka.documents.DatabaseResource.OTHER_ID;
import static ai.kumbuka.documents.DatabaseResource.OTHER_MEMBER;
import static ai.kumbuka.documents.DatabaseResource.OTHER_TENANT;
import static ai.kumbuka.documents.DatabaseResource.TENANT;
import static ai.kumbuka.documents.DatabaseResource.WRITER;
import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The guard of the separation of the edges of the reference fields between
 * the scopes and the tenants (V11; the concept of sections, declarations and
 * edges, section 5), observed red. Two scopes of the tenant declare the same
 * folder {@code reports} with the same paired field {@code owner} into the
 * same folder {@code people}, each holds {@code people/ada} and a document
 * {@code reports/q1} whose {@code owner} names its own {@code ada}; a third
 * copy of the names lies in a scope of another tenant. Past every check of
 * the service, the second scope and the other tenant each hold an edge of
 * their field whose target is the address of {@code ada} of the first scope.
 * No such edge appears under {@code include=refs} of that {@code ada}, of
 * {@code reports/q1} of the first scope, or under {@code expand=incoming}
 * there: an edge comes in from the scope read alone. The wall of the
 * database, observed red: an edge whose field definition belongs to another
 * scope than its source is refused under the runtime role by the composite
 * key of V11; with the key taken out the same insert is laid down -- and even
 * then the read names no field of another scope, since it joins the
 * definition by identity and scope --; with the key put back it is refused
 * again.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
@OidcSecurity(claims = @Claim(key = "azp", value = WithoutRealm.CONSOLE))
class ReferenceFieldSeparationGuardIT {

    private static final String A = "guard-refs-a";
    private static final String B = "guard-refs-b";
    private static final String FIELDS = "{\"owner\":{\"type\":\"ref\",\"target\":[\"people\"],\"inverse\":"
        + "\"owned\"}}";
    private static final String KEY = "fk_edge_field_definition_scope";
    private static final String MARK = "guard-refs-plant";

    @AfterEach
    void clear() {
        String folder = "(SELECT id FROM documents.folder WHERE scope_id = '" + OTHER_ID + "' AND selector = "
            + "'reports')";
        DatabaseResource.execute("DELETE FROM documents.document WHERE slug = '" + MARK + "'",
            "DELETE FROM documents.schema_version_field WHERE schema_version_id IN (SELECT id FROM "
                + "documents.schema_version WHERE folder_id = " + folder + ")",
            "DELETE FROM documents.field_definition WHERE folder_id = " + folder,
            "DELETE FROM documents.schema_version WHERE folder_id = " + folder,
            "DELETE FROM documents.folder WHERE scope_id = '" + OTHER_ID + "' AND selector = 'reports'");
    }

    @Test
    void an_edge_of_a_field_of_another_scope_or_tenant_never_comes_in_and_the_key_refuses_its_definition() {
        String scopeA = laidDown(A);
        String scopeB = laidDown(B);
        String adaOfA = "documents://" + A + "/people/ada";
        String q1OfA = "documents://" + A + "/reports/q1";
        String definitionB = DatabaseResource.textAsRuntime(TENANT, WRITER, "SELECT d.id::text FROM field_definition "
            + "d JOIN folder f ON f.id = d.folder_id WHERE f.scope_id = '" + scopeB + "' AND f.selector = 'reports' "
            + "AND d.name = 'owner'");
        String definitionA = DatabaseResource.textAsRuntime(TENANT, WRITER, "SELECT d.id::text FROM field_definition "
            + "d JOIN folder f ON f.id = d.folder_id WHERE f.scope_id = '" + scopeA + "' AND f.selector = 'reports' "
            + "AND d.name = 'owner'");
        DatabaseResource.execute(document(TENANT, scopeB), edge(TENANT, scopeB, definitionB, adaOfA));
        seedOtherTenant(adaOfA);
        assertThat(DatabaseResource.asRuntime(OTHER_TENANT, OTHER_MEMBER, "SELECT count(*) FROM edge WHERE "
            + "target_address = '" + adaOfA + "'")).as("the edge of the other tenant stands, in its own session")
            .isEqualTo(1);

        String own = "incoming " + q1OfA + " " + adaOfA + " field owner owned resolved";
        assertThat(lines(A, "people/ada")).as("include=refs on ada of A: its own edge alone").containsExactly(own);
        assertThat(lines(A, "reports/q1")).as("include=refs on q1 of A").containsExactly("outgoing " + q1OfA + " "
            + adaOfA + " field owner - resolved");
        assertThat(expanded()).as("expand=incoming on a query of A that holds ada").containsExactly(own);

        String placed = "INSERT INTO edge (id, tenant_id, scope_id, document_id, section_id, origin, "
            + "field_definition_id, target_address, target_scope, state, created_at) SELECT gen_random_uuid(), '"
            + TENANT + "', '" + scopeA + "', d.id, NULL, 'field', '" + definitionB + "', '" + adaOfA + "', '" + A
            + "', 'unresolved', now() FROM document d WHERE d.scope_id = '" + scopeA + "' AND d.slug = 'q1'";
        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, placed))
            .as("an edge of A whose field definition is of B").hasMessageContaining(KEY);
        DatabaseResource.asMigrator("ALTER TABLE documents.edge DROP CONSTRAINT " + KEY);
        try {
            DatabaseResource.execute(placed.replace("INSERT INTO edge", "INSERT INTO documents.edge")
                .replace("FROM document d", "FROM documents.document d"));
            assertThat(DatabaseResource.countPastPolicies("SELECT count(*) FROM documents.edge WHERE "
                + "field_definition_id = '" + definitionB + "' AND scope_id = '" + scopeA + "'"))
                .as("RED STATE: without " + KEY + ", the database holds an edge of A whose field definition is of B")
                .isEqualTo(1);
            assertThat(DatabaseResource.asRuntime(TENANT, WRITER, placed))
                .as("RED STATE: and lays it down under the runtime role as well").isEqualTo(1);
            assertThat(lines(A, "people/ada")).as("even so the read names no field of B: it joins the definition by "
                + "identity and scope").containsExactly("incoming " + q1OfA + " " + adaOfA + " field - - resolved",
                own);
        } finally {
            DatabaseResource.execute("DELETE FROM documents.edge WHERE field_definition_id = '" + definitionB
                + "' AND scope_id = '" + scopeA + "'");
            DatabaseResource.asMigrator("ALTER TABLE documents.edge ADD CONSTRAINT " + KEY + " FOREIGN KEY "
                + "(field_definition_id, scope_id) REFERENCES documents.field_definition (id, scope_id)");
        }
        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, placed))
            .as("the composite key is back in force").hasMessageContaining(KEY);
        assertThat(lines(A, "people/ada")).containsExactly(own);
        assertThat(definitionA).isNotEqualTo(definitionB);
    }

    /** Lays down {@code scope} with {@code people/ada} and {@code reports/q1} naming it; answers its identity. */
    private static String laidDown(String scope) {
        String scopeId = DatabaseResource.scope(scope);
        for (String folder : List.of("people", "reports")) {
            if (given().get("/api/" + scope + "/admin/folders/" + folder).statusCode() == 404) {
                Response created = given().contentType("application/json").body("{\"selector\":\"" + folder
                    + "\",\"title\":\"Title\",\"purpose\":\"The " + folder + ".\"}").post("/api/" + scope
                    + "/admin/folders");
                assertThat(created.statusCode()).as(created.asString()).isEqualTo(201);
            }
        }
        Response read = given().get("/api/" + scope + "/admin/folders/reports");
        Response declared = given().contentType("application/json").header("If-Match", read.header("ETag"))
            .body("{\"title\":\"Reports\",\"purpose\":\"The reports.\",\"fields\":" + FIELDS + "}")
            .post("/api/" + scope + "/admin/reports:declare");
        assertThat(declared.statusCode()).as(declared.asString()).isEqualTo(200);
        created(scope, "people", "ada", "");
        created(scope, "reports", "q1", ",\"values\":{\"owner\":\"documents://" + scope + "/people/ada\"}");
        return scopeId;
    }

    private static void created(String scope, String folder, String slug, String values) {
        Response created = given().contentType("application/json").body("{\"slug\":\"" + slug + "\",\"fields\":"
            + "{\"title\":\"T\",\"purpose\":\"P\",\"language\":\"en\"}" + values + "}").post("/api/" + scope + "/"
            + folder);
        assertThat(created.statusCode()).as(created.asString()).isEqualTo(201);
    }

    /** A document {@link #MARK} of {@code reports} in {@code scopeId} of {@code tenant}, past every check. */
    private static String document(String tenant, String scopeId) {
        return "INSERT INTO documents.document (id, tenant_id, scope_id, folder, slug, title, purpose, language, "
            + "existence, version, conflict_token, created_at, updated_at) VALUES (gen_random_uuid(), '" + tenant
            + "', '" + scopeId + "', 'reports', '" + MARK + "', 't', 'p', 'en', 'live', 1, now(), now(), now())";
    }

    /** An edge of the field {@code definition} from the document {@link #MARK} of {@code scopeId} to {@code target}. */
    private static String edge(String tenant, String scopeId, String definition, String target) {
        return "INSERT INTO documents.edge (id, tenant_id, scope_id, document_id, section_id, origin, "
            + "field_definition_id, target_address, target_scope, state, created_at) SELECT gen_random_uuid(), '"
            + tenant + "', '" + scopeId + "', d.id, NULL, 'field', '" + definition + "', '" + target + "', '" + A
            + "', 'resolved', now() FROM documents.document d WHERE d.scope_id = '" + scopeId + "' AND d.slug = '"
            + MARK + "'";
    }

    /**
     * The folder {@code reports} with the field {@code owner} paired as
     * {@code owned}, a document {@link #MARK} and its edge to {@code target},
     * in the scope of the other tenant, where they are not yet.
     */
    private static void seedOtherTenant(String target) {
        String folder = "(SELECT id FROM documents.folder WHERE scope_id = '" + OTHER_ID + "' AND selector = "
            + "'reports')";
        if (DatabaseResource.countPastPolicies("SELECT count(*) FROM documents.folder WHERE scope_id = '" + OTHER_ID
                + "' AND selector = 'reports'") == 0) {
            DatabaseResource.executeInOne("INSERT INTO documents.folder (id, tenant_id, scope_id, selector, title, "
                    + "purpose, withdrawn, conflict_token, created_at, updated_at) VALUES (gen_random_uuid(), '"
                    + OTHER_TENANT + "', '" + OTHER_ID + "', 'reports', 'Reports', 'The reports.', false, now(), "
                    + "now(), now())",
                "INSERT INTO documents.schema_version (id, tenant_id, scope_id, folder_id, number, "
                    + "meta_schema_version, created_at) SELECT gen_random_uuid(), '" + OTHER_TENANT + "', '"
                    + OTHER_ID + "', " + folder + ", 1, 1, now()");
        }
        if (DatabaseResource.countPastPolicies("SELECT count(*) FROM documents.field_definition WHERE folder_id = "
                + folder + " AND name = 'owner'") == 0) {
            DatabaseResource.execute("INSERT INTO documents.field_definition (id, tenant_id, scope_id, folder_id, "
                + "name, type, inverse, created_in, acyclic_from_version) SELECT gen_random_uuid(), '" + OTHER_TENANT
                + "', '" + OTHER_ID + "', " + folder + ", 'owner', 'ref', 'owned', 1, NULL");
        }
        String definition = "(SELECT id FROM documents.field_definition WHERE folder_id = " + folder
            + " AND name = 'owner')";
        DatabaseResource.execute(document(OTHER_TENANT, OTHER_ID), "INSERT INTO documents.edge (id, tenant_id, "
            + "scope_id, document_id, section_id, origin, field_definition_id, target_address, target_scope, state, "
            + "created_at) SELECT gen_random_uuid(), '" + OTHER_TENANT + "', '" + OTHER_ID + "', d.id, NULL, 'field', "
            + definition + ", '" + target + "', '" + A + "', 'resolved', now() FROM documents.document d WHERE "
            + "d.scope_id = '" + OTHER_ID + "' AND d.slug = '" + MARK + "'");
    }

    /** Every edge of {@code path} of {@link #A} under {@code include=refs}, on REST and on MCP alike, as lines. */
    private static List<String> lines(String scope, String path) {
        Response rest = given().queryParam("include", "refs").get("/api/" + scope + "/" + path);
        assertThat(rest.statusCode()).as(rest.asString()).isEqualTo(200);
        List<String> lines = lines(rest.jsonPath().getList("fields.edges"));
        Response mcp = given().contentType("application/json").body("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":"
            + "\"tools/call\",\"params\":{\"name\":\"documents_read\",\"arguments\":{\"address\":\"documents://"
            + scope + "/" + path + "\",\"include\":\"refs\"}}}").post("/mcp");
        assertThat(mcp.statusCode()).as(mcp.asString()).isEqualTo(200);
        assertThat(mcp.jsonPath().getMap("result.structuredContent")).as(mcp.asString()).isNotNull();
        assertThat(lines(mcp.jsonPath().getList("result.structuredContent.fields.edges")))
            .as("MCP answers as REST does").isEqualTo(lines);
        return lines;
    }

    private static List<String> lines(List<Map<String, Object>> edges) {
        List<String> lines = new ArrayList<>();
        for (Map<String, Object> edge : edges) {
            lines.add(edge.get("direction") + " " + edge.get("source") + " " + edge.get("target") + " "
                + edge.get("origin") + " " + edge.getOrDefault("field", "-") + " " + edge.getOrDefault("inverse",
                "-") + " " + edge.get("state"));
        }
        return lines;
    }

    /** The incoming edges of {@code people/ada} of {@link #A} under {@code expand=incoming}, as lines. */
    private static List<String> expanded() {
        Response page = given().queryParam("target", "document").queryParam("filter", "slug eq 'ada'")
            .queryParam("expand", "incoming").get("/api/" + A + "/people");
        assertThat(page.statusCode()).as(page.asString()).isEqualTo(200);
        return lines(page.jsonPath().getList("objects[0].expanded.incoming.edges"));
    }
}
