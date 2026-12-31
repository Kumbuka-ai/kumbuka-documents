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
import ai.kumbuka.documents.contract.OutlineCalls.Surface;
import ai.kumbuka.documents.platform.CallerPermissions;
import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import io.quarkus.test.security.TestSecurity;
import io.restassured.path.json.JsonPath;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import static ai.kumbuka.documents.contract.EdgeCalls.OWN;
import static ai.kumbuka.documents.contract.LifecycleCalls.answered;
import static ai.kumbuka.documents.contract.LifecycleCalls.trash;
import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * A document in the trash in the listing and among the edges, on REST and on
 * MCP, against the running service and PostgreSQL under the real roles (C22.3;
 * the sections concept, section 13, "The trash"): query leaves it out, also
 * across the boundary of a page -- one document a page, the trashed one laid
 * down between two live ones --, and the cursor of the page before it leads to
 * the live one after it; an edge out of it, or out of one of its sections, no
 * longer counts among the incoming edges of its target, document or section;
 * its outgoing edges stay in its own refs, and the stored edges stay as they
 * were.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
class TrashListingIT {

    @Test
    void query_leaves_a_document_in_the_trash_out_across_the_pages_on_rest() {
        listing(Surface.REST);
    }

    @Test
    void query_leaves_a_document_in_the_trash_out_across_the_pages_on_mcp() {
        listing(Surface.MCP);
    }

    /**
     * The three documents are the newest of the folder, laid down one after
     * the other, so that by creation time descending they head the listing:
     * the first page holds the last one, and the page after it the first one,
     * the trashed one between them left out.
     */
    private static void listing(Surface surface) {
        String first = "listing-a-" + name(surface);
        String trashed = "listing-b-" + name(surface);
        String last = "listing-c-" + name(surface);
        SectionCalls.document(first);
        String token = SectionCalls.document(trashed).getString("conflict_token");
        SectionCalls.document(last);
        JsonPath before = page(surface, Optional.empty());
        assertThat(slugs(before)).as("before the trash, the newest document leads").containsExactly(last);
        assertThat(slugs(page(surface, Optional.of(before.getString("next_cursor")))))
            .as("before the trash, the page after it holds the document trashed next").containsExactly(trashed);
        answered(surface, trash(surface, trashed, token));

        JsonPath one = page(surface, Optional.empty());
        assertThat(slugs(one)).containsExactly(last);
        String cursor = one.getString("next_cursor");
        assertThat(cursor).as("more live documents follow").isNotBlank();
        JsonPath two = page(surface, Optional.of(cursor));
        assertThat(slugs(two)).as("the page after the last one skips the document in the trash")
            .containsExactly(first);

        List<String> listed = everyListed();
        assertThat(listed).contains(MoveCalls.address(first), MoveCalls.address(last))
            .doesNotContain(MoveCalls.address(trashed));
        assertThat(listed).as("every live document of the folder, and none in the trash").hasSize((int)
            SectionCalls.count("SELECT count(*) FROM document WHERE scope_id = '" + DatabaseResource.VISIBLE_ID
                + "' AND folder = 'default' AND existence = 'live'"));
        assertThat(SectionCalls.count("SELECT count(*) FROM document WHERE slug = '" + trashed
            + "' AND existence = 'trashed'")).as("the document stands, in the trash").isEqualTo(1);
    }

    @Test
    void the_edges_out_of_a_document_in_the_trash_leave_the_incoming_edges_of_their_target_on_rest() {
        edges(Surface.REST);
    }

    @Test
    void the_edges_out_of_a_document_in_the_trash_leave_the_incoming_edges_of_their_target_on_mcp() {
        edges(Surface.MCP);
    }

