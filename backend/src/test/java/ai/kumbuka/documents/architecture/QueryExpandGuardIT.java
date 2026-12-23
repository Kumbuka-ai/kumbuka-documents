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

import static ai.kumbuka.documents.DatabaseResource.OTHER_MEMBER;
import static ai.kumbuka.documents.DatabaseResource.OTHER_TENANT;
import static ai.kumbuka.documents.DatabaseResource.PRIVATE_ID;
import static ai.kumbuka.documents.DatabaseResource.TENANT;
import static ai.kumbuka.documents.DatabaseResource.WRITER;
import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The guard of the expansion of query (REA-0001 S8, S9; the concept of the
 * documents, section 5: an edge from a scope the reader does not see does not
 * exist for him), observed red on every build: {@code expand} shows and counts
 * no edge and no object of another scope or of another tenant -- neither an
 * incoming edge whose source lies there, nor an object at the end of an
 * outgoing edge that stands there at the same path. The database keeps none
 * of them out of a read of the runtime role by the scope -- the tenant
 * policies bind the tenant, and the restrictive policies
 * {@code *_scope_visible} hold for writes alone --, so it is the binding of
 * every statement of the expansion to the scope read, and of the tenant by the
 * ORM and the tenant policy, that does. The red state shows both halves: the
 * runtime role reads the edge of a scope the writer does not see and, bound
 * to the other tenant, the edge of that tenant that names the scope read; the
 * same edge laid down in the scope read, or moved into the tenant of the call,
 * comes into {@code edges} and into the count, and is taken out again; and a
 * document and a section of another scope or tenant at a path an edge names
 * come in as its object once they stand in the scope and tenant read.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
class QueryExpandGuardIT {

    private static final String SCOPE = "guard-query-expand";
    private static final String OWN = "documents://" + SCOPE + "/default/";

    @Test
    void an_expansion_shows_and_counts_no_edge_of_another_scope_or_tenant() {
        String scopeId = DatabaseResource.scope(SCOPE);
        seeded(TENANT, scopeId, "guard-expand-target", "t", List.of());
        seeded(TENANT, scopeId, "guard-expand-own", "t", List.of(OWN + "guard-expand-target"));
        seeded(TENANT, scopeId, "guard-expand-twin", "t", List.of());
        seeded(TENANT, PRIVATE_ID, "guard-expand-twin", "t", List.of(OWN + "guard-expand-target"));
        seeded(OTHER_TENANT, scopeId, "guard-expand-stranger", "t", List.of(OWN + "guard-expand-target"));
        try {
            assertThat(DatabaseResource.asRuntime(TENANT, WRITER, "SELECT count(*) FROM edge WHERE scope_id = '"
                + PRIVATE_ID + "' AND target_address = '" + OWN + "guard-expand-target'"))
                .as("RED STATE: the runtime role, bound to the tenant and the writer, reads the edge of a scope the "
                    + "writer does not see, whose source stands at a path of the scope read too; no policy keeps it "
                    + "out of a read").isEqualTo(1L);
            assertThat(DatabaseResource.asRuntime(OTHER_TENANT, OTHER_MEMBER, "SELECT count(*) FROM edge WHERE "
                + "scope_id = '" + scopeId + "' AND target_address = '" + OWN + "guard-expand-target'"))
                .as("RED STATE: and bound to the other tenant, the edge of that tenant that names the scope read; the "
                    + "binding of the tenant alone keeps it out").isEqualTo(1L);

            assertThat(sources(incoming())).as("the scope read gives its own edge alone, and counts no other")
                .containsExactly(OWN + "guard-expand-own/s");

            edges(TENANT, PRIVATE_ID, "guard-expand-twin", List.of());
            edges(TENANT, scopeId, "guard-expand-twin", List.of(OWN + "guard-expand-target"));
            try {
                JsonPath leaked = incoming();
                assertThat(sources(leaked)).as("RED STATE: the same edge in the scope read comes in: "
                    + leaked.prettify()).containsExactly(OWN + "guard-expand-own/s", OWN + "guard-expand-twin/s");
            } finally {
                edges(TENANT, scopeId, "guard-expand-twin", List.of());
                edges(TENANT, PRIVATE_ID, "guard-expand-twin", List.of(OWN + "guard-expand-target"));
            }
            assertThat(sources(incoming())).as("taken out again, the edge of the scope read alone")
                .containsExactly(OWN + "guard-expand-own/s");

            moveTenant(scopeId, "guard-expand-stranger", TENANT);
            try {
                JsonPath leaked = incoming();
                assertThat(sources(leaked)).as("RED STATE: the edge of the other tenant, moved into the tenant of "
                    + "the call, comes in: " + leaked.prettify()).containsExactly(OWN + "guard-expand-own/s",
                    OWN + "guard-expand-stranger/s");
            } finally {
                moveTenant(scopeId, "guard-expand-stranger", OTHER_TENANT);
            }
            assertThat(sources(incoming())).as("moved back, it is out again")
                .containsExactly(OWN + "guard-expand-own/s");
        } finally {
            DatabaseResource.execute("DELETE FROM documents.document WHERE slug IN ('guard-expand-target', "
                + "'guard-expand-own', 'guard-expand-twin', 'guard-expand-stranger')");
        }
    }

