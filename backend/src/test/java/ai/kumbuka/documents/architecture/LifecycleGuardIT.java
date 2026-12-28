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
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;

import static ai.kumbuka.documents.DatabaseResource.TENANT;
import static ai.kumbuka.documents.DatabaseResource.VISIBLE;
import static ai.kumbuka.documents.DatabaseResource.WRITER;
import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The guards of the lifecycle on the content surface (REA-0001 S10; the
 * sections concept, section 13), each observed red on every build: the trash
 * writes the document through the UPDATE grant of V2 alone, revoked for one
 * call, and curate and protect write the section through the UPDATE grant of
 * V3 alone, revoked for one call each; query leaves a document out by its existence, and lists it again once
 * the migrator sets it live; an edge out of a document in the trash leaves the
 * incoming edges of its target, and comes back once its source is live; the
 * expiry of a section is computed from its window at the read, and the same
 * read reports the stored availability once the migrator moves the window
 * ahead; a protected section takes no curate, and the same curate goes
 * through once the migrator lifts the protection, which no call of the
 * content surface does.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
class LifecycleGuardIT {

    private static final String FOLDER = "/api/" + VISIBLE + "/default";
    private static final String OWN = "documents://" + VISIBLE + "/default/";

    @Test
    void the_trash_writes_the_document_through_the_update_grant_alone() {
        String token = created("guard-trash-grant");

        DatabaseResource.execute("REVOKE UPDATE ON documents.document FROM " + DatabaseResource.RUNTIME);
        try {
            Response refused = trash("guard-trash-grant", token);
            assertThat(refused.statusCode()).as("RED STATE: without the UPDATE grant the trash moves no document: "
                + refused.asString()).isEqualTo(500);
            assertThat(refused.jsonPath().getString("reason")).isEqualTo("UNEXPECTED_FAILURE");
        } finally {
            DatabaseResource.execute("GRANT UPDATE ON documents.document TO " + DatabaseResource.RUNTIME,
                "GRANT UPDATE (schema_version_id) ON documents.document TO " + DatabaseResource.RUNTIME);
        }
        assertThat(existence("guard-trash-grant")).as("the refused trash moved nothing").isEqualTo("live");
        Response trashed = trash("guard-trash-grant", token);
        assertThat(trashed.statusCode()).as("the grant back, the same trash goes through: " + trashed.asString())
            .isEqualTo(200);
        assertThat(existence("guard-trash-grant")).isEqualTo("trashed");
    }

    @Test
    void query_leaves_a_document_out_by_its_existence() {
        String token = created("guard-trash-listed");
        assertThat(listed()).contains(OWN + "guard-trash-listed");
        assertThat(trash("guard-trash-listed", token).statusCode()).isEqualTo(200);
        assertThat(listed()).as("the document in the trash is left out").doesNotContain(OWN + "guard-trash-listed");

        DatabaseResource.asMigratorInTenant("UPDATE documents.document SET existence = 'live', trashed_by = NULL, "
            + "trashed_at = NULL WHERE slug = 'guard-trash-listed'");
        assertThat(listed()).as("RED STATE: the document live again, the same query lists it")
            .contains(OWN + "guard-trash-listed");
    }

    @Test
    void an_edge_out_of_a_document_in_the_trash_leaves_the_incoming_edges_of_its_target() {
        created("guard-trash-target");
        created("guard-trash-source");
        Response laid = given().contentType("application/json").body("{\"fields\":{\"title\":\"t\",\"body\":\"To "
            + OWN + "guard-trash-target.\"}}").put(FOLDER + "/guard-trash-source/s");
        assertThat(laid.statusCode()).as(laid.asString()).isEqualTo(201);
        String incoming = "incoming " + OWN + "guard-trash-source/s";
        assertThat(edges("guard-trash-target")).contains(incoming);
        String token = given().queryParam("include", "meta").get(FOLDER + "/guard-trash-source").jsonPath()
            .getString("conflict_token");
        assertThat(trash("guard-trash-source", token).statusCode()).isEqualTo(200);
        assertThat(edges("guard-trash-target")).as("the edge out of the document in the trash is left out")
            .doesNotContain(incoming);

        DatabaseResource.asMigratorInTenant("UPDATE documents.document SET existence = 'live', trashed_by = NULL, "
            + "trashed_at = NULL WHERE slug = 'guard-trash-source'");
        assertThat(edges("guard-trash-target")).as("RED STATE: its source live again, the same edge comes in")
            .contains(incoming);
    }

