/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.schema;

import ai.kumbuka.documents.DatabaseResource;
import ai.kumbuka.documents.WithoutRealm;
import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static ai.kumbuka.documents.DatabaseResource.LOCKED_ID;
import static ai.kumbuka.documents.DatabaseResource.TENANT;
import static ai.kumbuka.documents.DatabaseResource.VISIBLE_ID;
import static ai.kumbuka.documents.DatabaseResource.WRITER;
import static ai.kumbuka.documents.schema.SchemaRows.export;
import static ai.kumbuka.documents.schema.SchemaRows.id;
import static ai.kumbuka.documents.schema.SchemaRows.queued;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The invariants of the export job that the database holds under the runtime
 * role (V4; REA-0001 S13; the data model of both editions, class ExportJob):
 * the four states; the state held on the row -- started unless queued,
 * finished when done or failed, an error when failed, an archive when done,
 * and the times in order; and one waiting or running job per scope
 * (EXPORT_RUNNING), held by the partial unique index uq_export_job_one_running,
 * also for two starts at the same time.
 *
 * <p>The first test observes under the runtime role that a row of each state
 * with its columns is admitted, and guards nothing. The test of two starts at
 * the same time commits both starts under the runtime role, each in a
 * transaction of its own, the second while the first is still open; its red
 * state is the index dropped, under which both commit without the second
 * waiting. The test of a done job beside a running one first observes the
 * admission; its red state replaces the partial index by one of the same name
 * on (tenant_id, scope_id) without the condition on the state, under which the
 * done job is refused, and it puts back the partial index with the name,
 * columns and condition of V4. The running job it seeds is the one committed
 * row of its scope, so that the replacement index can be built. Every other
 * test lays the rows it needs down as the superuser, runs the statement it
 * judges under the runtime role and observes the database
 * refuse it, takes the one protection away as the migrator, observes the same
 * statement succeed under the runtime role, and puts the protection back in a
 * finally and observes it in force again (C22.4). Each row such a test judges
 * breaks one rule and keeps every other, so that the refusal names the rule it
 * breaks.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
class ExportJobGuardIT {

    private static final String TABLE = "documents.export_job";

    /** Created at {@link SchemaRows#TIME}, started an hour later, finished two hours later. */
    private static final String STARTED = "'2026-12-19T07:00:00Z'";
    private static final String FINISHED = "'2026-12-19T08:00:00Z'";
    private static final String BEFORE = "'2026-12-19T05:00:00Z'";
    private static final String ARCHIVE = "'archive-digest'";

    @AfterEach
    void clear() {
        SchemaRows.clear();
    }

    @Test
    void every_state_of_a_job_is_admitted_with_its_columns() {
        assertThat(DatabaseResource.asRuntime(TENANT, WRITER, queued(id(), TENANT, VISIBLE_ID, "admitted")))
            .as("a waiting job").isEqualTo(1);
        assertThat(DatabaseResource.asRuntime(TENANT, WRITER, running("admitted", STARTED)))
            .as("a running job").isEqualTo(1);
        assertThat(DatabaseResource.asRuntime(TENANT, WRITER, export(id(), TENANT, VISIBLE_ID, "admitted", "'done'",
                STARTED, FINISHED, "NULL", ARCHIVE)))
            .as("a finished job with its archive").isEqualTo(1);
        assertThat(DatabaseResource.asRuntime(TENANT, WRITER, export(id(), TENANT, VISIBLE_ID, "admitted", "'failed'",
                STARTED, FINISHED, "'the archive could not be written'", "NULL")))
            .as("a failed job with its error").isEqualTo(1);
    }

    @Test
    void an_unknown_state_is_refused() {
        assertGuard(export(id(), TENANT, VISIBLE_ID, "unknown", "'cancelled'", STARTED, "NULL", "NULL", "NULL"),
            "ck_export_job_state", "CHECK (state IN ('queued', 'running', 'done', 'failed'))", "a state of no job");
    }

    @Test
    void a_job_has_started_exactly_when_it_no_longer_waits() {
        String definition = "CHECK ((started_at IS NULL) = (state = 'queued'))";
        assertGuard(export(id(), TENANT, VISIBLE_ID, "started", "'queued'", STARTED, "NULL", "NULL", "NULL"),
            "ck_export_job_started", definition, "a waiting job that has started");
        assertGuard(running("started", "NULL"), "ck_export_job_started", definition,
            "a running job that has not started");
    }