    @Test
    void an_expansion_shows_no_object_of_another_scope_or_tenant_at_the_end_of_an_edge() {
        String scopeId = DatabaseResource.scope(SCOPE + "-objects");
        String own = "documents://" + SCOPE + "-objects/default/";
        seeded(TENANT, scopeId, "guard-expand-from", "t", List.of(own + "guard-expand-ghost",
            own + "guard-expand-ghost/s", own + "guard-expand-shadow", own + "guard-expand-shadow/s",
            own + "guard-expand-twin", own + "guard-expand-twin/s"));
        seeded(TENANT, PRIVATE_ID, "guard-expand-shadow", "foreign", List.of());
        seeded(OTHER_TENANT, scopeId, "guard-expand-ghost", "foreign", List.of());
        seeded(TENANT, scopeId, "guard-expand-twin", "own", List.of());
        seeded(TENANT, PRIVATE_ID, "guard-expand-twin", "foreign", List.of());
        seeded(OTHER_TENANT, scopeId, "guard-expand-twin", "foreign", List.of());
        String path = "/api/" + SCOPE + "-objects/default";
        List<String> kept = List.of(
            own + "guard-expand-ghost unresolved -",
            own + "guard-expand-ghost/s unresolved -",
            own + "guard-expand-shadow unresolved -",
            own + "guard-expand-shadow/s unresolved -",
            own + "guard-expand-twin resolved own",
            own + "guard-expand-twin/s resolved own");
        try {
            assertThat(DatabaseResource.asRuntime(TENANT, WRITER, "SELECT count(*) FROM document WHERE slug IN "
                + "('guard-expand-shadow', 'guard-expand-twin') AND scope_id = '" + PRIVATE_ID + "'"))
                .as("RED STATE: the runtime role reads the documents of a scope the writer does not see at the "
                    + "paths the edges name").isEqualTo(2L);
            assertThat(DatabaseResource.asRuntime(OTHER_TENANT, OTHER_MEMBER, "SELECT count(*) FROM section s JOIN "
                + "document d ON d.id = s.document_id WHERE d.scope_id = '" + scopeId + "' AND d.slug IN "
                + "('guard-expand-ghost', 'guard-expand-twin')")).as("RED STATE: and bound to the other tenant, the "
                + "sections of that tenant in the scope read at those paths").isEqualTo(2L);
            assertThat(outgoing(path)).as("only the objects of the scope and the tenant read stand")
                .containsExactlyElementsOf(kept);

            DatabaseResource.execute("DELETE FROM documents.document WHERE slug = 'guard-expand-shadow'");
            seeded(TENANT, scopeId, "guard-expand-shadow", "foreign", List.of());
            moveTenant(scopeId, "guard-expand-ghost", TENANT);
            try {
                assertThat(outgoing(path)).as("RED STATE: in the scope and the tenant read, both come in as the "
                    + "objects of the edges").containsExactly(
                        own + "guard-expand-ghost resolved foreign",
                        own + "guard-expand-ghost/s resolved foreign",
                        own + "guard-expand-shadow resolved foreign",
                        own + "guard-expand-shadow/s resolved foreign",
                        own + "guard-expand-twin resolved own",
                        own + "guard-expand-twin/s resolved own");
            } finally {
                moveTenant(scopeId, "guard-expand-ghost", OTHER_TENANT);
                DatabaseResource.execute("DELETE FROM documents.document WHERE slug = 'guard-expand-shadow'");
                seeded(TENANT, PRIVATE_ID, "guard-expand-shadow", "foreign", List.of());
            }
            assertThat(outgoing(path)).as("taken out again, neither stands").containsExactlyElementsOf(kept);
        } finally {
            DatabaseResource.execute("DELETE FROM documents.document WHERE slug IN ('guard-expand-from', "
                + "'guard-expand-shadow', 'guard-expand-ghost', 'guard-expand-twin')");
        }
    }

    /** The incoming edges of the document guard-expand-target, expanded one level. */
    private static JsonPath incoming() {
        Response answer = given().queryParam("target", "document").queryParam("filter", "slug eq 'guard-expand-target'")
            .queryParam("expand", "incoming(levels=1)").get("/api/" + SCOPE + "/default");
        assertThat(answer.statusCode()).as(answer.asString()).isEqualTo(200);
        return answer.jsonPath();
    }

