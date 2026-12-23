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
 * The guard of the selection of a relation of {@code expand} (REA-0001 S8,
 * S9; the concept of the documents, section 5), observed red on every build:
 * an expansion with a selection shows and counts no edge, no object, no tag
 * and no sum of another scope or of another tenant, and takes no state of a
 * summary from there. The selection decides which reads run -- the tags, the
 * states of the summaries and the sums of the sections, one statement each
 * per relation, level and kind --, and every one of them is bound to the scope
 * read, the tenant by the ORM and the tenant policy. The database keeps none
 * of the foreign rows out of a read of the runtime role by the scope, so the
 * red state shows: the runtime role reads them; an edge of another scope and
 * one of another tenant, laid down in the scope read or moved into the tenant
 * of the call, come into {@code edges} with their source as the object; a
 * document and a section of another scope at the paths edges name come in as
 * their objects once laid into the scope read, and a document of another
 * tenant once moved into the tenant read; and a tag, a machine field and a section of
 * another tenant on the objects at the other end come into their
 * {@code tags}, their state and their sums once moved into the tenant of the
 * call. Each is taken out again. A tag, a machine field or a section of
 * another scope on an object of the scope read the foreign keys on owner and
 * scope admit no row of, so that half rests on the binding of the statements
 * to the scope, which the guard of the filter and of the totals shows red
 * ({@link QueryGuardIT}, {@link QuerySectionGuardIT}).
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
class QueryExpandSelectGuardIT {

    private static final String SCOPE = "guard-query-expand-select";
    private static final String OWN = "documents://" + SCOPE + "/default/";
    private static final String MEMBERS = "guard-query-expand-members";
    private static final String MEMBERS_OWN = "documents://" + MEMBERS + "/default/";
    private static final String FOREIGN_TAG = "guard:foreign";

