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
import org.junit.jupiter.api.Test;

import static ai.kumbuka.documents.DatabaseResource.TENANT;
import static ai.kumbuka.documents.DatabaseResource.VISIBLE;
import static ai.kumbuka.documents.DatabaseResource.WRITER;
import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The guards of the edges and the attachment references (REA-0001 S7, S8;
 * V4), each observed red on every build: a write derives them in its own
 * transaction, through the INSERT and the DELETE grants of V4 -- each revoked
 * for one call, the write fails as a whole and leaves the section as it stood,
 * and the same write goes through with the grant back; and a read of the edges
 * reads them through the SELECT grant of V4, revoked for one call.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
class EdgeWriteGuardIT {

    private static final String FOLDER = "/api/" + VISIBLE + "/default";
    private static final String OWN = "documents://" + VISIBLE + "/default/";

    @Test
    void a_write_lays_its_edges_down_through_the_insert_grant_in_the_transaction_of_the_section() {
        document("guard-edge-insert");
        String body = "{\"title\":\"t\",\"body\":\"To " + OWN + "guard-edge-insert.\"}";

        revoked("INSERT ON documents.edge", () -> {
            Response refused = write("guard-edge-insert", "intro", null, body);
            assertThat(refused.statusCode()).as("RED STATE: without the INSERT grant on edge the write fails: "
                + refused.asString()).isEqualTo(500);
            assertThat(given().queryParam("include", "meta").get(FOLDER + "/guard-edge-insert/intro").statusCode())
                .as("RED STATE: the section is not laid down without its edges, one transaction").isEqualTo(404);
        });
        Response laid = write("guard-edge-insert", "intro", null, body);
        assertThat(laid.statusCode()).as("the grant back, the same write goes through: " + laid.asString())
            .isEqualTo(201);
        assertThat(edges("guard-edge-insert")).isEqualTo(1);
    }

    @Test
    void a_write_lays_its_attachment_references_down_through_the_insert_grant() {
        document("guard-reference-insert");
        String body = "{\"title\":\"t\",\"body\":\"![a](/attachments/" + VISIBLE + "/file/" + "e3".repeat(32)
            + ")\"}";

        revoked("INSERT ON documents.attachment_reference", () -> {
            Response refused = write("guard-reference-insert", "intro", null, body);
            assertThat(refused.statusCode()).as("RED STATE: without the INSERT grant on attachment_reference the "
                + "write fails: " + refused.asString()).isEqualTo(500);
        });
        Response laid = write("guard-reference-insert", "intro", null, body);
        assertThat(laid.statusCode()).as("the grant back, the same write goes through: " + laid.asString())
            .isEqualTo(201);
    }

    @Test
    void a_write_replaces_the_edges_of_a_section_through_the_delete_grant_and_leaves_the_section_on_failure() {
        document("guard-edge-delete");
        Response laid = write("guard-edge-delete", "intro", null, "{\"title\":\"t\",\"body\":\"To " + OWN
            + "guard-edge-delete.\"}");
        assertThat(laid.statusCode()).as(laid.asString()).isEqualTo(201);
        String token = laid.jsonPath().getString("conflict_token");
        String changed = "{\"body\":\"Now to " + OWN + "guard-edge-delete/intro.\"}";

        revoked("DELETE ON documents.edge", () -> {
            Response refused = write("guard-edge-delete", "intro", token, changed);
            assertThat(refused.statusCode()).as("RED STATE: without the DELETE grant on edge the write fails: "
                + refused.asString()).isEqualTo(500);
            assertThat(given().queryParam("include", "meta").get(FOLDER + "/guard-edge-delete/intro").jsonPath()
                .getString("conflict_token")).as("RED STATE: the section as it stood, one transaction")
                .isEqualTo(token);
        });
        Response written = write("guard-edge-delete", "intro", token, changed);
        assertThat(written.statusCode()).as("the grant back, the same write goes through: " + written.asString())
            .isEqualTo(200);
        assertThat(edges("guard-edge-delete")).isEqualTo(1);
    }

    @Test
    void a_read_of_the_edges_reads_through_the_select_grant() {
        document("guard-edge-select");

        revoked("SELECT ON documents.edge", () -> {
            Response refused = given().queryParam("include", "refs").get(FOLDER + "/guard-edge-select");
            assertThat(refused.statusCode()).as("RED STATE: without the SELECT grant on edge no edge is read: "
                + refused.asString()).isEqualTo(500);
        });
        Response read = given().queryParam("include", "refs").get(FOLDER + "/guard-edge-select");
        assertThat(read.statusCode()).as("the grant back, the same read goes through: " + read.asString())
            .isEqualTo(200);
    }

    /** Runs {@code check} with {@code privilege} revoked from the runtime role, and grants it back. */
    private static void revoked(String privilege, Runnable check) {
        DatabaseResource.execute("REVOKE " + privilege + " FROM " + DatabaseResource.RUNTIME);
        try {
            check.run();
        } finally {
            DatabaseResource.execute("GRANT " + privilege + " TO " + DatabaseResource.RUNTIME);
        }
    }

    /** How many edges go out from the sections of the document {@code slug}, as the runtime role reads them. */
    private static long edges(String slug) {
        return DatabaseResource.asRuntime(TENANT, WRITER, "SELECT count(*) FROM edge e JOIN section s ON s.id = "
            + "e.section_id JOIN document d ON d.id = s.document_id WHERE d.slug = '" + slug + "'");
    }

    private static void document(String slug) {
        Response created = given().contentType("application/json").body("{\"slug\":\"" + slug + "\",\"fields\":"
            + "{\"title\":\"t\",\"purpose\":\"p\",\"language\":\"en\"}}").post(FOLDER);
        assertThat(created.statusCode()).as(created.asString()).isEqualTo(201);
    }

    private static Response write(String document, String section, String token, String fields) {
        var call = given().contentType("application/json").body("{\"fields\":" + fields + "}");
        if (token != null) {
            call = call.header("If-Match", "\"" + token + "\"");
        }
        return call.put(FOLDER + "/" + document + "/" + section);
    }
}
