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
import ai.kumbuka.documents.platform.CallerPermissions;
import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import io.restassured.response.Response;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static ai.kumbuka.documents.contract.FolderAdministrationIT.refusedFolder;
import static ai.kumbuka.documents.contract.FolderCalls.declaration;
import static ai.kumbuka.documents.contract.FolderCalls.declare;
import static ai.kumbuka.documents.contract.FolderCalls.declared;
import static ai.kumbuka.documents.contract.FolderCalls.declaredWith;
import static ai.kumbuka.documents.contract.FolderCalls.read;
import static ai.kumbuka.documents.contract.FolderCalls.schemaRows;
import static ai.kumbuka.documents.contract.FolderCalls.token;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * What a declaration of a folder reads once it holds its locks (REA-0002 S2;
 * the security review of the declaration), against the running service and
 * PostgreSQL under the real roles (C22.3), each case made deterministic by a
 * second connection that holds the row of the folder locked while the call
 * has passed its checks before the lock and waits for it: a scope locked in
 * that time is refused with {@code SCOPE_LOCKED} and takes no version; a
 * selector that a rename gave to another folder in that time names that
 * folder, and the declaration stores its identity. And a declaration in a
 * scope whose history holds more paired field definitions than one statement
 * can bind as parameters is decided from the declaration alone and accepted.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
@OidcSecurity(claims = @Claim(key = "azp", value = WithoutRealm.CONSOLE))
class FolderDeclarationFreshnessIT {

    /** More paired definitions than the 65535 parameters PostgreSQL takes in one statement. */
    private static final int HISTORY = 70_000;

    private static final ExecutorService CALLER = Executors.newSingleThreadExecutor();

    @AfterAll
    static void stopTheCaller() {
        CALLER.shutdownNow();
    }

    @Test
    void a_scope_locked_while_the_declaration_waits_for_its_locks_takes_no_version() throws Exception {
        String scope = "fresh-scope-lock";
        String scopeId = DatabaseResource.scope(scope);
        String token = declared(scope, "reports");
        try (Connection holder = DatabaseResource.openAsSuperuser(); Statement statement = holder.createStatement()) {
            lock(statement, scopeId, "reports");
            Future<Response> waiting = CALLER.submit(() -> declare(scope, "reports", token,
                declaration("reports", null, "{\"note\":{\"type\":\"text\"}}")));
            awaitWaiting(waiting);
            statement.execute("UPDATE platform.scope SET locked = true WHERE id = '" + scopeId + "'");
            holder.commit();

            Response refused = waiting.get(30, TimeUnit.SECONDS);
            refusedFolder(refused, "SCOPE_LOCKED", 409, "folder_declare");
        } finally {
            DatabaseResource.execute("UPDATE platform.scope SET locked = false WHERE id = '" + scopeId + "'");
        }
        assertThat(schemaRows(scopeId, "reports", "schema_version")).as("no version").isZero();
        assertThat(token(read(scope, "reports"))).as("the folder is unchanged").isEqualTo(token);
    }

    @Test
    void a_selector_a_rename_gave_to_another_folder_while_the_declaration_waits_names_that_folder()
            throws Exception {
        String scope = "fresh-rename";
        String scopeId = DatabaseResource.scope(scope);
        declared(scope, "alpha");
        declared(scope, "beta");
        declared(scope, "reports");
        Response first = declaredWith(scope, "reports",
            "{\"link\":{\"type\":\"ref\",\"target\":[\"alpha\",\"beta\"]}}");
        String alpha = folderId(scopeId, "alpha");
        String beta = folderId(scopeId, "beta");

        try (Connection holder = DatabaseResource.openAsSuperuser(); Statement statement = holder.createStatement()) {
            lock(statement, scopeId, "reports");
            Future<Response> waiting = CALLER.submit(() -> declare(scope, "reports", token(first),
                declaration("reports", null, "{\"link\":{\"type\":\"ref\",\"target\":[\"alpha\"]}}")));
            awaitWaiting(waiting);
            statement.execute("UPDATE documents.folder SET selector = 'gamma' WHERE id = '" + alpha + "'");
            statement.execute("UPDATE documents.folder SET selector = 'alpha' WHERE id = '" + beta + "'");
            holder.commit();

            Response declaredNow = waiting.get(30, TimeUnit.SECONDS);
            assertThat(declaredNow.statusCode()).as(declaredNow.asString()).isEqualTo(200);
            assertThat(declaredNow.jsonPath().getList("fields.link.target")).containsExactly("alpha");
        }
        assertThat(DatabaseResource.textAsRuntime(DatabaseResource.TENANT, DatabaseResource.WRITER, "SELECT "
            + "t.folder_id::text FROM schema_target_folder t JOIN schema_version_field m ON m.id = "
            + "t.schema_version_field_id JOIN schema_version v ON v.id = m.schema_version_id WHERE v.folder_id = '"
            + folderId(scopeId, "reports") + "' AND v.number = 2"))
            .as("the folder that carries the selector once the locks are held, not the one that carried it before")
            .isEqualTo(beta);
    }