    @Test
    void a_selection_of_a_relation_shows_and_counts_no_edge_and_no_object_of_another_scope_or_tenant() {
        String scopeId = DatabaseResource.scope(SCOPE);
        QueryExpandGuardIT.seeded(TENANT, scopeId, "gs-target", "own", List.of(OWN + "gs-ghost", OWN + "gs-shadow",
            OWN + "gs-shadow/s"));
        QueryExpandGuardIT.seeded(TENANT, scopeId, "gs-own", "own", List.of(OWN + "gs-target"));
        QueryExpandGuardIT.seeded(TENANT, scopeId, "gs-twin", "own", List.of());
        QueryExpandGuardIT.seeded(TENANT, PRIVATE_ID, "gs-twin", "foreign", List.of(OWN + "gs-target"));
        QueryExpandGuardIT.seeded(OTHER_TENANT, scopeId, "gs-stranger", "foreign", List.of(OWN + "gs-target"));
        QueryExpandGuardIT.seeded(OTHER_TENANT, scopeId, "gs-ghost", "foreign", List.of());
        QueryExpandGuardIT.seeded(TENANT, PRIVATE_ID, "gs-shadow", "foreign", List.of());
        List<String> kept = List.of(OWN + "gs-ghost unresolved -", OWN + "gs-shadow unresolved -",
            OWN + "gs-shadow/s unresolved -");
        try {
            assertThat(DatabaseResource.asRuntime(TENANT, WRITER, "SELECT count(*) FROM edge WHERE scope_id = '"
                + PRIVATE_ID + "' AND target_address = '" + OWN + "gs-target'"))
                .as("RED STATE: the runtime role, bound to the tenant and the writer, reads the edge of a scope the "
                    + "writer does not see").isEqualTo(1L);
            assertThat(DatabaseResource.asRuntime(OTHER_TENANT, OTHER_MEMBER, "SELECT count(*) FROM edge WHERE "
                + "scope_id = '" + scopeId + "' AND target_address = '" + OWN + "gs-target'"))
                .as("RED STATE: and bound to the other tenant, the edge of that tenant in the scope read")
                .isEqualTo(1L);
            assertThat(DatabaseResource.asRuntime(OTHER_TENANT, OTHER_MEMBER, "SELECT count(*) FROM document WHERE "
                + "scope_id = '" + scopeId + "' AND slug = 'gs-ghost'"))
                .as("RED STATE: and the document of that tenant at the path an edge names").isEqualTo(1L);
            assertThat(DatabaseResource.asRuntime(TENANT, WRITER, "SELECT count(*) FROM document WHERE scope_id = '"
                + PRIVATE_ID + "' AND slug = 'gs-shadow'")).as("RED STATE: bound to the tenant and the writer, the "
                + "runtime role reads the document of a scope the writer does not see at the path an edge names")
                .isEqualTo(1L);
            assertThat(DatabaseResource.asRuntime(TENANT, WRITER, "SELECT count(*) FROM section s JOIN document d ON "
                + "d.id = s.document_id WHERE d.scope_id = '" + PRIVATE_ID + "' AND d.slug = 'gs-shadow'"))
                .as("RED STATE: and its section at the path an edge names").isEqualTo(1L);

            assertThat(incoming()).as("the scope and the tenant read give their own edge alone, counted alone")
                .containsExactly(OWN + "gs-own/s");
            assertThat(outgoing()).as("the objects of the other tenant and of the other scope at the paths are no "
                + "objects").containsExactlyElementsOf(kept);

            DatabaseResource.execute("DELETE FROM documents.document WHERE slug = 'gs-shadow'");
            QueryExpandGuardIT.seeded(TENANT, scopeId, "gs-shadow", "foreign", List.of());
            try {
                assertThat(outgoing()).as("RED STATE: the document and the section of the other scope, laid into the "
                    + "scope read, come in as the objects of the edges").containsExactly(
                        OWN + "gs-ghost unresolved -", OWN + "gs-shadow resolved foreign",
                        OWN + "gs-shadow/s resolved foreign");
            } finally {
                DatabaseResource.execute("DELETE FROM documents.document WHERE slug = 'gs-shadow'");
                QueryExpandGuardIT.seeded(TENANT, PRIVATE_ID, "gs-shadow", "foreign", List.of());
            }
            assertThat(outgoing()).as("taken out again, neither stands").containsExactlyElementsOf(kept);

            QueryExpandGuardIT.edges(TENANT, PRIVATE_ID, "gs-twin", List.of());
            QueryExpandGuardIT.edges(TENANT, scopeId, "gs-twin", List.of(OWN + "gs-target"));
            try {
                assertThat(incoming()).as("RED STATE: the same edge in the scope read comes in, with its source as "
                    + "the object").containsExactly(OWN + "gs-own/s", OWN + "gs-twin/s");
            } finally {
                QueryExpandGuardIT.edges(TENANT, scopeId, "gs-twin", List.of());
                QueryExpandGuardIT.edges(TENANT, PRIVATE_ID, "gs-twin", List.of(OWN + "gs-target"));
            }
            QueryExpandGuardIT.moveTenant(scopeId, "gs-stranger", TENANT);
            QueryExpandGuardIT.moveTenant(scopeId, "gs-ghost", TENANT);
            try {
                assertThat(incoming()).as("RED STATE: the edge of the other tenant, moved into the tenant of the "
                    + "call, comes in").containsExactly(OWN + "gs-own/s", OWN + "gs-stranger/s");
                assertThat(outgoing()).as("RED STATE: and the document of the other tenant comes in as the object")
                    .containsExactly(OWN + "gs-ghost resolved foreign", OWN + "gs-shadow unresolved -",
                        OWN + "gs-shadow/s unresolved -");
            } finally {
                QueryExpandGuardIT.moveTenant(scopeId, "gs-stranger", OTHER_TENANT);
                QueryExpandGuardIT.moveTenant(scopeId, "gs-ghost", OTHER_TENANT);
            }
            assertThat(incoming()).as("taken out again, the own edge alone").containsExactly(OWN + "gs-own/s");
            assertThat(outgoing()).as("and no object").containsExactlyElementsOf(kept);
        } finally {
            DatabaseResource.execute("DELETE FROM documents.document WHERE slug IN ('gs-target', 'gs-own', 'gs-twin', "
                + "'gs-stranger', 'gs-ghost', 'gs-shadow')");
        }
    }