    private static void edges(Surface surface) {
        String target = "refs-trash-target-" + name(surface);
        String trashed = "refs-trash-source-" + name(surface);
        String kept = "refs-trash-kept-" + name(surface);
        SectionCalls.document(target);
        SectionCalls.laid(target, "s", "S", "Body");
        SectionCalls.document(trashed);
        SectionCalls.document(kept);
        SectionCalls.laid(trashed, "t", "T", "To " + OWN + target + " and " + OWN + target + "/s.");
        SectionCalls.laid(kept, "k", "K", "To " + OWN + target + " and " + OWN + target + "/s.");
        String definition = fieldEdge(trashed, OWN + target, "refs-trash-" + name(surface));
        try {
            walked(surface, target, trashed, kept);
        } finally {
            DatabaseResource.execute("DELETE FROM documents.edge WHERE field_definition_id = '" + definition + "'",
                "DELETE FROM documents.field_definition WHERE id = '" + definition + "'",
                "DELETE FROM documents.schema_version WHERE folder_id IN (SELECT id FROM documents.folder WHERE "
                    + "scope_id = '" + DatabaseResource.VISIBLE_ID + "' AND selector = 'refs-trash-" + name(surface)
                    + "')",
                "DELETE FROM documents.folder WHERE scope_id = '" + DatabaseResource.VISIBLE_ID + "' AND selector = "
                    + "'refs-trash-" + name(surface) + "'");
        }
    }

    /** The walk of the edges around the trash of {@code trashed}, whose edge of a field stands. */
    private static void walked(Surface surface, String target, String trashed, String kept) {
        String token = SectionCalls.head(trashed).getString("conflict_token");
        String fromTrashed = OWN + trashed;
        List<String> outgoing = List.of(
            "outgoing " + fromTrashed + " " + OWN + target + " field resolved",
            "outgoing " + fromTrashed + "/t " + OWN + target + " prose resolved",
            "outgoing " + fromTrashed + "/t " + OWN + target + "/s prose resolved");
        List<String> fromKept = List.of(
            "incoming " + OWN + kept + "/k " + OWN + target + " prose resolved",
            "incoming " + OWN + kept + "/k " + OWN + target + "/s prose resolved");
        assertThat(EdgeCalls.walk(surface, target, Optional.empty())).as("before the trash, every source counts")
            .containsExactlyInAnyOrder(fromKept.get(0), fromKept.get(1),
                "incoming " + fromTrashed + " " + OWN + target + " field resolved",
                "incoming " + fromTrashed + "/t " + OWN + target + " prose resolved",
                "incoming " + fromTrashed + "/t " + OWN + target + "/s prose resolved");
        List<String> stored = EdgeCalls.storedIdentities(trashed, "t");

        answered(surface, trash(surface, trashed, token));

        assertThat(EdgeCalls.walk(surface, target, Optional.empty()))
            .as("the edges out of the document in the trash and out of its section no longer come in")
            .containsExactlyInAnyOrderElementsOf(fromKept);
        assertThat(EdgeCalls.walk(surface, target, Optional.of("s"))).as("nor to a section of the target")
            .containsExactly("incoming " + OWN + kept + "/k " + OWN + target + "/s prose resolved");
        assertThat(EdgeCalls.walk(surface, trashed, Optional.empty())).as("they stay in its own refs")
            .containsExactlyInAnyOrderElementsOf(outgoing);
        assertThat(EdgeCalls.storedIdentities(trashed, "t")).as("no stored edge changed").isEqualTo(stored);
        assertThat(SectionCalls.count("SELECT count(*) FROM edge e JOIN document d ON d.id = e.document_id WHERE "
            + "d.slug = '" + trashed + "'")).as("the edge out of the document stays stored").isEqualTo(1);
    }