    @Test
    void a_declaration_in_a_scope_with_a_large_history_is_decided_from_the_declaration() {
        String scope = "fresh-history";
        String scopeId = DatabaseResource.scope(scope);
        declared(scope, "history");
        declared(scope, "fresh");
        String history = folderId(scopeId, "history");
        DatabaseResource.execute("INSERT INTO documents.schema_version (id, tenant_id, scope_id, folder_id, number, "
            + "meta_schema_version, created_at) VALUES (gen_random_uuid(), '" + DatabaseResource.TENANT + "', '"
            + scopeId + "', '" + history + "', 1, 1, now())",
            "INSERT INTO documents.field_definition (id, tenant_id, scope_id, folder_id, name, type, inverse, "
                + "created_in, acyclic_from_version) SELECT gen_random_uuid(), '" + DatabaseResource.TENANT + "', '"
                + scopeId + "', '" + history + "', 'f' || n, 'ref', 'back_' || n, 1, NULL "
                + "FROM generate_series(1, " + HISTORY + ") AS n");
        try {
            assertThat(DatabaseResource.countPastPolicies("SELECT count(*) FROM documents.field_definition WHERE "
                + "scope_id = '" + scopeId + "' AND inverse IS NOT NULL")).as("the history of the scope")
                .isEqualTo(HISTORY);

            Response accepted = declaredWith(scope, "fresh", "{\"towards\":{\"type\":\"ref\",\"target\":"
                + "[\"history\"],\"inverse\":\"from_fresh\"},\"note\":{\"type\":\"text\"}}");
            assertThat(accepted.jsonPath().getLong("schema_version")).isEqualTo(1);

            Response taken = declare(scope, "fresh", token(accepted), declaration("fresh", null, "{\"towards\":"
                + "{\"type\":\"ref\",\"target\":[\"history\"],\"inverse\":\"from_fresh\"},\"other\":{\"type\":"
                + "\"ref\",\"target\":[\"history\"],\"inverse\":\"f12345\"}}"));
            refusedFolder(taken, "DECLARATION_CONFLICT", 409, "folder_declare");
            assertThat(taken.jsonPath().getList("data.offenders")).as("the one relevant conflict of the history")
                .containsExactly("fields.other.inverse");
        } finally {
            DatabaseResource.execute("DELETE FROM documents.field_definition WHERE folder_id = '" + history + "'",
                "DELETE FROM documents.schema_version WHERE folder_id = '" + history + "'");
        }
    }

    /** Locks the row of the folder {@code selector} of {@code scopeId} in the transaction of {@code statement}. */
    private static void lock(Statement statement, String scopeId, String selector) throws SQLException {
        statement.execute("SELECT 1 FROM documents.folder WHERE scope_id = '" + scopeId + "' AND selector = '"
            + selector + "' FOR UPDATE");
    }

    /** Waits until another session waits for a lock, the declaration of {@code waiting}, while it runs. */
    private static void awaitWaiting(Future<Response> waiting) throws InterruptedException, ExecutionException {
        for (int attempt = 0; attempt < 200; attempt++) {
            if (DatabaseResource.countPastPolicies("SELECT count(*) FROM pg_stat_activity WHERE wait_event_type = "
                    + "'Lock' AND pid <> pg_backend_pid()") > 0) {
                return;
            }
            try {
                Response early = waiting.get(50, TimeUnit.MILLISECONDS);
                throw new AssertionError("the declaration ended before it waited for the lock of the folder row: "
                    + early.asString());
            } catch (TimeoutException stillRunning) {
                // the declaration runs on and has not reached the lock yet
            }
        }
        throw new AssertionError("the declaration never waited for the lock of the folder row");
    }

    private static String folderId(String scopeId, String selector) {
        return DatabaseResource.textAsRuntime(DatabaseResource.TENANT, DatabaseResource.WRITER, "SELECT id::text "
            + "FROM folder WHERE scope_id = '" + scopeId + "' AND selector = '" + selector + "'");
    }
}