    @Test
    void a_job_has_finished_exactly_when_it_is_done_or_failed() {
        assertGuard(export(id(), TENANT, VISIBLE_ID, "finished", "'done'", STARTED, "NULL", "NULL", ARCHIVE),
            "ck_export_job_finished", "CHECK ((finished_at IS NOT NULL) = (state IN ('done', 'failed')))",
            "a done job that has not finished");
    }

    @Test
    void a_done_job_carries_its_archive() {
        assertGuard(export(id(), TENANT, VISIBLE_ID, "archive", "'done'", STARTED, FINISHED, "NULL", "NULL"),
            "ck_export_job_archive", "CHECK ((archive_digest IS NOT NULL) = (state = 'done'))",
            "a done job without its archive");
    }

    @Test
    void a_job_carries_an_error_exactly_when_it_failed() {
        String definition = "CHECK ((error IS NOT NULL) = (state = 'failed'))";
        assertGuard(export(id(), TENANT, VISIBLE_ID, "error", "'failed'", STARTED, FINISHED, "NULL", "NULL"),
            "ck_export_job_error", definition, "a failed job without its error");
        assertGuard(export(id(), TENANT, VISIBLE_ID, "error", "'queued'", "NULL", "NULL", "'no error yet'", "NULL"),
            "ck_export_job_error", definition, "a waiting job with an error");
    }

    @Test
    void the_times_of_a_job_follow_its_lifecycle() {
        String definition = "CHECK ((started_at IS NULL OR created_at <= started_at) AND (finished_at IS NULL OR "
            + "started_at IS NULL OR started_at <= finished_at))";
        assertGuard(running("order", BEFORE), "ck_export_job_time_order", definition,
            "a job started before it was created");
        assertGuard(export(id(), TENANT, VISIBLE_ID, "order", "'done'", FINISHED, STARTED, "NULL", ARCHIVE),
            "ck_export_job_time_order", definition, "a job finished before it started");
    }

