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
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A write of the values of a section and a raise of its document at the same
 * moment, against PostgreSQL under the runtime role (REA-0002 S3, S4): both
 * take the lock of the document first, and the write reads the schema version
 * of the document under that lock, so that every value of a section fits the
 * version its document carries once both have ended. The folder holds version
 * 1, whose choice {@code status} takes {@code parked}, and version 2, which
 * withdraws it. Made deterministic first: a second connection holds the row of
 * the document while the write waits for it and sets version 2 as a raise
 * does; the write, which reads the version under the lock, is refused. The red
 * state is recorded beside it: the database itself takes {@code parked} on a
 * section of a document of version 2, so the check under the lock is the one
 * wall of a choice, and a check that read the version before the lock would
 * lay the value down. Then several rounds released together by a barrier: one
 * of the two succeeds, the other is refused, and the store holds a state that
 * fits the version. And a raise that waits for the row of its folder, which a
 * second connection holds as a declaration holds it while it lays down
 * version 3, raises the document to version 3: it reads the version in force
 * under the shared lock of the row, once the declaration has committed.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
@OidcSecurity(claims = @Claim(key = "azp", value = WithoutRealm.CONSOLE))
class ConcurrentRaiseIT {

    private static final int ROUNDS = 6;
    private static final String FOLDER = "reports";
    private static final String TITLED = "{\"title\":\"Intro\",\"body\":\"Some text.\"}";
    private static final String VERSION_1 = "{\"status\":{\"type\":\"choice\",\"choices\":[{\"name\":\"open\"},"
        + "{\"name\":\"parked\"}]}}";
    private static final String VERSION_2 = "{\"status\":{\"type\":\"choice\",\"choices\":[{\"name\":\"open\"}]}}";
    private static final ExecutorService CALLERS = Executors.newFixedThreadPool(2);

    @AfterAll
    static void stopTheCallers() {
        CALLERS.shutdownNow();
    }

    @Test
    void a_write_that_waits_for_the_lock_of_the_document_is_checked_against_the_version_set_meanwhile()
            throws Exception {
        String scope = "raise-race-held";
        String scopeId = DatabaseResource.scope(scope);
        ValueCalls.declared(scope, FOLDER, VERSION_1);
        ValueCalls.created(Surface.REST, scope, FOLDER, "held", "{\"status\":\"open\"}");
        MoveCalls.Answer intro = ValueCalls.written(Surface.REST, scope, FOLDER, "held", "intro", null, TITLED,
            null);
        ValueCalls.declared(scope, FOLDER, VERSION_2);
        String document = id(scopeId, "SELECT id::text FROM document WHERE scope_id = '" + scopeId
            + "' AND slug = 'held'");
        String second = id(scopeId, "SELECT v.id::text FROM schema_version v JOIN folder f ON f.id = v.folder_id "
            + "WHERE f.scope_id = '" + scopeId + "' AND f.selector = '" + FOLDER + "' AND v.number = 2");

        try (Connection holder = DatabaseResource.openAsSuperuser(); Statement statement = holder.createStatement()) {
            statement.execute("SELECT 1 FROM documents.document WHERE id = '" + document + "' FOR UPDATE");
            Future<MoveCalls.Answer> waiting = CALLERS.submit(() -> ValueCalls.write(Surface.REST, scope, FOLDER,
                "held", "intro", ValueCalls.token(intro), null, "{\"status\":\"parked\"}", null));
            awaitWaiting(waiting);
            statement.execute("UPDATE documents.document SET schema_version_id = '" + second + "', version = "
                + "version + 1, conflict_token = clock_timestamp(), updated_at = clock_timestamp() WHERE id = '"
                + document + "'");
            holder.commit();

            ValueCalls.refused(Surface.REST, waiting.get(30, TimeUnit.SECONDS), "VALUE_UNDECLARED", 422,
                List.of("values.status"));
        }
        assertThat(ValueCalls.sectionRows(scopeId, FOLDER, "held", "intro", "field_value"))
            .as("no value of the section was laid down against version 1").isZero();

        String status = id(scopeId, "SELECT d.id::text FROM field_definition d JOIN folder f ON f.id = d.folder_id "
            + "WHERE f.scope_id = '" + scopeId + "' AND f.selector = '" + FOLDER + "' AND d.name = 'status'");
        String section = id(scopeId, "SELECT id::text FROM section WHERE document_id = '" + document
            + "' AND slug = 'intro'");
        assertThat(inserted(scopeId, section, status, "parked"))
            .as("RED STATE: the database itself lays parked down on a section of a document of version 2, which "
                + "still declares status; only the check under the lock of the document refuses it, so a check "
                + "that read version 1 before the lock would have written it").isEqualTo(1);
    }

