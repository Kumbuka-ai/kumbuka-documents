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
 * The guards of a write of a section (REA-0001 S6, D7, C10.2, C11.1), each
 * observed red on every build: the runtime role lays a section down only
 * through the INSERT grant of V3 and writes one in place only through its
 * UPDATE grant, each revoked for one call; a stale conflict token changes
 * nothing, and the same write goes through once the store holds the token it
 * presents; the write takes the row lock of the section and compares the
 * token it finds under it, told apart from a write that takes no lock by the
 * same call beside a transaction that only reads the row; and a protected
 * section and a document in the trash take no write, and the same write goes
 * through once the state is taken away. The test sets and takes away those
 * states as the migrator bound to the tenant, past the verbs protect and
 * trash, since no call of the content surface takes them away.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
class SectionWriteGuardIT {

    private static final String FOLDER = "/api/" + VISIBLE + "/default";
    private static final ExecutorService CALLER = Executors.newSingleThreadExecutor();

    @AfterAll
    static void stopTheCaller() {
        CALLER.shutdownNow();
    }

    @Test
    void the_runtime_role_lays_a_section_down_through_the_insert_grant_alone() {
        document("guard-section-insert");
        String insert = "INSERT INTO section (id, tenant_id, scope_id, document_id, slug, ordinal, title, body, "
            + "language_effective, availability, protected, existence, version, conflict_token, created_at, "
            + "updated_at) SELECT gen_random_uuid(), d.tenant_id, d.scope_id, d.id, 'past-the-service', 9, 't', 'b', "
            + "'en', 'active', false, 'live', 1, d.created_at, d.created_at, d.created_at FROM document d WHERE "
            + "d.slug = 'guard-section-insert'";

        DatabaseResource.execute("REVOKE INSERT ON documents.section FROM " + DatabaseResource.RUNTIME);
        try {
            Response refused = write("guard-section-insert", "intro", null, "{\"title\":\"t\",\"body\":\"b\"}");
            assertThat(refused.statusCode()).as("RED STATE: without the INSERT grant the write lays down no "
                + "section: " + refused.asString()).isEqualTo(500);
            assertThat(refused.jsonPath().getString("reason")).isEqualTo("UNEXPECTED_FAILURE");
            assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, insert))
                .as("RED STATE: without the INSERT grant the runtime role lays down no section")
                .hasCauseInstanceOf(SQLException.class)
                .satisfies(failure -> assertThat(((SQLException) failure.getCause()).getSQLState())
                    .as("insufficient_privilege").isEqualTo("42501"));
        } finally {
            DatabaseResource.execute("GRANT INSERT ON documents.section TO " + DatabaseResource.RUNTIME);
        }
        Response laid = write("guard-section-insert", "intro", null, "{\"title\":\"t\",\"body\":\"b\"}");
        assertThat(laid.statusCode()).as("the grant back, the same write lays the section down: " + laid.asString())
            .isEqualTo(201);
    }

    @Test
    void the_runtime_role_writes_a_section_in_place_through_the_update_grant_alone() {
        document("guard-section-update");
        String token = laid("guard-section-update", "intro");

        DatabaseResource.execute("REVOKE UPDATE ON documents.section FROM " + DatabaseResource.RUNTIME);
        try {
            Response refused = write("guard-section-update", "intro", token, "{\"body\":\"changed\"}");
            assertThat(refused.statusCode()).as("RED STATE: without the UPDATE grant the write changes no section: "
                + refused.asString()).isEqualTo(500);
            assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, "UPDATE section SET body = 'past' "
                    + "WHERE slug = 'intro'"))
                .as("RED STATE: without the UPDATE grant the runtime role changes no section")
                .hasCauseInstanceOf(SQLException.class)
                .satisfies(failure -> assertThat(((SQLException) failure.getCause()).getSQLState())
                    .as("insufficient_privilege").isEqualTo("42501"));
        } finally {
            DatabaseResource.execute("GRANT UPDATE ON documents.section TO " + DatabaseResource.RUNTIME);
        }
        Response written = write("guard-section-update", "intro", token, "{\"body\":\"changed\"}");
        assertThat(written.statusCode()).as("the grant back, the same write goes through: " + written.asString())
            .isEqualTo(200);
    }

    @Test
    void a_stale_token_changes_nothing() {
        document("guard-section-stale");
        String read = laid("guard-section-stale", "intro");
        Response won = write("guard-section-stale", "intro", read, "{\"body\":\"won\"}");
        assertThat(won.statusCode()).as(won.asString()).isEqualTo(200);

        Response stale = write("guard-section-stale", "intro", read, "{\"body\":\"stale\"}");
        assertThat(stale.statusCode()).as(stale.asString()).isEqualTo(412);
        assertThat(stale.jsonPath().getString("reason")).isEqualTo("CONFLICT_TOKEN_STALE");

        DatabaseResource.execute("UPDATE documents.section s SET conflict_token = '" + read + "' FROM "
            + "documents.document d WHERE d.id = s.document_id AND d.slug = 'guard-section-stale' AND s.slug = "
            + "'intro'");
        Response through = write("guard-section-stale", "intro", read, "{\"body\":\"stale\"}");
        assertThat(through.statusCode())
            .as("RED STATE: the store set back to the token presented, the same write goes through: "
                + through.asString()).isEqualTo(200);
    }

    @Test
    void a_write_waits_for_the_row_lock_and_compares_the_token_it_finds_under_it() throws Exception {
        document("guard-section-lock");
        String read = laid("guard-section-lock", "intro");
        try (Connection other = DatabaseResource.openAsRuntime(TENANT, WRITER);
             Statement statement = other.createStatement()) {
            statement.execute("SELECT 1 FROM section s JOIN document d ON d.id = s.document_id WHERE d.slug = "
                + "'guard-section-lock' AND s.slug = 'intro' FOR UPDATE OF s");
            Future<Response> waiting = CALLER.submit(() -> write("guard-section-lock", "intro", read,
                "{\"body\":\"waited\"}"));
            assertThatThrownBy(() -> waiting.get(2, TimeUnit.SECONDS))
                .as("the write waits while another transaction holds the row").isInstanceOf(TimeoutException.class);
            statement.execute("UPDATE section s SET version = s.version + 1, conflict_token = s.conflict_token + "
                + "interval '1 second', updated_at = s.updated_at + interval '1 second' FROM document d WHERE d.id = "
                + "s.document_id AND d.slug = 'guard-section-lock' AND s.slug = 'intro'");
            other.commit();

            Response answered = waiting.get(30, TimeUnit.SECONDS);
            assertThat(answered.statusCode()).as("the write compares the token the row holds once the lock is its "
                + "own: " + answered.asString()).isEqualTo(412);
        }

        String current = given().queryParam("include", "meta").get(FOLDER + "/guard-section-lock/intro").jsonPath()
            .getString("conflict_token");
        try (Connection other = DatabaseResource.openAsRuntime(TENANT, WRITER);
             Statement statement = other.createStatement()) {
            statement.execute("SELECT 1 FROM section s JOIN document d ON d.id = s.document_id WHERE d.slug = "
                + "'guard-section-lock' AND s.slug = 'intro'");
            Future<Response> unheld = CALLER.submit(() -> write("guard-section-lock", "intro", current,
                "{\"body\":\"not held\"}"));
            Response answered = unheld.get(10, TimeUnit.SECONDS);
            assertThat(answered.statusCode())
                .as("RED STATE: the row read and not locked by the other transaction, the same write is not held "
                    + "back and goes through: " + answered.asString()).isEqualTo(200);
            other.rollback();
        }
    }

    @Test
    void a_protected_section_and_a_trashed_document_take_no_write() {
        document("guard-section-state");
        String token = laid("guard-section-state", "intro");

        state("UPDATE documents.section s SET protected = true FROM documents.document d WHERE d.id = s.document_id "
            + "AND d.slug = 'guard-section-state'");
        assertThat(write("guard-section-state", "intro", token, "{\"body\":\"b2\"}").jsonPath().getString("reason"))
            .isEqualTo("TRANSITION_REFUSED");
        state("UPDATE documents.section s SET protected = false FROM documents.document d WHERE d.id = s.document_id "
            + "AND d.slug = 'guard-section-state'");
        Response unprotected = write("guard-section-state", "intro", token, "{\"body\":\"b2\"}");
        assertThat(unprotected.statusCode()).as("RED STATE: the protection taken away, the same write goes through: "
            + unprotected.asString()).isEqualTo(200);

        state("UPDATE documents.document SET existence = 'trashed' WHERE slug = 'guard-section-state'");
        assertThat(write("guard-section-state", "usage", null, "{\"title\":\"t\",\"body\":\"b\"}").jsonPath()
            .getString("reason")).isEqualTo("TRANSITION_REFUSED");
        state("UPDATE documents.document SET existence = 'live' WHERE slug = 'guard-section-state'");
        Response live = write("guard-section-state", "usage", null, "{\"title\":\"t\",\"body\":\"b\"}");
        assertThat(live.statusCode()).as("RED STATE: the document out of the trash, the same write lays the section "
            + "down: " + live.asString()).isEqualTo(201);
    }

    /** Sets or takes away a state past the verbs, as the migrator bound to the tenant. */
    private static void state(String statement) {
        DatabaseResource.asMigratorInTenant(statement);
    }

    private static void document(String slug) {
        Response created = given().contentType("application/json").body("{\"slug\":\"" + slug + "\",\"fields\":"
            + "{\"title\":\"t\",\"purpose\":\"p\",\"language\":\"en\"}}").post(FOLDER);
        assertThat(created.statusCode()).as(created.asString()).isEqualTo(201);
    }

    /** Lays down a section and answers its conflict token. */
    private static String laid(String document, String section) {
        Response laid = write(document, section, null, "{\"title\":\"t\",\"body\":\"b\"}");
        assertThat(laid.statusCode()).as(laid.asString()).isEqualTo(201);
        return laid.jsonPath().getString("conflict_token");
    }

    private static Response write(String document, String section, String token, String fields) {
        var call = given().contentType("application/json").body("{\"fields\":" + fields + "}");
        if (token != null) {
            call = call.header("If-Match", "\"" + token + "\"");
        }
        return call.put(FOLDER + "/" + document + "/" + section);
    }
}