    /**
     * Lays down, as the superuser, an edge of origin field out of the document
     * {@code document} itself to {@code target}, past the checks of a write: a
     * folder {@code selector} of the scope with a first schema version and a
     * field definition, which the composite key of the edge asks for (V11),
     * and the edge naming that definition; answers the identity of the
     * definition.
     */
    private static String fieldEdge(String document, String target, String selector) {
        String folder = "(SELECT id FROM documents.folder WHERE scope_id = '" + DatabaseResource.VISIBLE_ID
            + "' AND selector = '" + selector + "')";
        DatabaseResource.executeInOne("INSERT INTO documents.folder (id, tenant_id, scope_id, selector, title, "
                + "purpose, withdrawn, conflict_token, created_at, updated_at) VALUES (gen_random_uuid(), '"
                + DatabaseResource.TENANT + "', '" + DatabaseResource.VISIBLE_ID + "', '" + selector + "', 't', 'p', "
                + "false, now(), now(), now())",
            "INSERT INTO documents.schema_version (id, tenant_id, scope_id, folder_id, number, meta_schema_version, "
                + "created_at) SELECT gen_random_uuid(), '" + DatabaseResource.TENANT + "', '"
                + DatabaseResource.VISIBLE_ID + "', " + folder + ", 1, 1, now()",
            "INSERT INTO documents.field_definition (id, tenant_id, scope_id, folder_id, name, type, inverse, "
                + "created_in, acyclic_from_version) SELECT gen_random_uuid(), '" + DatabaseResource.TENANT + "', '"
                + DatabaseResource.VISIBLE_ID + "', " + folder + ", 'link', 'ref', NULL, 1, NULL");
        String definition = DatabaseResource.textAsRuntime(DatabaseResource.TENANT, DatabaseResource.WRITER,
            "SELECT id::text FROM field_definition WHERE folder_id = (SELECT id "
            + "FROM folder WHERE scope_id = '" + DatabaseResource.VISIBLE_ID + "' AND selector = '" + selector + "')");
        DatabaseResource.execute("INSERT INTO documents.edge (id, tenant_id, scope_id, document_id, origin, "
            + "field_definition_id, target_address, target_scope, state, created_at) SELECT gen_random_uuid(), "
            + "d.tenant_id, d.scope_id, d.id, 'field', '" + definition + "', '" + target + "', '" + SectionCalls.SCOPE
            + "', 'resolved', d.created_at FROM documents.document d WHERE d.slug = '" + document
            + "' AND d.folder = 'default'");
        assertThat(SectionCalls.count("SELECT count(*) FROM edge e JOIN document d ON d.id = e.document_id WHERE "
            + "d.slug = '" + document + "'")).as("the edge out of " + document).isEqualTo(1);
        return definition;
    }

    /**
     * Every address query lists in the folder, walked over its pages of 200
     * by the cursors; fails loudly where the walk does not end within 50 pages.
     */
    private static List<String> everyListed() {
        List<String> listed = new ArrayList<>();
        Optional<String> after = Optional.empty();
        int pages = 0;
        do {
            RequestSpecification call = given().queryParam("target", "document").queryParam("page_size", 200);
            after.ifPresent(cursor -> call.queryParam("after", cursor));
            Response page = call.get(SectionCalls.FOLDER);
            assertThat(page.statusCode()).as(page.asString()).isEqualTo(200);
            listed.addAll(page.jsonPath().getList("objects.address"));
            after = Optional.ofNullable(page.jsonPath().getString("next_cursor"));
            pages++;
        } while (after.isPresent() && pages < 50);
        assertThat(after).as("the walk of the folder ends within 50 pages").isEmpty();
        return listed;
    }

    /** One page of one document, newest first, after {@code after} where given; answered and not refused. */
    private static JsonPath page(Surface surface, Optional<String> after) {
        if (surface == Surface.REST) {
            RequestSpecification call = given().queryParam("target", "document").queryParam("page_size", 1)
                .queryParam("sort", "created_at").queryParam("direction", "desc");
            after.ifPresent(cursor -> call.queryParam("after", cursor));
            Response page = call.get(SectionCalls.FOLDER);
            assertThat(page.statusCode()).as(page.asString()).isEqualTo(200);
            return page.jsonPath();
        }
        Map<String, Object> arguments = new LinkedHashMap<>(Map.of("scope", SectionCalls.SCOPE, "folder", "default",
            "target", "document", "page_size", 1, "sort", "created_at", "direction", "desc"));
        after.ifPresent(cursor -> arguments.put("after", cursor));
        MoveCalls.Answer page = MoveCalls.mcp("documents_query", arguments);
        assertThat(page.refused()).as(page.raw()).isFalse();
        return page.body();
    }

    private static List<String> slugs(JsonPath page) {
        List<String> addresses = page.getList("objects.address");
        assertThat(addresses).as("the objects of the page: " + page.prettify()).isNotNull();
        return addresses.stream().map(address -> address.substring(address.lastIndexOf('/') + 1)).toList();
    }

    private static String name(Surface surface) {
        return surface.name().toLowerCase(Locale.ROOT);
    }
}
