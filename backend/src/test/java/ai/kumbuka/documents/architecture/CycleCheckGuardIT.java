/*
 * Copyright (c) 2027 JBAConsult - Architekturberatung Johannes Bayer-Albert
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
import org.junit.jupiter.api.Timeout;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The cycle check of a field with {@code acyclic} is a rule of the service
 * and not of the database, and the gate in front of the write: the runtime
 * role lays a ring of three documents on such a field down with an INSERT on
 * {@code edge} and no rule of the database refuses it -- the red state, the
 * ring two writes at the same moment can close, observed on every build --;
 * the write through the service that would close the same ring is refused
 * with {@code RELATION_CYCLE}, naming the ring, and writes nothing, and a read
 * that follows the ring ends. Against PostgreSQL under the runtime role.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
@OidcSecurity(claims = @Claim(key = "azp", value = WithoutRealm.CONSOLE))
class CycleCheckGuardIT {

    private static final String SCOPE = "guard-cycle-check";
    private static final String OWN = "documents://" + SCOPE + "/chain/";

    @Test
    @Timeout(120)
    void the_database_takes_a_ring_the_write_of_the_service_refuses_and_the_read_of_the_ring_ends() {
        String scopeId = DatabaseResource.scope(SCOPE);
        declared();
        for (String slug : List.of("a", "b", "c", "d")) {
            Response created = given().contentType("application/json").body("{\"slug\":\"" + slug + "\",\"fields\":"
                + "{\"title\":\"T\",\"purpose\":\"P\",\"language\":\"en\"}}").post("/api/" + SCOPE + "/chain");
            assertThat(created.statusCode()).as(created.asString()).isEqualTo(201);
        }
        String planted = "INSERT INTO edge (id, tenant_id, scope_id, document_id, section_id, origin, "
            + "field_definition_id, target_address, target_scope, state, created_at) SELECT gen_random_uuid(), "
            + "d.tenant_id, d.scope_id, d.id, NULL, 'field', f.id, '%s', '" + SCOPE + "', 'resolved', now() FROM "
            + "document d JOIN folder o ON o.scope_id = d.scope_id AND o.selector = 'chain' JOIN field_definition f "
            + "ON f.folder_id = o.id AND f.name = 'next' WHERE d.scope_id = '" + scopeId + "' AND d.folder = 'chain' "
            + "AND d.slug = '%s'";
        int laid = 0;
        try (Connection connection = DatabaseResource.openAsRuntime(DatabaseResource.TENANT, DatabaseResource.WRITER);
             Statement statement = connection.createStatement()) {
            laid += statement.executeUpdate(planted.formatted(OWN + "b", "a"));
            laid += statement.executeUpdate(planted.formatted(OWN + "c", "b"));
            laid += statement.executeUpdate(planted.formatted(OWN + "a", "c"));
            connection.commit();
        } catch (SQLException e) {
            throw new IllegalStateException("a statement of the test failed: " + e.getMessage(), e);
        }
        assertThat(laid).as("RED STATE: the runtime role lays a ring of a field with acyclic down past the service "
            + "and no rule of the database refuses it").isEqualTo(3);

        Response read = given().queryParam("include", "meta").get("/api/" + SCOPE + "/chain/c");
        Response closed = given().contentType("application/json").header("If-Match", "\""
            + read.jsonPath().getString("conflict_token") + "\"").body("{\"values\":{\"next\":[\"" + OWN + "a\"]}}")
            .patch("/api/" + SCOPE + "/chain/c");
        assertThat(closed.statusCode()).as(closed.asString()).isEqualTo(409);
        assertThat(closed.jsonPath().getString("reason")).isEqualTo("RELATION_CYCLE");
        assertThat(closed.jsonPath().<String>getList("data.addresses")).as("the ring the write would close")
            .containsExactly(OWN + "c", OWN + "a", OWN + "b");
        assertThat(DatabaseResource.countPastPolicies("SELECT count(*) FROM documents.field_value v JOIN "
            + "documents.document d ON d.id = v.document_id WHERE d.scope_id = '" + scopeId + "'"))
            .as("no value written").isZero();

        Response around = given().queryParam("target", "document")
            .queryParam("filter", "slug eq 'a'").queryParam("expand", "outgoing(levels=4)")
            .get("/api/" + SCOPE + "/chain");
        assertThat(around.statusCode()).as("the read of the ring ends: " + around.asString()).isEqualTo(200);
        String third = "objects[0].expanded.outgoing.edges[0].object.expanded.outgoing.edges[0].object.expanded"
            + ".outgoing.edges[0]";
        assertThat(around.jsonPath().getString(third + ".target")).as(around.asString()).isEqualTo(OWN + "a");
        assertThat(around.jsonPath().getMap(third)).as("the closing edge shows a, on the page, no more")
            .doesNotContainKey("object");
    }

    /** The folder {@code chain} of the scope with the field {@code next}, of type {@code ref}, with {@code acyclic}. */
    private static void declared() {
        if (given().get("/api/" + SCOPE + "/admin/folders/chain").statusCode() == 404) {
            Response created = given().contentType("application/json").body("{\"selector\":\"chain\",\"title\":"
                + "\"Chain\",\"purpose\":\"The chain.\"}").post("/api/" + SCOPE + "/admin/folders");
            assertThat(created.statusCode()).as(created.asString()).isEqualTo(201);
        }
        Response read = given().get("/api/" + SCOPE + "/admin/folders/chain");
        Response declared = given().contentType("application/json").header("If-Match", read.header("ETag"))
            .body("{\"title\":\"Chain\",\"purpose\":\"The chain.\",\"fields\":{\"next\":{\"type\":\"ref\","
                + "\"many\":true,\"acyclic\":true}}}").post("/api/" + SCOPE + "/admin/chain:declare");
        assertThat(declared.statusCode()).as(declared.asString()).isEqualTo(200);
    }
}