    @Test
    void a_selection_of_a_relation_shows_no_tag_no_state_and_no_sum_of_another_tenant() {
        String scopeId = DatabaseResource.scope(MEMBERS);
        QueryExpandGuardIT.seeded(TENANT, scopeId, "gm-target", "own", List.of());
        QueryExpandGuardIT.seeded(TENANT, scopeId, "gm-from", "own", List.of(MEMBERS_OWN + "gm-target",
            MEMBERS_OWN + "gm-target/s"));
        String target = "(SELECT d.id FROM documents.document d WHERE d.tenant_id = '" + TENANT + "' AND d.scope_id = '"
            + scopeId + "' AND d.slug = 'gm-target')";
        String section = "(SELECT s.id FROM documents.section s WHERE s.document_id = " + target + " AND s.slug = 's')";
        DatabaseResource.execute(
            "INSERT INTO documents.tag_attachment (id, tenant_id, scope_id, document_id, section_id, token, created_at) "
                + "VALUES (gen_random_uuid(), '" + OTHER_TENANT + "', '" + scopeId + "', " + target + ", NULL, '"
                + FOREIGN_TAG + "', now()) ON CONFLICT DO NOTHING",
            "INSERT INTO documents.tag_attachment (id, tenant_id, scope_id, document_id, section_id, token, created_at) "
                + "VALUES (gen_random_uuid(), '" + OTHER_TENANT + "', '" + scopeId + "', NULL, " + section + ", '"
                + FOREIGN_TAG + "', now()) ON CONFLICT DO NOTHING",
            machine(scopeId, target + ", NULL"),
            machine(scopeId, "NULL, " + section),
            "INSERT INTO documents.section (id, tenant_id, scope_id, document_id, slug, ordinal, title, body, "
                + "language_effective, availability, protected, existence, version, conflict_token, created_at, "
                + "updated_at) SELECT gen_random_uuid(), '" + OTHER_TENANT + "', '" + scopeId + "', " + target
                + ", 'foreign', 2, 't', 'bbbb', 'en', 'active', false, 'live', 1, now(), now(), now() WHERE NOT EXISTS "
                + "(SELECT 1 FROM documents.section x WHERE x.document_id = " + target + " AND x.slug = 'foreign')");
        List<String> own = List.of(MEMBERS_OWN + "gm-target tags=[] state=absent sections=1",
            MEMBERS_OWN + "gm-target/s tags=[] state=absent sections=-");
        try {
            assertThat(DatabaseResource.asRuntime(OTHER_TENANT, OTHER_MEMBER, "SELECT count(*) FROM tag_attachment "
                + "WHERE scope_id = '" + scopeId + "'")).as("RED STATE: bound to the other tenant, the runtime role "
                + "reads its two tags on the objects of the scope read").isEqualTo(2L);
            assertThat(DatabaseResource.asRuntime(OTHER_TENANT, OTHER_MEMBER, "SELECT count(*) FROM machine_field "
                + "WHERE scope_id = '" + scopeId + "'")).as("RED STATE: and its two machine fields").isEqualTo(2L);
            assertThat(DatabaseResource.asRuntime(OTHER_TENANT, OTHER_MEMBER, "SELECT count(*) FROM section WHERE "
                + "scope_id = '" + scopeId + "'")).as("RED STATE: and its section on the document").isEqualTo(1L);
            assertThat(members()).as("the objects at the other end carry their own tags, states and sums alone")
                .containsExactlyElementsOf(own);

            moveMembers(scopeId, TENANT);
            try {
                assertThat(members()).as("RED STATE: in the tenant of the call, the tags, the states and the section "
                    + "come in").containsExactly(
                        MEMBERS_OWN + "gm-target tags=[" + FOREIGN_TAG + "] state=present sections=2",
                        MEMBERS_OWN + "gm-target/s tags=[" + FOREIGN_TAG + "] state=present sections=-");
            } finally {
                moveMembers(scopeId, OTHER_TENANT);
            }
            assertThat(members()).as("moved back, they are out again").containsExactlyElementsOf(own);
        } finally {
            DatabaseResource.execute("DELETE FROM documents.document WHERE slug IN ('gm-target', 'gm-from')");
        }
    }

