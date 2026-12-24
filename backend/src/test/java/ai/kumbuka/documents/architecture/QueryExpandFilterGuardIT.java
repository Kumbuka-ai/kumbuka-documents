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
 * The guard of the filter of a relation of {@code expand} (REA-0001 S8, S9;
 * the concept of the documents, section 5), observed red on every build: an
 * expansion with a filter shows and counts no edge, no object, no tag, no
 * state of a summary and no sum of another scope or of another tenant, and a
 * filter makes no object of another scope or tenant countable through
 * {@code remaining}. The filter is held in the statements that count and read
 * the edges, as a condition over the object at the other end -- its document,
 * its section, their tags and machine fields, and the redirects --, every
 * subquery bound to the scope read and the tenant by the ORM and the tenant
 * policy. The database keeps none of the foreign rows out of a read of the
 * runtime role by the scope, so each red state first shows that the runtime
 * role reads them, and then that they come in once they stand in the scope
 * and the tenant read; each is taken out again.
 *
 * <p>Edges and objects. Of another scope: an edge whose source meets the
 * filter, laid down in the scope read, comes into {@code edges}; a document
 * and its section meeting the filter at the paths edges name come in as
 * their objects once laid into the scope read. Of another tenant: an edge
 * moved into the tenant of the call comes in, and so does a document meeting
 * the filter at the path an edge names.
 *
 * <p>Tags, states of the summary and sums. Of another tenant, on the objects
 * of the scope read at the other end of the edges: a tag makes them meet a
 * filter on the tags, a machine field a filter on
 * {@code derived_summary_state}, and a section comes into their
 * {@code totals}, each once moved into the tenant of the call. Of another
 * scope: the foreign keys of V3 and V6 on owner and scope admit no tag, no
 * machine field and no section of another scope on an object of the scope
 * read, so the case that can be built is an object of another scope with
 * its own tag, summary and section
 * at the path an edge names. A document of the scope the writer does not see
 * and its section, each with a tag and a machine summary, the document with
 * two sections, meet neither the filter on the tags nor the one on the state
 * of the summary, and a filter the document meets with {@code select=totals}
 * shows no edge either; laid into the scope read, both meet both filters and
 * {@code totals} counts the two sections. That half rests on the binding of
 * the statements of the edges to the scope, and on the binding of the reads
 * of the tags and the sums to the scope, which the guards of the filter and
 * of the totals of a page show red as well ({@link QueryGuardIT},
 * {@link QuerySectionGuardIT}).
 *
 * <p>{@code remaining}. Five objects of another scope and tenant that meet
 * the filter, behind 200 of the scope read, are counted in {@code remaining}
 * once they stand in the scope and the tenant read.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
class QueryExpandFilterGuardIT {

    private static final String SCOPE = "guard-query-expand-filter";
    private static final String OWN = "documents://" + SCOPE + "/default/";
    private static final String MEMBERS = "guard-query-expand-filter-members";
    private static final String MEMBERS_OWN = "documents://" + MEMBERS + "/default/";
    private static final String SCOPES = "guard-query-expand-filter-scopes";
    private static final String SCOPES_OWN = "documents://" + SCOPES + "/default/";
    private static final String FAR_TAG = "guard:far";
    private static final String BUDGET = "guard-query-expand-filter-budget";
    private static final String BUDGET_OWN = "documents://" + BUDGET + "/default/";
    private static final String FOREIGN_TAG = "guard:foreign";
    private static final String MATCH = "title eq 'match'";