    /** The sources of the incoming edges of the one object of {@code page}, each with an object, which must be it. */
    private static List<String> sources(JsonPath page) {
        List<Map<String, Object>> edges = page.getList("objects[0].expanded.incoming.edges");
        for (Map<String, Object> edge : edges) {
            @SuppressWarnings("unchecked")
            Map<String, Object> object = (Map<String, Object>) edge.get("object");
            assertThat(object).as("the source shown: " + edge).isNotNull();
            assertThat(object.get("address")).isEqualTo(edge.get("source"));
        }
        assertThat(page.getLong("objects[0].expanded.incoming.remaining")).as("nothing counted beyond them").isZero();
        return edges.stream().map(edge -> (String) edge.get("source")).toList();
    }

    /**
     * The outgoing edges of guard-expand-from, each as {@code target state
     * title}, the title of the object it shows, {@code -} without one.
     */
    private static List<String> outgoing(String path) {
        Response answer = given().queryParam("target", "document").queryParam("filter", "slug eq 'guard-expand-from'")
            .queryParam("expand", "outgoing(levels=1)").get(path);
        assertThat(answer.statusCode()).as(answer.asString()).isEqualTo(200);
        List<Map<String, Object>> edges = answer.jsonPath().getList("objects[0].expanded.outgoing.edges");
        return edges.stream().map(edge -> {
            @SuppressWarnings("unchecked")
            Map<String, Object> object = (Map<String, Object>) edge.get("object");
            assertThat(object == null || object.get("address").equals(edge.get("target"))).as(edge.toString()).isTrue();
            return edge.get("target") + " " + edge.get("state") + " " + (object == null ? "-"
                : ((Map<?, ?>) object.get("fields")).get("title"));
        }).toList();
    }

    /**
     * Lays down, past every policy, in the scope {@code scopeId} of
     * {@code tenant}, the live document {@code slug} with the section
     * {@code s}, both titled {@code title}, whose prose names each of
     * {@code targets}: one edge each.
     */
    private static void seeded(String tenant, String scopeId, String slug, String title, List<String> targets) {
        String document = "(SELECT d.id FROM documents.document d WHERE d.tenant_id = '" + tenant
            + "' AND d.scope_id = '" + scopeId + "' AND d.slug = '" + slug + "')";
        DatabaseResource.execute("INSERT INTO documents.document (id, tenant_id, scope_id, folder, slug, title, "
            + "purpose, language, existence, version, conflict_token, created_at, updated_at) VALUES "
            + "(gen_random_uuid(), '" + tenant + "', '" + scopeId + "', 'default', '" + slug + "', '" + title
            + "', 'p', 'en', 'live', 1, now(), now(), now()) ON CONFLICT DO NOTHING",
            "INSERT INTO documents.section (id, tenant_id, scope_id, document_id, slug, ordinal, title, body, "
                + "language_effective, availability, protected, existence, version, conflict_token, created_at, "
                + "updated_at) SELECT gen_random_uuid(), '" + tenant + "', '" + scopeId + "', " + document
                + ", 's', 1, '" + title + "', 'b', 'en', 'active', false, 'live', 1, now(), now(), now() WHERE NOT "
                + "EXISTS (SELECT 1 FROM documents.section x WHERE x.document_id = " + document + ")");
        edges(tenant, scopeId, slug, targets);
    }

    /**
     * Replaces, past every policy, the edges of the section {@code s} of the
     * document {@code slug} of the scope {@code scopeId} of {@code tenant} by
     * one edge to each of {@code targets}.
     */
    private static void edges(String tenant, String scopeId, String slug, List<String> targets) {
        String section = "(SELECT s.id FROM documents.section s JOIN documents.document d ON d.id = s.document_id"
            + " WHERE d.tenant_id = '" + tenant + "' AND d.scope_id = '" + scopeId + "' AND d.slug = '" + slug + "')";
        DatabaseResource.execute("DELETE FROM documents.edge WHERE section_id = " + section);
        for (String target : targets) {
            DatabaseResource.execute("INSERT INTO documents.edge (id, tenant_id, scope_id, document_id, section_id, "
                + "origin, field_definition_id, target_address, target_scope, state, created_at) VALUES "
                + "(gen_random_uuid(), '" + tenant + "', '" + scopeId + "', NULL, " + section + ", 'prose', NULL, '"
                + target + "', '" + target.split("/")[2] + "', 'resolved', now())");
        }
    }

    /**
     * Moves the document {@code slug} of the scope {@code scopeId}, its
     * sections and their edges into {@code tenant}, past every policy.
     */
    private static void moveTenant(String scopeId, String slug, String tenant) {
        String document = "(SELECT d.id FROM documents.document d WHERE d.slug = '" + slug + "' AND d.scope_id = '"
            + scopeId + "')";
        DatabaseResource.execute("UPDATE documents.edge SET tenant_id = '" + tenant + "' WHERE section_id IN (SELECT "
            + "s.id FROM documents.section s WHERE s.document_id = " + document + ")",
            "UPDATE documents.section SET tenant_id = '" + tenant + "' WHERE document_id = " + document,
            "UPDATE documents.document SET tenant_id = '" + tenant + "' WHERE id = " + document);
    }
}