    /** The sources of the incoming edges of gs-target under {@code select=*}, each with its object, which must be it. */
    private static List<String> incoming() {
        JsonPath page = call("gs-target", "incoming(levels=1;select=*)", SCOPE);
        List<Map<String, Object>> edges = page.getList("objects[0].expanded.incoming.edges");
        for (Map<String, Object> edge : edges) {
            @SuppressWarnings("unchecked")
            Map<String, Object> object = (Map<String, Object>) edge.get("object");
            assertThat(object).as("the source shown: " + edge).isNotNull();
            assertThat(object.get("address")).isEqualTo(edge.get("source"));
            assertThat(object).as("select=* leaves out nothing").doesNotContainKey("omitted");
        }
        assertThat(page.getLong("objects[0].expanded.incoming.remaining")).as("nothing counted beyond them").isZero();
        return edges.stream().map(edge -> (String) edge.get("source")).toList();
    }

    /** The outgoing edges of gs-target under {@code select=title}, each as {@code target state title}. */
    private static List<String> outgoing() {
        JsonPath page = call("gs-target", "outgoing(levels=1;select=title)", SCOPE);
        List<Map<String, Object>> edges = page.getList("objects[0].expanded.outgoing.edges");
        return edges.stream().map(edge -> {
            @SuppressWarnings("unchecked")
            Map<String, Object> object = (Map<String, Object>) edge.get("object");
            return edge.get("target") + " " + edge.get("state") + " " + (object == null ? "-"
                : ((Map<?, ?>) object.get("fields")).get("title"));
        }).toList();
    }

    /**
     * The objects at the outgoing edges of gm-from under a selection of the
     * tags, the state and the sums, each as {@code address tags=[..]
     * state=.. sections=..}, {@code -} where it carries no sums.
     */
    private static List<String> members() {
        JsonPath page = call("gm-from", "outgoing(levels=1;select=tags,derived_summary_state,totals)", MEMBERS);
        List<Map<String, Object>> edges = page.getList("objects[0].expanded.outgoing.edges");
        return edges.stream().map(edge -> {
            @SuppressWarnings("unchecked")
            Map<String, Object> object = (Map<String, Object>) edge.get("object");
            assertThat(object).as("the object shown: " + edge).isNotNull();
            Map<?, ?> fields = (Map<?, ?>) object.get("fields");
            Object totals = fields.get("totals");
            return object.get("address") + " tags=" + fields.get("tags") + " state="
                + fields.get("derived_summary_state") + " sections="
                + (totals == null ? "-" : ((Map<?, ?>) totals).get("section_count"));
        }).toList();
    }

    private static JsonPath call(String slug, String expand, String scope) {
        Response answer = given().queryParam("target", "document").queryParam("filter", "slug eq '" + slug + "'")
            .queryParam("expand", expand).get("/api/" + scope + "/default");
        assertThat(answer.statusCode()).as(answer.asString()).isEqualTo(200);
        return answer.jsonPath();
    }

    /** The statement that lays down, past every policy, a machine summary of the other tenant on {@code owners}. */
    private static String machine(String scopeId, String owners) {
        return "INSERT INTO documents.machine_field (id, tenant_id, scope_id, document_id, section_id, name, value, "
            + "written_by, model, node, witnessed, input_version, written_at) VALUES (gen_random_uuid(), '"
            + OTHER_TENANT + "', '" + scopeId + "', " + owners + ", 'summary', '\"foreign\"'::jsonb, 'other', 'm', "
            + "NULL, false, 1, now()) ON CONFLICT DO NOTHING";
    }

    /** Moves the tags, the machine fields and the section foreign of the scope {@code scopeId} into {@code tenant}. */
    private static void moveMembers(String scopeId, String tenant) {
        DatabaseResource.execute("UPDATE documents.tag_attachment SET tenant_id = '" + tenant + "' WHERE scope_id = '"
                + scopeId + "' AND token = '" + FOREIGN_TAG + "'",
            "UPDATE documents.machine_field SET tenant_id = '" + tenant + "' WHERE scope_id = '" + scopeId + "'",
            "UPDATE documents.section SET tenant_id = '" + tenant + "' WHERE scope_id = '" + scopeId
                + "' AND slug = 'foreign'");
    }
}