    @Test
    void one_job_waits_or_runs_per_scope() {
        DatabaseResource.execute(queued(id(), TENANT, VISIBLE_ID, "one-running"));
        String secondWaiting = queued(id(), TENANT, VISIBLE_ID, "one-running");
        String runningBeside = running("one-running", STARTED);
        String index = "uq_export_job_one_running";

        assertThat(DatabaseResource.asRuntime(TENANT, WRITER, export(id(), TENANT, VISIBLE_ID, "one-running",
                "'done'", STARTED, FINISHED, "NULL", ARCHIVE)))
            .as("a done job beside a waiting one").isEqualTo(1);
        assertThat(DatabaseResource.asRuntime(TENANT, WRITER, queued(id(), TENANT, LOCKED_ID, "one-running")))
            .as("a waiting job in another scope").isEqualTo(1);
        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, secondWaiting))
            .as("a second waiting job in the scope").hasMessageContaining(index);
        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, runningBeside))
            .as("a running job beside a waiting one in the scope").hasMessageContaining(index);

        DatabaseResource.asMigrator("DROP INDEX documents." + index);
        try {
            assertThat(DatabaseResource.asRuntime(TENANT, WRITER, secondWaiting))
                .as("RED STATE: without " + index + ", a scope holds two waiting jobs").isEqualTo(1);
            assertThat(DatabaseResource.asRuntime(TENANT, WRITER, runningBeside))
                .as("RED STATE: without " + index + ", a job runs beside a waiting one in the scope").isEqualTo(1);
        } finally {
            DatabaseResource.asMigrator("CREATE UNIQUE INDEX " + index + " ON " + TABLE + " (tenant_id, scope_id) "
                + "WHERE state IN ('queued', 'running')");
        }
        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, secondWaiting))
            .as("the index is back in force, a second waiting job").hasMessageContaining(index);
        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, runningBeside))
            .as("the index is back in force, a running job beside").hasMessageContaining(index);
    }

    @Test
    void a_done_job_is_admitted_beside_a_running_one() {
        DatabaseResource.execute(running("beside-running", STARTED));
        String doneBeside = export(id(), TENANT, VISIBLE_ID, "beside-running", "'done'", STARTED, FINISHED, "NULL",
            ARCHIVE);
        String index = "uq_export_job_one_running";
        String partial = "CREATE UNIQUE INDEX " + index + " ON " + TABLE + " (tenant_id, scope_id) "
            + "WHERE state IN ('queued', 'running')";

        assertThat(DatabaseResource.asRuntime(TENANT, WRITER, doneBeside))
            .as("a done job beside a committed running one in the same scope").isEqualTo(1);

        DatabaseResource.asMigrator("DROP INDEX documents." + index,
            "CREATE UNIQUE INDEX " + index + " ON " + TABLE + " (tenant_id, scope_id)");
        try {
            assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, doneBeside))
                .as("RED STATE: with " + index + " unique on the scope for every state, a done job beside a "
                    + "running one is refused").hasMessageContaining(index);
        } finally {
            DatabaseResource.asMigrator("DROP INDEX IF EXISTS documents." + index, partial);
        }
        assertThat(DatabaseResource.asRuntime(TENANT, WRITER, doneBeside))
            .as("the partial index is back, a done job beside a running one is admitted again").isEqualTo(1);
    }

    @Test
    void two_starts_at_the_same_time_leave_one_waiting_job() throws Exception {
        String index = "uq_export_job_one_running";

        assertThat(concurrentStarts())
            .as("the second of two starts in one scope waits for the first and is refused once it commits")
            .startsWith("waited=true; ").contains(index);

        DatabaseResource.asMigrator("DROP INDEX documents." + index);
        try {
            assertThat(concurrentStarts())
                .as("RED STATE: without " + index + ", two starts at the same time both commit a waiting job")
                .isEqualTo("waited=false; committed");
        } finally {
            SchemaRows.clear();
            DatabaseResource.asMigrator("CREATE UNIQUE INDEX " + index + " ON " + TABLE + " (tenant_id, scope_id) "
                + "WHERE state IN ('queued', 'running')");
        }
        assertThat(concurrentStarts()).as("the index is back in force for two starts at the same time")
            .startsWith("waited=true; ").contains(index);
    }

    /**
     * Starts a job of the visible scope in an open transaction of the runtime
     * role, starts a second in another while the first is open, commits the
     * first, and answers whether the second waited for it and how it ended:
     * {@code committed} or the message of its refusal.
     */
    private static String concurrentStarts() throws Exception {
        SchemaRows.clear();
        try (Connection first = DatabaseResource.openAsRuntime(TENANT, WRITER)) {
            SchemaRows.query(first, queued(id(), TENANT, VISIBLE_ID, "concurrent"));
            CompletableFuture<String> second = CompletableFuture.supplyAsync(() -> {
                try (Connection connection = DatabaseResource.openAsRuntime(TENANT, WRITER)) {
                    SchemaRows.query(connection, queued(id(), TENANT, VISIBLE_ID, "concurrent"));
                    connection.commit();
                    return "committed";
                } catch (SQLException e) {
                    return e.getMessage();
                }
            });
            boolean waited;
            try {
                second.get(2, TimeUnit.SECONDS);
                waited = false;
            } catch (TimeoutException stillWaiting) {
                waited = true;
            }
            first.commit();
            return "waited=" + waited + "; " + second.get(10, TimeUnit.SECONDS);
        }
    }

    /** A running job of the visible scope, started at {@code startedAt} (an SQL literal). */
    private static String running(String requester, String startedAt) {
        return export(id(), TENANT, VISIBLE_ID, requester, "'running'", startedAt, "NULL", "NULL", "NULL");
    }

    /** {@code insert} is refused by the check {@code name}; red without it; refused again once it is back. */
    private static void assertGuard(String insert, String name, String definition, String what) {
        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, insert))
            .as(what).hasMessageContaining(name);

        DatabaseResource.asMigrator("ALTER TABLE " + TABLE + " DROP CONSTRAINT " + name);
        try {
            assertThat(DatabaseResource.asRuntime(TENANT, WRITER, insert))
                .as("RED STATE: without " + name + ", the database lays down " + what).isEqualTo(1);
        } finally {
            DatabaseResource.asMigrator("ALTER TABLE " + TABLE + " ADD CONSTRAINT " + name + " " + definition);
        }
        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, insert))
            .as("the check " + name + " is back in force").hasMessageContaining(name);
    }
}
