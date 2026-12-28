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
 * The guards of an edit (REA-0001 S6, C10.2, C11.1), each observed red on every
 * build: the runtime role changes a document only through the UPDATE grant of
 * V2, which is revoked for one call; a stale conflict token changes nothing,
 * and the same call goes through once the store holds the token it presents;
 * and the edit takes the row lock and compares the token it finds under it,
 * which is told apart from an edit that takes no lock by the same call beside a
 * transaction that only reads the row.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
class EditGuardIT {

    private static final String FOLDER = "/api/" + VISIBLE + "/default";
    private static final ExecutorService CALLER = Executors.newSingleThreadExecutor();

    @AfterAll
    static void stopTheCaller() {
        CALLER.shutdownNow();
    }

    @Test
    void the_runtime_role_changes_a_document_through_the_update_grant_alone() {
        String token = created("guard-grant");
        String change = "UPDATE document SET title = 'past the service' WHERE slug = 'guard-grant'";

        DatabaseResource.execute("REVOKE UPDATE ON documents.document FROM " + DatabaseResource.RUNTIME);
        try {
            Response refused = edit("guard-grant", token, "Without the grant");
            assertThat(refused.statusCode()).as("RED STATE: without the UPDATE grant the edit fails: "
                + refused.asString()).isEqualTo(500);
            assertThat(refused.jsonPath().getString("reason")).isEqualTo("UNEXPECTED_FAILURE");
            assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, change))
                .as("RED STATE: without the UPDATE grant the runtime role changes no row")
                .hasCauseInstanceOf(SQLException.class)
                .satisfies(failure -> assertThat(((SQLException) failure.getCause()).getSQLState())
                    .as("insufficient_privilege").isEqualTo("42501"));
        } finally {
            DatabaseResource.execute("GRANT UPDATE ON documents.document TO " + DatabaseResource.RUNTIME,
                "GRANT UPDATE (schema_version_id) ON documents.document TO " + DatabaseResource.RUNTIME);
        }
        Response edited = edit("guard-grant", token, "With the grant");
        assertThat(edited.statusCode()).as("the grant back, the same edit goes through: " + edited.asString())
            .isEqualTo(200);
    }

    @Test
    void a_stale_token_changes_nothing() {
        String read = created("guard-stale");
        Response won = edit("guard-stale", read, "Won");
        assertThat(won.statusCode()).as(won.asString()).isEqualTo(200);

        Response stale = edit("guard-stale", read, "Stale");
        assertThat(stale.statusCode()).as(stale.asString()).isEqualTo(412);
        assertThat(stale.jsonPath().getString("reason")).isEqualTo("CONFLICT_TOKEN_STALE");

        DatabaseResource.execute("UPDATE documents.document SET conflict_token = '" + read + "' WHERE tenant_id = '"
            + TENANT + "' AND slug = 'guard-stale'");
        Response through = edit("guard-stale", read, "Stale");
        assertThat(through.statusCode())
            .as("RED STATE: the store set back to the token presented, the same edit goes through: "
                + through.asString()).isEqualTo(200);
        assertThat(through.jsonPath().getString("fields.title")).isEqualTo("Stale");
    }

    @Test
    void an_edit_waits_for_the_row_lock_and_compares_the_token_it_finds_under_it() throws Exception {
        String read = created("guard-lock");
        try (Connection other = DatabaseResource.openAsRuntime(TENANT, WRITER);
             Statement statement = other.createStatement()) {
            statement.execute("SELECT 1 FROM document WHERE slug = 'guard-lock' FOR UPDATE");
            Future<Response> waiting = CALLER.submit(() -> edit("guard-lock", read, "Waited"));
            assertThatThrownBy(() -> waiting.get(2, TimeUnit.SECONDS))
                .as("the edit waits while another transaction holds the row").isInstanceOf(TimeoutException.class);
            statement.execute("UPDATE document SET version = version + 1, conflict_token = conflict_token + "
                + "interval '1 second', updated_at = updated_at + interval '1 second' WHERE slug = 'guard-lock'");
            other.commit();

            Response answered = waiting.get(30, TimeUnit.SECONDS);
            assertThat(answered.statusCode()).as("the edit compares the token the row holds once the lock is its own: "
                + answered.asString()).isEqualTo(412);
            assertThat(answered.jsonPath().getString("reason")).isEqualTo("CONFLICT_TOKEN_STALE");
        }

        String current = given().queryParam("include", "meta").get(FOLDER + "/guard-lock").jsonPath()
            .getString("conflict_token");
        try (Connection other = DatabaseResource.openAsRuntime(TENANT, WRITER);
             Statement statement = other.createStatement()) {
            statement.execute("SELECT 1 FROM document WHERE slug = 'guard-lock'");
            Future<Response> unheld = CALLER.submit(() -> edit("guard-lock", current, "Not held"));
            Response answered = unheld.get(10, TimeUnit.SECONDS);
            assertThat(answered.statusCode())
                .as("RED STATE: the row read and not locked by the other transaction, the same edit is not held "
                    + "back and goes through: " + answered.asString()).isEqualTo(200);
            other.rollback();
        }
    }

    /** Lays down a document and answers its conflict token. */
    private static String created(String slug) {
        Response created = given().contentType("application/json").body("{\"slug\":\"" + slug + "\",\"fields\":"
            + "{\"title\":\"t\",\"purpose\":\"p\",\"language\":\"en\"}}").post(FOLDER);
        assertThat(created.statusCode()).as(created.asString()).isEqualTo(201);
        return created.jsonPath().getString("conflict_token");
    }

    private static Response edit(String slug, String token, String title) {
        return given().contentType("application/json").header("If-Match", "\"" + token + "\"")
            .body("{\"fields\":{\"title\":\"" + title + "\"}}").patch(FOLDER + "/" + slug);
    }
}