    @Test
    void a_write_of_a_section_and_a_raise_released_together_leave_every_value_fitting_the_version() throws Exception {
        String scope = "raise-race-rounds";
        String scopeId = DatabaseResource.scope(scope);
        ValueCalls.declared(scope, FOLDER, VERSION_1);
        List<String> sectionTokens = new ArrayList<>();
        for (int round = 0; round < ROUNDS; round++) {
            ValueCalls.created(Surface.REST, scope, FOLDER, "round-" + round, "{\"status\":\"open\"}");
            sectionTokens.add(ValueCalls.token(ValueCalls.written(Surface.REST, scope, FOLDER, "round-" + round,
                "intro", null, TITLED, null)));
        }
        ValueCalls.declared(scope, FOLDER, VERSION_2);

        for (int round = 0; round < ROUNDS; round++) {
            String slug = "round-" + round;
            String documentToken = ValueCalls.token(ValueCalls.read(Surface.REST, scope, FOLDER, slug));
            String sectionToken = sectionTokens.get(round);
            CyclicBarrier start = new CyclicBarrier(2);
            Future<MoveCalls.Answer> write = CALLERS.submit(() -> {
                start.await(10, TimeUnit.SECONDS);
                return ValueCalls.write(Surface.REST, scope, FOLDER, slug, "intro", sectionToken, null,
                    "{\"status\":\"parked\"}", null);
            });
            Future<MoveCalls.Answer> raise = CALLERS.submit(() -> {
                start.await(10, TimeUnit.SECONDS);
                return ValueCalls.raise(Surface.REST, scope, FOLDER, slug, documentToken, null, null);
            });
            MoveCalls.Answer written = write.get(30, TimeUnit.SECONDS);
            MoveCalls.Answer raised = raise.get(30, TimeUnit.SECONDS);
            String described = written.status() + " " + written.raw() + " / " + raised.status() + " " + raised.raw();

            assertThat(written.refused() != raised.refused()).as("exactly one of the two succeeds: " + described)
                .isTrue();
            MoveCalls.Answer refused = written.refused() ? written : raised;
            assertThat(refused.status()).as(described).isEqualTo(422);
            assertThat(refused.body().getList("data.offenders")).as(described).containsExactly(written.refused()
                ? "values.status" : "sections.intro.values.status");
            long carried = DatabaseResource.asRuntime(DatabaseResource.TENANT, DatabaseResource.WRITER, "SELECT "
                + "v.number FROM document d JOIN schema_version v ON v.id = d.schema_version_id WHERE d.scope_id = '"
                + scopeId + "' AND d.slug = '" + slug + "'");
            long parked = DatabaseResource.countPastPolicies("SELECT count(*) FROM documents.field_value_item i JOIN "
                + "documents.field_value v ON v.id = i.field_value_id JOIN documents.section s ON s.id = v.section_id "
                + "JOIN documents.document d ON d.id = s.document_id WHERE d.scope_id = '" + scopeId + "' AND d.slug "
                + "= '" + slug + "' AND i.value = 'parked'");
            assertThat(parked).as("every value of the section fits the version " + carried + " the document carries: "
                + described).isEqualTo(carried == 1 ? 1 : 0);
            assertThat(carried).as(described).isEqualTo(raised.refused() ? 1 : 2);
        }
    }