    @Test
    void a_filter_of_a_relation_shows_and_counts_no_edge_and_no_object_of_another_scope_or_tenant() {
        String scopeId = DatabaseResource.scope(SCOPE);
        QueryExpandGuardIT.seeded(TENANT, scopeId, "gf-target", "own", List.of(OWN + "gf-ghost", OWN + "gf-shadow",
            OWN + "gf-shadow/s"));
        QueryExpandGuardIT.seeded(TENANT, scopeId, "gf-own", "match", List.of(OWN + "gf-target"));
        QueryExpandGuardIT.seeded(TENANT, scopeId, "gf-twin", "match", List.of());
        QueryExpandGuardIT.seeded(TENANT, PRIVATE_ID, "gf-twin", "match", List.of(OWN + "gf-target"));
        QueryExpandGuardIT.seeded(OTHER_TENANT, scopeId, "gf-stranger", "match", List.of(OWN + "gf-target"));
        QueryExpandGuardIT.seeded(OTHER_TENANT, scopeId, "gf-ghost", "match", List.of());
        QueryExpandGuardIT.seeded(TENANT, PRIVATE_ID, "gf-shadow", "match", List.of());
        try {
            assertThat(DatabaseResource.asRuntime(TENANT, WRITER, "SELECT count(*) FROM edge WHERE scope_id = '"
                + PRIVATE_ID + "' AND target_address = '" + OWN + "gf-target'"))
                .as("RED STATE: the runtime role, bound to the tenant and the writer, reads the edge of a scope the "
                    + "writer does not see").isEqualTo(1L);
            assertThat(DatabaseResource.asRuntime(OTHER_TENANT, OTHER_MEMBER, "SELECT count(*) FROM edge WHERE "
                + "scope_id = '" + scopeId + "' AND target_address = '" + OWN + "gf-target'"))
                .as("RED STATE: and bound to the other tenant, the edge of that tenant in the scope read")
                .isEqualTo(1L);
            assertThat(DatabaseResource.asRuntime(TENANT, WRITER, "SELECT count(*) FROM section s JOIN document d ON "
                + "d.id = s.document_id WHERE d.scope_id = '" + PRIVATE_ID + "' AND d.slug = 'gf-shadow' AND "
                + "s.title = 'match' AND d.title = 'match'")).as("RED STATE: and the document and the section of a "
                + "scope the writer does not see, meeting the filter, at the paths edges name").isEqualTo(1L);
            assertThat(DatabaseResource.asRuntime(OTHER_TENANT, OTHER_MEMBER, "SELECT count(*) FROM document WHERE "
                + "scope_id = '" + scopeId + "' AND slug = 'gf-ghost' AND title = 'match'"))
                .as("RED STATE: and bound to the other tenant, the document of that tenant meeting the filter at the "
                    + "path an edge names").isEqualTo(1L);

            assertThat(incoming()).as("the scope and the tenant read give their own edge alone, counted alone")
                .containsExactly(OWN + "gf-own/s");
            assertThat(outgoing()).as("no object of the other scope or tenant meets the filter: no edge is shown")
                .isEmpty();

            QueryExpandGuardIT.edges(TENANT, PRIVATE_ID, "gf-twin", List.of());
            QueryExpandGuardIT.edges(TENANT, scopeId, "gf-twin", List.of(OWN + "gf-target"));
            try {
                assertThat(incoming()).as("RED STATE: the same edge in the scope read comes in, its source meeting "
                    + "the filter").containsExactly(OWN + "gf-own/s", OWN + "gf-twin/s");
            } finally {
                QueryExpandGuardIT.edges(TENANT, scopeId, "gf-twin", List.of());
                QueryExpandGuardIT.edges(TENANT, PRIVATE_ID, "gf-twin", List.of(OWN + "gf-target"));
            }
            DatabaseResource.execute("DELETE FROM documents.document WHERE slug = 'gf-shadow'");
            QueryExpandGuardIT.seeded(TENANT, scopeId, "gf-shadow", "match", List.of());
            QueryExpandGuardIT.moveTenant(scopeId, "gf-stranger", TENANT);
            QueryExpandGuardIT.moveTenant(scopeId, "gf-ghost", TENANT);
            try {
                assertThat(incoming()).as("RED STATE: the edge of the other tenant, moved into the tenant of the "
                    + "call, comes in").containsExactly(OWN + "gf-own/s", OWN + "gf-stranger/s");
                assertThat(outgoing()).as("RED STATE: the objects laid into the scope and moved into the tenant read "
                    + "meet the filter and come in").containsExactly(OWN + "gf-ghost resolved match",
                    OWN + "gf-shadow resolved match", OWN + "gf-shadow/s resolved match");
            } finally {
                QueryExpandGuardIT.moveTenant(scopeId, "gf-stranger", OTHER_TENANT);
                QueryExpandGuardIT.moveTenant(scopeId, "gf-ghost", OTHER_TENANT);
                DatabaseResource.execute("DELETE FROM documents.document WHERE slug = 'gf-shadow'");
                QueryExpandGuardIT.seeded(TENANT, PRIVATE_ID, "gf-shadow", "match", List.of());
            }
            assertThat(incoming()).as("taken out again, the own edge alone").containsExactly(OWN + "gf-own/s");
            assertThat(outgoing()).as("and no object").isEmpty();
        } finally {
            DatabaseResource.execute("DELETE FROM documents.document WHERE slug IN ('gf-target', 'gf-own', 'gf-twin', "
                + "'gf-stranger', 'gf-ghost', 'gf-shadow')");
        }
    }