    @Test
    void the_expiry_of_a_section_is_computed_from_its_window_at_the_read() {
        created("guard-expiry");
        String token = laidSection("guard-expiry");
        Response curated = curate("guard-expiry", token, "{\"valid_until\":\"2020-01-01T00:00:00Z\"}");
        assertThat(curated.statusCode()).as(curated.asString()).isEqualTo(200);
        assertThat(availability("guard-expiry")).isEqualTo("expired");
        assertThat(stored("guard-expiry")).as("the store keeps the availability the curate left").isEqualTo("active");

        DatabaseResource.asMigratorInTenant("UPDATE documents.section s SET valid_until = '2090-01-01T00:00:00Z' "
            + "FROM documents.document d WHERE d.id = s.document_id AND d.slug = 'guard-expiry'");
        assertThat(availability("guard-expiry"))
            .as("RED STATE: the window moved ahead, the same read reports the stored availability")
            .isEqualTo("active");
    }

    @Test
    void a_protected_section_takes_no_curate() {
        created("guard-protected");
        String token = laidSection("guard-protected");
        Response protectedOnce = given().header("If-Match", "\"" + token + "\"")
            .post(FOLDER + "/guard-protected/s:protect");
        assertThat(protectedOnce.statusCode()).as(protectedOnce.asString()).isEqualTo(200);
        token = protectedOnce.jsonPath().getString("conflict_token");

        Response refused = curate("guard-protected", token, "{\"availability\":\"inactive\"}");
        assertThat(refused.statusCode()).as(refused.asString()).isEqualTo(409);
        assertThat(refused.jsonPath().getString("reason")).isEqualTo("TRANSITION_REFUSED");
        assertThat(stored("guard-protected")).isEqualTo("active");

        DatabaseResource.asMigratorInTenant("UPDATE documents.section s SET protected = false FROM "
            + "documents.document d WHERE d.id = s.document_id AND d.slug = 'guard-protected'");
        Response through = curate("guard-protected", token, "{\"availability\":\"inactive\"}");
        assertThat(through.statusCode())
            .as("RED STATE: the protection lifted, the same curate goes through: " + through.asString())
            .isEqualTo(200);
        assertThat(stored("guard-protected")).isEqualTo("inactive");
    }

    @Test
    void curate_and_protect_write_the_section_through_the_update_grant_alone() {
        created("guard-section-grant");
        String token = laidSection("guard-section-grant");
        String before = row("guard-section-grant");

        DatabaseResource.execute("REVOKE UPDATE ON documents.section FROM " + DatabaseResource.RUNTIME);
        try {
            Response curated = curate("guard-section-grant", token, "{\"availability\":\"inactive\"}");
            assertThat(curated.statusCode()).as("RED STATE: without the UPDATE grant the curate changes no "
                + "section: " + curated.asString()).isEqualTo(500);
            assertThat(curated.jsonPath().getString("reason")).isEqualTo("UNEXPECTED_FAILURE");
            Response guarded = protect("guard-section-grant", token);
            assertThat(guarded.statusCode()).as("RED STATE: without the UPDATE grant the protect changes no "
                + "section: " + guarded.asString()).isEqualTo(500);
            assertThat(guarded.jsonPath().getString("reason")).isEqualTo("UNEXPECTED_FAILURE");
        } finally {
            DatabaseResource.execute("GRANT UPDATE ON documents.section TO " + DatabaseResource.RUNTIME);
        }
        assertThat(row("guard-section-grant")).as("the refused calls changed nothing").isEqualTo(before);

        Response curated = curate("guard-section-grant", token, "{\"availability\":\"inactive\"}");
        assertThat(curated.statusCode()).as("the grant back, the same curate goes through: " + curated.asString())
            .isEqualTo(200);
        Response guarded = protect("guard-section-grant", curated.jsonPath().getString("conflict_token"));
        assertThat(guarded.statusCode()).as("the grant back, the protect goes through: " + guarded.asString())
            .isEqualTo(200);
        assertThat(row("guard-section-grant")).startsWith("inactive|true|");
    }

    /** Lays down a document and answers its conflict token. */
    private static String created(String document) {
        Response created = given().contentType("application/json").body("{\"slug\":\"" + document + "\",\"fields\":"
            + "{\"title\":\"t\",\"purpose\":\"p\",\"language\":\"en\"}}").post(FOLDER);
        assertThat(created.statusCode()).as(created.asString()).isEqualTo(201);
        return created.jsonPath().getString("conflict_token");
    }

