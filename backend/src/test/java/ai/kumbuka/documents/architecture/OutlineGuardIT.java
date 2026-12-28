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
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.Statement;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static ai.kumbuka.documents.DatabaseResource.TENANT;
import static ai.kumbuka.documents.DatabaseResource.VISIBLE;
import static ai.kumbuka.documents.DatabaseResource.WRITER;
import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The guards of a read of the outline and the full document (REA-0001 S8),
 * each observed red on every build: the runtime role reads the rows of the
 * outline through the SELECT grant on the sections of V3, and takes the
 * shared lock of the document through the UPDATE grant on the documents of
 * V2, each revoked for one call; and the read waits while another transaction
 * holds the document's row to change it, and answers the document as that
 * transaction left it, told apart from a read beside a transaction that only
 * reads the row, which is not held back. The wait is what makes the document,
 * the sums and the rows of a page one state.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
class OutlineGuardIT {

    private static final String FOLDER = "/api/" + VISIBLE + "/default";
    private static final ExecutorService CALLER = Executors.newSingleThreadExecutor();

    @AfterAll
    static void stopTheCaller() {
        CALLER.shutdownNow();
    }

    @Test
    void the_runtime_role_reads_the_rows_of_the_outline_through_the_select_grant_on_the_sections() {
        document("guard-outline-select");

        DatabaseResource.execute("REVOKE SELECT ON documents.section FROM " + DatabaseResource.RUNTIME);
        try {
            Response refused = outline("guard-outline-select", "outline");
            assertThat(refused.statusCode()).as("RED STATE: without the SELECT grant on the sections the outline "
                + "reads no row: " + refused.asString()).isEqualTo(500);
            assertThat(refused.jsonPath().getString("reason")).isEqualTo("UNEXPECTED_FAILURE");
        } finally {
            DatabaseResource.execute("GRANT SELECT ON documents.section TO " + DatabaseResource.RUNTIME);
        }
        Response read = outline("guard-outline-select", "outline");
        assertThat(read.statusCode()).as("the grant back, the same read answers: " + read.asString()).isEqualTo(200);
        assertThat(read.jsonPath().getList("fields.sections.slug")).containsExactly("intro");
    }

    @Test
    void the_runtime_role_takes_the_shared_lock_of_the_document_through_the_update_grant() {
        document("guard-outline-share");

        DatabaseResource.execute("REVOKE UPDATE ON documents.document FROM " + DatabaseResource.RUNTIME);
        try {
            Response refused = outline("guard-outline-share", "fulldocument");
            assertThat(refused.statusCode()).as("RED STATE: without the UPDATE grant the document takes no shared "
                + "lock: " + refused.asString()).isEqualTo(500);
            Response meta = given().queryParam("include", "meta").get(FOLDER + "/guard-outline-share");
            assertThat(meta.statusCode()).as("a read with meta takes no lock and still answers: " + meta.asString())
                .isEqualTo(200);
        } finally {
            DatabaseResource.execute("GRANT UPDATE ON documents.document TO " + DatabaseResource.RUNTIME,
                "GRANT UPDATE (schema_version_id) ON documents.document TO " + DatabaseResource.RUNTIME);
        }
        Response read = outline("guard-outline-share", "fulldocument");
        assertThat(read.statusCode()).as("the grant back, the same read answers: " + read.asString()).isEqualTo(200);
        assertThat(read.jsonPath().getString("fields.sections[0].body")).isEqualTo("b");
    }

    @Test
    void the_read_waits_for_a_writer_of_the_document_and_answers_what_it_left() throws Exception {
        document("guard-outline-lock");
        try (Connection other = DatabaseResource.openAsRuntime(TENANT, WRITER);
             Statement statement = other.createStatement()) {
            statement.execute("SELECT 1 FROM document WHERE slug = 'guard-outline-lock' AND folder = 'default' "
                + "FOR UPDATE");
            Future<Response> waiting = CALLER.submit(() -> outline("guard-outline-lock", "outline"));
            assertThatThrownBy(() -> waiting.get(2, TimeUnit.SECONDS))
                .as("the read waits while another transaction holds the document").isInstanceOf(TimeoutException.class);
            statement.execute("UPDATE document SET title = 'Left', conflict_token = conflict_token + interval "
                + "'1 second', updated_at = updated_at + interval '1 second' WHERE slug = 'guard-outline-lock' "
                + "AND folder = 'default'");
            other.commit();

            Response answered = waiting.get(30, TimeUnit.SECONDS);
            assertThat(answered.statusCode()).as(answered.asString()).isEqualTo(200);
            assertThat(answered.jsonPath().getString("fields.title")).as("the read answers the document as the "
                + "writer left it").isEqualTo("Left");
        }

        try (Connection other = DatabaseResource.openAsRuntime(TENANT, WRITER);
             Statement statement = other.createStatement()) {
            statement.execute("SELECT 1 FROM document WHERE slug = 'guard-outline-lock' AND folder = 'default'");
            Future<Response> unheld = CALLER.submit(() -> outline("guard-outline-lock", "outline"));
            Response answered = unheld.get(10, TimeUnit.SECONDS);
            assertThat(answered.statusCode()).as("RED STATE: the row read and not locked by the other transaction, "
                + "the same read is not held back: " + answered.asString()).isEqualTo(200);
            other.rollback();
        }
    }

    private static Response outline(String document, String include) {
        return given().queryParam("include", include).get(FOLDER + "/" + document);
    }

    /** Lays down a document with one section, {@code intro}, its body {@code b}. */
    private static void document(String slug) {
        Response created = given().contentType("application/json").body("{\"slug\":\"" + slug + "\",\"fields\":"
            + "{\"title\":\"t\",\"purpose\":\"p\",\"language\":\"en\"}}").post(FOLDER);
        assertThat(created.statusCode()).as(created.asString()).isEqualTo(201);
        Response laid = given().contentType("application/json").body("{\"fields\":{\"title\":\"t\",\"body\":\"b\"}}")
            .put(FOLDER + "/" + slug + "/intro");
        assertThat(laid.statusCode()).as(laid.asString()).isEqualTo(201);
    }
}