    @Test
    void a_raise_that_waits_for_a_declaration_holding_the_folder_row_raises_to_the_version_it_committed()
            throws Exception {
        String scope = "raise-race-declared";
        String scopeId = DatabaseResource.scope(scope);
        ValueCalls.declared(scope, FOLDER, VERSION_1);
        ValueCalls.created(Surface.REST, scope, FOLDER, "waits", "{\"status\":\"open\"}");
        ValueCalls.declared(scope, FOLDER, VERSION_2);
        String token = ValueCalls.token(ValueCalls.read(Surface.REST, scope, FOLDER, "waits"));
        String folder = id(scopeId, "SELECT id::text FROM folder WHERE scope_id = '" + scopeId + "' AND selector = '"
            + FOLDER + "'");
        String status = id(scopeId, "SELECT id::text FROM field_definition WHERE folder_id = '" + folder
            + "' AND name = 'status'");
        String third = java.util.UUID.randomUUID().toString();
        String member = java.util.UUID.randomUUID().toString();
        String rows = "'" + DatabaseResource.TENANT + "', '" + scopeId + "'";

        try (Connection holder = DatabaseResource.openAsSuperuser(); Statement statement = holder.createStatement()) {
            statement.execute("SELECT 1 FROM documents.folder WHERE id = '" + folder + "' FOR UPDATE");
            Future<MoveCalls.Answer> waiting = CALLERS.submit(() -> ValueCalls.raise(Surface.REST, scope, FOLDER,
                "waits", token, null, null));
            awaitWaiting(waiting);
            statement.execute("INSERT INTO documents.schema_version (id, tenant_id, scope_id, folder_id, number, "
                + "meta_schema_version, created_at) VALUES ('" + third + "', " + rows + ", '" + folder + "', 3, 1, "
                + "now())");
            statement.execute("INSERT INTO documents.schema_version_field (id, tenant_id, scope_id, "
                + "schema_version_id, field_definition_id, ordinal, required, many, description, maintained, "
                + "resolution_obligation) VALUES ('" + member + "', " + rows + ", '" + third + "', '" + status
                + "', 0, false, false, NULL, 'caller', false)");
            statement.execute("INSERT INTO documents.schema_choice_value (id, tenant_id, scope_id, "
                + "schema_version_field_id, name, description, ordinal) VALUES (gen_random_uuid(), " + rows + ", '"
                + member + "', 'open', NULL, 0)");
            holder.commit();

            MoveCalls.Answer raised = waiting.get(30, TimeUnit.SECONDS);
            assertThat(raised.refused()).as(raised.raw()).isFalse();
            assertThat(raised.body().getLong("fields.schema_version"))
                .as("the raise reads the version in force once the declaration that held the row has committed")
                .isEqualTo(3);
        }
    }

    /** The one text {@code query} answers as the runtime role, which must answer one. */
    private static String id(String scopeId, String query) {
        String found = DatabaseResource.textAsRuntime(DatabaseResource.TENANT, DatabaseResource.WRITER, query);
        assertThat(found).as("found in " + scopeId + ": " + query).isNotEmpty();
        return found;
    }

    /**
     * The rows an insert of the value {@code value} of {@code definition} on
     * {@code section} lays down as the runtime role, in a transaction that is
     * rolled back, so that nothing of it outlives the test.
     */
    private static long inserted(String scopeId, String section, String definition, String value) {
        return DatabaseResource.asRuntime(DatabaseResource.TENANT, DatabaseResource.WRITER, "WITH laid AS (INSERT "
            + "INTO field_value (id, tenant_id, scope_id, document_id, section_id, field_definition_id) VALUES "
            + "(gen_random_uuid(), '" + DatabaseResource.TENANT + "', '" + scopeId + "', NULL, '" + section + "', '"
            + definition + "') RETURNING id, tenant_id, scope_id) INSERT INTO field_value_item (id, tenant_id, "
            + "scope_id, field_value_id, position, value) SELECT gen_random_uuid(), tenant_id, scope_id, id, 0, '"
            + value + "' FROM laid");
    }

    /** Waits until another session waits for a lock, the call of {@code waiting}, while it runs. */
    private static void awaitWaiting(Future<MoveCalls.Answer> waiting) throws InterruptedException,
            ExecutionException {
        for (int attempt = 0; attempt < 200; attempt++) {
            if (DatabaseResource.countPastPolicies("SELECT count(*) FROM pg_stat_activity WHERE wait_event_type = "
                    + "'Lock' AND pid <> pg_backend_pid()") > 0) {
                return;
            }
            try {
                MoveCalls.Answer early = waiting.get(50, TimeUnit.MILLISECONDS);
                throw new AssertionError("the call ended before it waited for the lock: " + early.raw());
            } catch (TimeoutException stillRunning) {
                // the call runs on and has not reached the lock yet
            }
        }
        throw new AssertionError("the call never waited for the lock");
    }
}