    @Test
    void a_filter_of_a_relation_meets_no_tag_no_state_and_no_sum_of_another_tenant() {
        String scopeId = DatabaseResource.scope(MEMBERS);
        QueryExpandGuardIT.seeded(TENANT, scopeId, "gfm-target", "own", List.of());
        QueryExpandGuardIT.seeded(TENANT, scopeId, "gfm-from", "own", List.of(MEMBERS_OWN + "gfm-target",
            MEMBERS_OWN + "gfm-target/s"));
        String target = "(SELECT d.id FROM documents.document d WHERE d.tenant_id = '" + TENANT + "' AND d.scope_id = '"
            + scopeId + "' AND d.slug = 'gfm-target')";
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
        String tagged = "tags/any(t: t eq '" + FOREIGN_TAG + "')";
        String summarised = "derived_summary_state ne 'absent'";
        try {
            assertThat(DatabaseResource.asRuntime(OTHER_TENANT, OTHER_MEMBER, "SELECT count(*) FROM tag_attachment "
                + "WHERE scope_id = '" + scopeId + "'")).as("RED STATE: bound to the other tenant, the runtime role "
                + "reads its two tags on the objects of the scope read").isEqualTo(2L);
            assertThat(DatabaseResource.asRuntime(OTHER_TENANT, OTHER_MEMBER, "SELECT count(*) FROM machine_field "
                + "WHERE scope_id = '" + scopeId + "'")).as("RED STATE: and its two machine fields").isEqualTo(2L);
            assertThat(reached(tagged)).as("no tag of the other tenant meets the filter").isEmpty();
            assertThat(reached(summarised)).as("no summary of the other tenant meets the filter").isEmpty();
            assertThat(sums()).as("the sums of the object shown count its own section alone")
                .containsExactly(MEMBERS_OWN + "gfm-target sections=1");

            moveMembers(scopeId, TENANT);
            try {
                assertThat(reached(tagged)).as("RED STATE: in the tenant of the call, the tags meet the filter")
                    .containsExactly(MEMBERS_OWN + "gfm-target", MEMBERS_OWN + "gfm-target/s");
                assertThat(reached(summarised)).as("RED STATE: and the summaries")
                    .containsExactly(MEMBERS_OWN + "gfm-target", MEMBERS_OWN + "gfm-target/s");
                assertThat(sums()).as("RED STATE: and the section comes into the sums")
                    .containsExactly(MEMBERS_OWN + "gfm-target sections=2");
            } finally {
                moveMembers(scopeId, OTHER_TENANT);
            }
            assertThat(reached(tagged)).as("moved back, they are out again").isEmpty();
            assertThat(reached(summarised)).isEmpty();
            assertThat(sums()).containsExactly(MEMBERS_OWN + "gfm-target sections=1");
        } finally {
            DatabaseResource.execute("DELETE FROM documents.document WHERE slug IN ('gfm-target', 'gfm-from')");
        }
    }