    /** Lays down the section s of {@code document} and answers its conflict token. */
    private static String laidSection(String document) {
        Response laid = given().contentType("application/json").body("{\"fields\":{\"title\":\"t\",\"body\":\"b\"}}")
            .put(FOLDER + "/" + document + "/s");
        assertThat(laid.statusCode()).as(laid.asString()).isEqualTo(201);
        return laid.jsonPath().getString("conflict_token");
    }

    private static Response trash(String document, String token) {
        return given().header("If-Match", "\"" + token + "\"").post(FOLDER + "/" + document + ":trash");
    }

    private static Response protect(String document, String token) {
        return given().header("If-Match", "\"" + token + "\"").post(FOLDER + "/" + document + "/s:protect");
    }

    /**
     * The row of the section s of {@code document} as the store holds it:
     * first {@code availability}, {@code protected}, {@code valid_from},
     * {@code valid_until}, {@code version}, {@code conflict_token} and
     * {@code updated_at}, each by name -- every column of {@code section} (V3)
     * a curate or a protect writes when it goes through ({@code Section.curate},
     * {@code Section.protect}), a limit without a value as {@code -} --, then
     * the whole row as its text, every column of the table in the order V3
     * declares it, so that no column changes unseen. Fails loudly where the
     * store answers nothing.
     */
    private static String row(String document) {
        String stored = DatabaseResource.textAsRuntime(TENANT, WRITER, "SELECT s.availability || '|' || s.protected "
            + "|| '|' || coalesce(s.valid_from::text, '-') || '|' || coalesce(s.valid_until::text, '-') || '|' "
            + "|| s.version || '|' || s.conflict_token::text || '|' || s.updated_at::text || '|' || s::text "
            + "FROM section s JOIN document d ON d.id = s.document_id WHERE d.slug = '" + document
            + "' AND s.slug = 's'");
        assertThat(stored).as("the section s of " + document + " in the store").isNotEmpty();
        return stored;
    }

    private static Response curate(String document, String token, String fields) {
        return given().contentType("application/json").header("If-Match", "\"" + token + "\"")
            .body("{\"fields\":" + fields + "}").post(FOLDER + "/" + document + "/s:curate");
    }

    /** The addresses query lists in the folder, walked over its pages of 200 by the cursors. */
    private static List<String> listed() {
        List<String> listed = new ArrayList<>();
        String after = null;
        int pages = 0;
        do {
            RequestSpecification call = given().queryParam("target", "document").queryParam("page_size", 200);
            if (after != null) {
                call.queryParam("after", after);
            }
            Response page = call.get(FOLDER);
            assertThat(page.statusCode()).as(page.asString()).isEqualTo(200);
            listed.addAll(page.jsonPath().getList("objects.address"));
            after = page.jsonPath().getString("next_cursor");
            pages++;
        } while (after != null && pages < 50);
        assertThat(after).as("the walk of the folder ends within 50 pages").isNull();
        return listed;
    }

    /** The edges of {@code document}'s first page, each as {@code direction source}. */
    private static List<String> edges(String document) {
        Response page = given().queryParam("include", "refs").get(FOLDER + "/" + document);
        assertThat(page.statusCode()).as(page.asString()).isEqualTo(200);
        List<String> directions = page.jsonPath().getList("fields.edges.direction");
        List<String> sources = page.jsonPath().getList("fields.edges.source");
        return IntStream.range(0, directions.size())
            .mapToObj(i -> directions.get(i) + " " + sources.get(i)).toList();
    }

    /** The availability the read of the section s of {@code document} reports. */
    private static String availability(String document) {
        Response read = given().queryParam("include", "meta").get(FOLDER + "/" + document + "/s");
        assertThat(read.statusCode()).as(read.asString()).isEqualTo(200);
        return read.jsonPath().getString("fields.availability");
    }

    /** The availability the store holds for the section s of {@code document}. */
    private static String stored(String document) {
        String stored = DatabaseResource.textAsRuntime(TENANT, WRITER, "SELECT s.availability FROM section s JOIN "
            + "document d ON d.id = s.document_id WHERE d.slug = '" + document + "' AND s.slug = 's'");
        assertThat(stored).as("the section s of " + document + " in the store").isNotEmpty();
        return stored;
    }

    /** The existence the store holds for {@code document}. */
    private static String existence(String document) {
        String stored = DatabaseResource.textAsRuntime(TENANT, WRITER, "SELECT existence FROM document WHERE slug = '"
            + document + "'");
        assertThat(stored).as("the document " + document + " in the store").isNotEmpty();
        return stored;
    }
}
