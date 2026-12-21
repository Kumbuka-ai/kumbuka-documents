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
import java.sql.SQLException;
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
 * The guards of a remove of a section (REA-0001 S12, C10.2, C11.1), each
 * observed red on every build: the runtime role removes a section only
 * through the DELETE grant of V3, revoked for one call; a stale conflict token
 * removes nothing, and the same remove goes through once the store holds the
 * token it presents; the remove takes the row lock of the section and compares
 * the token it finds under it, told apart from a remove that takes no lock by
 * the same call beside a transaction that only reads the row; and an archived
 * section takes no remove, and the same remove goes through once the section
 * is active again. The test sets and takes away that state as the migrator
 * bound to the tenant, past the verb curate, so that the guard holds the
 * remove alone.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
class SectionRemoveGuardIT {

    private static final String FOLDER = "/api/" + VISIBLE + "/default";
    private static final ExecutorService CALLER = Executors.newSingleThreadExecutor();

    @AfterAll
    static void stopTheCaller() {
        CALLER.shutdownNow();
    }

    @Test
    void the_runtime_role_removes_a_section_through_the_delete_grant_alone() {
        String token = laid("guard-remove-grant");

        DatabaseResource.execute("REVOKE DELETE ON documents.section FROM " + DatabaseResource.RUNTIME);
        try {
            Response refused = remove("guard-remove-grant", token);
            assertThat(refused.statusCode()).as("RED STATE: without the DELETE grant the remove removes no "
                + "section: " + refused.asString()).isEqualTo(500);
            assertThat(refused.jsonPath().getString("reason")).isEqualTo("UNEXPECTED_FAILURE");
            assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, "DELETE FROM section WHERE slug = "
                    + "'intro'"))
                .as("RED STATE: without the DELETE grant the runtime role removes no section")
                .hasCauseInstanceOf(SQLException.class)
                .satisfies(failure -> assertThat(((SQLException) failure.getCause()).getSQLState())
                    .as("insufficient_privilege").isEqualTo("42501"));
        } finally {
            DatabaseResource.execute("GRANT DELETE ON documents.section TO " + DatabaseResource.RUNTIME);
        }
        assertThat(read("guard-remove-grant").statusCode()).as("the refused remove removed nothing").isEqualTo(200);
        Response removed = remove("guard-remove-grant", token);
        assertThat(removed.statusCode()).as("the grant back, the same remove goes through: " + removed.asString())
            .isEqualTo(200);
        assertThat(read("guard-remove-grant").statusCode()).isEqualTo(404);
    }

    @Test
    void a_stale_token_removes_nothing() {
        String read = laid("guard-remove-stale");
        Response written = given().contentType("application/json").header("If-Match", "\"" + read + "\"")
            .body("{\"fields\":{\"body\":\"changed\"}}").put(FOLDER + "/guard-remove-stale/intro");
        assertThat(written.statusCode()).as(written.asString()).isEqualTo(200);

        Response stale = remove("guard-remove-stale", read);
        assertThat(stale.statusCode()).as(stale.asString()).isEqualTo(412);
        assertThat(read("guard-remove-stale").statusCode()).as("nothing removed").isEqualTo(200);

        DatabaseResource.execute("UPDATE documents.section s SET conflict_token = '" + read + "' FROM "
            + "documents.document d WHERE d.id = s.document_id AND d.slug = 'guard-remove-stale' AND s.slug = "
            + "'intro'");
        Response through = remove("guard-remove-stale", read);
        assertThat(through.statusCode())
            .as("RED STATE: the store set back to the token presented, the same remove goes through: "
                + through.asString()).isEqualTo(200);
    }

    @Test
    void a_remove_waits_for_the_row_lock_and_compares_the_token_it_finds_under_it() throws Exception {
        String read = laid("guard-remove-lock");
        try (Connection other = DatabaseResource.openAsRuntime(TENANT, WRITER);
             Statement statement = other.createStatement()) {
            statement.execute("SELECT 1 FROM section s JOIN document d ON d.id = s.document_id WHERE d.slug = "
                + "'guard-remove-lock' AND s.slug = 'intro' FOR UPDATE OF s");
            Future<Response> waiting = CALLER.submit(() -> remove("guard-remove-lock", read));
            assertThatThrownBy(() -> waiting.get(2, TimeUnit.SECONDS))
                .as("the remove waits while another transaction holds the row").isInstanceOf(TimeoutException.class);
            statement.execute("UPDATE section s SET version = s.version + 1, conflict_token = s.conflict_token + "
                + "interval '1 second', updated_at = s.updated_at + interval '1 second' FROM document d WHERE d.id = "
                + "s.document_id AND d.slug = 'guard-remove-lock' AND s.slug = 'intro'");
            other.commit();

            Response answered = waiting.get(30, TimeUnit.SECONDS);
            assertThat(answered.statusCode()).as("the remove compares the token the row holds once the lock is its "
                + "own: " + answered.asString()).isEqualTo(412);
        }

        String current = read("guard-remove-lock").jsonPath().getString("conflict_token");
        try (Connection other = DatabaseResource.openAsRuntime(TENANT, WRITER);
             Statement statement = other.createStatement()) {
            statement.execute("SELECT 1 FROM section s JOIN document d ON d.id = s.document_id WHERE d.slug = "
                + "'guard-remove-lock' AND s.slug = 'intro'");
            Future<Response> unheld = CALLER.submit(() -> remove("guard-remove-lock", current));
            Response answered = unheld.get(10, TimeUnit.SECONDS);
            assertThat(answered.statusCode())
                .as("RED STATE: the row read and not locked by the other transaction, the same remove is not held "
                    + "back and goes through: " + answered.asString()).isEqualTo(200);
            other.rollback();
        }
    }

    @Test
    void an_archived_section_takes_no_remove() {
        String token = laid("guard-remove-archived");
        String section = "UPDATE documents.section s SET availability = '%s' FROM documents.document d WHERE d.id = "
            + "s.document_id AND d.slug = 'guard-remove-archived'";

        DatabaseResource.asMigratorInTenant(String.format(section, "archived"));
        Response refused = remove("guard-remove-archived", token);
        assertThat(refused.statusCode()).as(refused.asString()).isEqualTo(409);
        assertThat(refused.jsonPath().getString("reason")).isEqualTo("TRANSITION_REFUSED");

        DatabaseResource.asMigratorInTenant(String.format(section, "active"));
        Response removed = remove("guard-remove-archived", token);
        assertThat(removed.statusCode()).as("RED STATE: the section active again, the same remove goes through: "
            + removed.asString()).isEqualTo(200);
    }

    /** Lays down a document with the section intro and answers the conflict token of the section. */
    private static String laid(String document) {
        Response created = given().contentType("application/json").body("{\"slug\":\"" + document + "\",\"fields\":"
            + "{\"title\":\"t\",\"purpose\":\"p\",\"language\":\"en\"}}").post(FOLDER);
        assertThat(created.statusCode()).as(created.asString()).isEqualTo(201);
        Response laid = given().contentType("application/json").body("{\"fields\":{\"title\":\"t\",\"body\":\"b\"}}")
            .put(FOLDER + "/" + document + "/intro");
        assertThat(laid.statusCode()).as(laid.asString()).isEqualTo(201);
        return laid.jsonPath().getString("conflict_token");
    }

    private static Response remove(String document, String token) {
        return given().header("If-Match", "\"" + token + "\"").post(FOLDER + "/" + document + "/intro:remove");
    }

    private static Response read(String document) {
        return given().queryParam("include", "meta").get(FOLDER + "/" + document + "/intro");
    }
}