    @Test
    void a_filter_of_a_relation_meets_no_tag_no_state_and_no_sum_of_another_scope() {
        String scopeId = DatabaseResource.scope(SCOPES);
        QueryExpandGuardIT.seeded(TENANT, scopeId, "gfs-from", "own", List.of(SCOPES_OWN + "gfs-far",
            SCOPES_OWN + "gfs-far/s"));
        far(PRIVATE_ID);
        String tagged = "tags/any(t: t eq '" + FAR_TAG + "')";
        String summarised = "derived_summary_state ne 'absent'";
        String sums = "title eq 'far' and slug eq 'gfs-far';select=totals";
        try {
            assertThat(DatabaseResource.asRuntime(TENANT, WRITER, "SELECT count(*) FROM tag_attachment WHERE scope_id = '"
                + PRIVATE_ID + "' AND token = '" + FAR_TAG + "'")).as("RED STATE: the runtime role, bound to the tenant "
                + "and the writer, reads the two tags of the document and its section of a scope the writer does not "
                + "see").isEqualTo(2L);
            assertThat(DatabaseResource.asRuntime(TENANT, WRITER, "SELECT count(*) FROM machine_field m JOIN document d "
                + "ON d.scope_id = m.scope_id AND (m.document_id = d.id OR m.section_id IN (SELECT s.id FROM section s "
                + "WHERE s.document_id = d.id)) WHERE d.scope_id = '" + PRIVATE_ID + "' AND d.slug = 'gfs-far'"))
                .as("RED STATE: and their two machine summaries").isEqualTo(2L);
            assertThat(DatabaseResource.asRuntime(TENANT, WRITER, "SELECT count(*) FROM section s JOIN document d ON "
                + "d.id = s.document_id WHERE d.scope_id = '" + PRIVATE_ID + "' AND d.slug = 'gfs-far'"))
                .as("RED STATE: and the two sections of the document").isEqualTo(2L);
            assertThat(farReached(tagged)).as("no tag of the other scope meets the filter").isEmpty();
            assertThat(farReached(summarised)).as("no summary of the other scope meets the filter").isEmpty();
            assertThat(farReached(sums)).as("no document of the other scope is shown with its sums").isEmpty();

            DatabaseResource.execute("DELETE FROM documents.document WHERE scope_id = '" + PRIVATE_ID
                + "' AND slug = 'gfs-far'");
            far(scopeId);
            try {
                assertThat(farReached(tagged)).as("RED STATE: laid into the scope read, the document and its section "
                    + "meet the filter on the tags").containsExactly(SCOPES_OWN + "gfs-far", SCOPES_OWN + "gfs-far/s");
                assertThat(farReached(summarised)).as("RED STATE: and the filter on the state of the summary")
                    .containsExactly(SCOPES_OWN + "gfs-far", SCOPES_OWN + "gfs-far/s");
                assertThat(farSums(sums)).as("RED STATE: and the document is shown with the sums of its two sections")
                    .containsExactly(SCOPES_OWN + "gfs-far sections=2");
            } finally {
                DatabaseResource.execute("DELETE FROM documents.document WHERE scope_id = '" + scopeId
                    + "' AND slug = 'gfs-far'");
                far(PRIVATE_ID);
            }
            assertThat(farReached(tagged)).as("taken out again, no edge").isEmpty();
            assertThat(farReached(summarised)).isEmpty();
            assertThat(farReached(sums)).isEmpty();
        } finally {
            DatabaseResource.execute("DELETE FROM documents.document WHERE slug IN ('gfs-from', 'gfs-far') AND "
                + "scope_id IN ('" + scopeId + "', '" + PRIVATE_ID + "')");
        }
    }

    @Test
    void a_filter_of_a_relation_makes_no_object_of_another_scope_or_tenant_countable_through_remaining() {
        String scopeId = DatabaseResource.scope(BUDGET);
        QueryExpandGuardIT.seeded(TENANT, scopeId, "gfb-from", "own", List.of());
        DatabaseResource.execute(
            documents(TENANT, scopeId, "gfb-m", 0, 199),
            documents(TENANT, PRIVATE_ID, "gfb-f", 0, 2),
            documents(OTHER_TENANT, scopeId, "gfb-f", 3, 4),
            edges(scopeId, "gfb-m", 0, 199),
            edges(scopeId, "gfb-f", 0, 4));
        try {
            assertThat(DatabaseResource.asRuntime(TENANT, WRITER, "SELECT count(*) FROM document WHERE scope_id = '"
                + PRIVATE_ID + "' AND slug LIKE 'gfb-f%' AND title = 'match'")).as("RED STATE: the runtime role reads "
                + "the three documents of a scope the writer does not see at paths the edges name").isEqualTo(3L);
            assertThat(DatabaseResource.asRuntime(OTHER_TENANT, OTHER_MEMBER, "SELECT count(*) FROM document WHERE "
                + "scope_id = '" + scopeId + "' AND slug LIKE 'gfb-f%' AND title = 'match'")).as("RED STATE: and "
                + "bound to the other tenant, the two of that tenant").isEqualTo(2L);
            JsonPath page = budget();
            assertThat(page.getList("objects[0].expanded.outgoing.edges")).as("the 200 own objects").hasSize(200);
            assertThat(page.getLong("objects[0].expanded.outgoing.remaining")).as("and nothing counted beyond them")
                .isZero();

            DatabaseResource.execute("UPDATE documents.document SET scope_id = '" + scopeId + "' WHERE scope_id = '"
                + PRIVATE_ID + "' AND slug LIKE 'gfb-f%'", "UPDATE documents.document SET tenant_id = '" + TENANT
                + "' WHERE scope_id = '" + scopeId + "' AND slug LIKE 'gfb-f%'");
            try {
                JsonPath leaked = budget();
                assertThat(leaked.getList("objects[0].expanded.outgoing.edges")).hasSize(200);
                assertThat(leaked.getLong("objects[0].expanded.outgoing.remaining")).as("RED STATE: in the scope and "
                    + "the tenant read, the five objects meet the filter and are counted in remaining").isEqualTo(5L);
            } finally {
                DatabaseResource.execute("UPDATE documents.document SET tenant_id = '" + OTHER_TENANT + "' WHERE "
                    + "scope_id = '" + scopeId + "' AND slug IN ('gfb-f003', 'gfb-f004')",
                    "UPDATE documents.document SET scope_id = '" + PRIVATE_ID + "' WHERE scope_id = '" + scopeId
                        + "' AND slug IN ('gfb-f000', 'gfb-f001', 'gfb-f002')");
            }
            assertThat(budget().getLong("objects[0].expanded.outgoing.remaining")).as("taken out again, none counted")
                .isZero();
        } finally {
            DatabaseResource.execute("DELETE FROM documents.document WHERE slug = 'gfb-from' OR slug LIKE 'gfb-m%' "
                + "OR slug LIKE 'gfb-f%'");
        }
    }

    /** The sources of the incoming edges of gf-target under the filter, each with its object, which must be it. */
    private static List<String> incoming() {
        JsonPath page = call(SCOPE, "gf-target", "incoming(levels=1;filter=" + MATCH + ")");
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

    /** The outgoing edges of gf-target under the filter, each as {@code target state title}. */
    private static List<String> outgoing() {
        JsonPath page = call(SCOPE, "gf-target", "outgoing(levels=1;filter=" + MATCH + ")");
        assertThat(page.getLong("objects[0].expanded.outgoing.remaining")).as("nothing counted beyond them").isZero();
        List<Map<String, Object>> edges = page.getList("objects[0].expanded.outgoing.edges");
        return edges.stream().map(edge -> {
            @SuppressWarnings("unchecked")
            Map<String, Object> object = (Map<String, Object>) edge.get("object");
            assertThat(object).as("an edge under a filter shows its object: " + edge).isNotNull();
            return edge.get("target") + " " + edge.get("state") + " " + ((Map<?, ?>) object.get("fields")).get("title");
        }).toList();
    }

    /** The addresses of the objects at the outgoing edges of gfm-from under {@code filter}. */
    private static List<String> reached(String filter) {
        JsonPath page = call(MEMBERS, "gfm-from", "outgoing(levels=1;filter=" + filter + ")");
        assertThat(page.getLong("objects[0].expanded.outgoing.remaining")).as("nothing counted beyond them").isZero();
        return page.getList("objects[0].expanded.outgoing.edges.object.address");
    }

    /** The documents at the outgoing edges of gfm-from under a filter on the title, with their sums. */
    private static List<String> sums() {
        JsonPath page = call(MEMBERS, "gfm-from", "outgoing(levels=1;filter=title eq 'own' and slug eq "
            + "'gfm-target';select=totals)");
        List<Map<String, Object>> objects = page.getList("objects[0].expanded.outgoing.edges.object");
        return objects.stream().map(object -> object.get("address") + " sections="
            + ((Map<?, ?>) ((Map<?, ?>) object.get("fields")).get("totals")).get("section_count")).toList();
    }

    /**
     * Lays down, past every policy, in the scope {@code scopeId} of the
     * tenant read, the document gfs-far titled far with its sections s and
     * t, a tag and a machine summary on the document and on the section s.
     */
    private static void far(String scopeId) {
        QueryExpandGuardIT.seeded(TENANT, scopeId, "gfs-far", "far", List.of());
        String document = "(SELECT d.id FROM documents.document d WHERE d.tenant_id = '" + TENANT
            + "' AND d.scope_id = '" + scopeId + "' AND d.slug = 'gfs-far')";
        String section = "(SELECT s.id FROM documents.section s WHERE s.document_id = " + document
            + " AND s.slug = 's')";
        DatabaseResource.execute(
            "INSERT INTO documents.section (id, tenant_id, scope_id, document_id, slug, ordinal, title, body, "
                + "language_effective, availability, protected, existence, version, conflict_token, created_at, "
                + "updated_at) VALUES (gen_random_uuid(), '" + TENANT + "', '" + scopeId + "', " + document
                + ", 't', 2, 'far', 'bbbb', 'en', 'active', false, 'live', 1, now(), now(), now())",
            "INSERT INTO documents.tag_attachment (id, tenant_id, scope_id, document_id, section_id, token, created_at) "
                + "VALUES (gen_random_uuid(), '" + TENANT + "', '" + scopeId + "', " + document + ", NULL, '"
                + FAR_TAG + "', now())",
            "INSERT INTO documents.tag_attachment (id, tenant_id, scope_id, document_id, section_id, token, created_at) "
                + "VALUES (gen_random_uuid(), '" + TENANT + "', '" + scopeId + "', NULL, " + section + ", '"
                + FAR_TAG + "', now())",
            summary(scopeId, document + ", NULL"),
            summary(scopeId, "NULL, " + section));
    }

    /** The statement that lays down, past every policy, a machine summary of the tenant read on {@code owners}. */
    private static String summary(String scopeId, String owners) {
        return "INSERT INTO documents.machine_field (id, tenant_id, scope_id, document_id, section_id, name, value, "
            + "written_by, model, node, witnessed, input_version, written_at) VALUES (gen_random_uuid(), '"
            + TENANT + "', '" + scopeId + "', " + owners + ", 'summary', '\"far\"'::jsonb, 'writer', 'm', "
            + "NULL, false, 1, now())";
    }

    /** The addresses of the objects at the outgoing edges of gfs-from under {@code options}, nothing beyond them. */
    private static List<String> farReached(String options) {
        JsonPath page = call(SCOPES, "gfs-from", "outgoing(levels=1;filter=" + options + ")");
        assertThat(page.getLong("objects[0].expanded.outgoing.remaining")).as("nothing counted beyond them").isZero();
        return page.getList("objects[0].expanded.outgoing.edges.object.address");
    }

    /** The documents at the outgoing edges of gfs-from under {@code options}, with their sums. */
    private static List<String> farSums(String options) {
        JsonPath page = call(SCOPES, "gfs-from", "outgoing(levels=1;filter=" + options + ")");
        List<Map<String, Object>> objects = page.getList("objects[0].expanded.outgoing.edges.object");
        return objects.stream().map(object -> object.get("address") + " sections="
            + ((Map<?, ?>) ((Map<?, ?>) object.get("fields")).get("totals")).get("section_count")).toList();
    }

    /** The outgoing edges of gfb-from under the filter. */
    private static JsonPath budget() {
        return call(BUDGET, "gfb-from", "outgoing(levels=1;filter=" + MATCH + ")");
    }

    private static JsonPath call(String scope, String slug, String expand) {
        Response answer = given().queryParam("target", "document").queryParam("filter", "slug eq '" + slug + "'")
            .queryParam("expand", expand).get("/api/" + scope + "/default");
        assertThat(answer.statusCode()).as(answer.asString()).isEqualTo(200);
        return answer.jsonPath();
    }

    /**
     * The statement that lays down, past every policy, the live documents
     * {@code prefix}{@code from} to {@code prefix}{@code to}, three digits
     * each, titled {@code match}, in the scope {@code scopeId} of
     * {@code tenant}.
     */
    private static String documents(String tenant, String scopeId, String prefix, int from, int to) {
        return "INSERT INTO documents.document (id, tenant_id, scope_id, folder, slug, title, purpose, language, "
            + "existence, version, conflict_token, created_at, updated_at) SELECT gen_random_uuid(), '" + tenant
            + "', '" + scopeId + "', 'default', '" + prefix + "' || lpad(g::text, 3, '0'), 'match', 'p', 'en', "
            + "'live', 1, now(), now(), now() FROM generate_series(" + from + ", " + to + ") g";
    }

    /**
     * The statement that lays down, past every policy, one edge from the
     * section s of gfb-from to each of {@code prefix}{@code from} to
     * {@code prefix}{@code to} of the scope read.
     */
    private static String edges(String scopeId, String prefix, int from, int to) {
        String section = "(SELECT s.id FROM documents.section s JOIN documents.document d ON d.id = s.document_id"
            + " WHERE d.tenant_id = '" + TENANT + "' AND d.scope_id = '" + scopeId + "' AND d.slug = 'gfb-from')";
        return "INSERT INTO documents.edge (id, tenant_id, scope_id, document_id, section_id, origin, "
            + "field_definition_id, target_address, target_scope, state, created_at) SELECT gen_random_uuid(), '"
            + TENANT + "', '" + scopeId + "', NULL, " + section + ", 'prose', NULL, '" + BUDGET_OWN + prefix
            + "' || lpad(g::text, 3, '0'), '" + BUDGET + "', 'resolved', now() FROM generate_series(" + from + ", "
            + to + ") g";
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
