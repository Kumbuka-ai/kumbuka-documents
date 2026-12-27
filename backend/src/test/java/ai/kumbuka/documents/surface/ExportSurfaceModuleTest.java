/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.surface;

import ai.kumbuka.documents.domain.CallFacts;
import ai.kumbuka.documents.domain.CommunityTypeCatalogue;
import ai.kumbuka.documents.domain.DocumentService;
import ai.kumbuka.documents.domain.DocumentsException;
import ai.kumbuka.documents.domain.ExportCursor;
import ai.kumbuka.documents.domain.ExportFile;
import ai.kumbuka.documents.domain.ExportJobView;
import ai.kumbuka.documents.domain.ExportObject;
import ai.kumbuka.documents.domain.ExportService;
import ai.kumbuka.documents.domain.RunningExport;
import ai.kumbuka.documents.platform.CallFactsSource;
import ai.kumbuka.documents.platform.ScopeDirectory;
import ai.kumbuka.documents.tenancy.TenantContext;
import io.quarkus.security.ForbiddenException;
import jakarta.transaction.Transactional;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import java.io.ByteArrayInputStream;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * The order of the steps of the listing, the fetch and the deletion of export
 * jobs in the entry class (REA-0001 S13; C1.3, C1.4), against a mocked
 * directory, a mocked gate and transactions the test watches: a cursor of
 * another tenant or scope is refused before the scope is looked at; a scope
 * the caller does not see is {@code NOT_FOUND} before the gate is asked, and
 * a refusal of the permission by the gate {@code SCOPE_READ_ONLY}; the job of
 * a fetch is read in a transaction of its own, which has ended before the
 * object is opened in the store, and the fetch itself opens none; the three
 * steps of a deletion run in a transaction, outside any, and in a transaction,
 * and a failure of the second leaves the third undone; a refusal of the first
 * step reaches the caller as the gate raised it.
 */
class ExportSurfaceModuleTest {

    private static final UUID TENANT = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final UUID OTHER_TENANT = UUID.fromString("00000000-0000-4000-8000-000000000002");
    private static final UUID SCOPE_ID = UUID.fromString("00000000-0000-4000-8000-000000000010");
    private static final UUID JOB = UUID.fromString("0b1c2d3e-4f50-4617-8899-aabbccddeeff");
    private static final String SCOPE = "probe-documents";
    private static final Caller CALLER = new Caller("probe-writer", Set.of("owner"), false);
    private static final Optional<CallFacts> DIRECT = Optional.of(new CallFacts(false, true));
    private static final ExportFile MANIFEST = ExportFile.parse("manifest.json").orElseThrow();
    private static final ExportJobView DONE = new ExportJobView(JOB, SCOPE_ID, "done", Optional.empty(),
        "probe-writer", Instant.parse("2026-12-24T10:00:00Z"), Optional.of(Instant.parse("2026-12-24T10:00:01Z")),
        Optional.of(Instant.parse("2026-12-24T10:00:02Z")), Optional.empty(), Optional.of("0".repeat(64)));

    private ScopeDirectory directory;
    private ExportService exports;
    private Watched transactions;
    private AdministrationSurface administration;

    @BeforeEach
    void setUp() {
        directory = mock(ScopeDirectory.class);
        exports = mock(ExportService.class);
        TenantContext tenants = mock(TenantContext.class);
        when(tenants.current()).thenReturn(TENANT);
        CallFactsSource facts = mock(CallFactsSource.class);
        when(facts.facts()).thenReturn(DIRECT);
        Watched watched = new Watched();
        transactions = watched;
        administration = new AdministrationSurface(mock(DocumentService.class), directory,
            mock(AnswerShape.class), facts, mock(ai.kumbuka.documents.domain.AttachmentService.class), tenants,
            exports, mock(ExportRunner.class), new CommunityTypeCatalogue()) {
            @Override
            Transactions transactions() {
                return watched;
            }
        };
    }

    @Test
    void a_cursor_of_another_tenant_or_scope_is_foreign_before_the_scope_is_looked_at() {
        for (ExportCursor foreign : List.of(new ExportCursor(OTHER_TENANT, SCOPE, Instant.EPOCH, JOB),
                new ExportCursor(TENANT, "locked-documents", Instant.EPOCH, JOB))) {
            assertThatThrownBy(() -> administration.exports(new ExportPaging(SCOPE, 50, Optional.of(foreign)), CALLER))
                .isInstanceOfSatisfying(SurfaceException.class, refused -> {
                    assertThat(refused.code()).isEqualTo(RefusalCode.CURSOR_FOREIGN);
                    assertThat(refused.offenders()).containsExactly("after");
                });
        }
        verifyNoInteractions(directory, exports);
    }

    @Test
    void an_unseen_scope_is_not_found_before_the_gate_and_a_refused_permission_is_read_only_on_every_call() {
        when(directory.visible(anyString(), any(), anyString())).thenReturn(Optional.empty());
        refused(() -> administration.exports(new ExportPaging(SCOPE, 50, Optional.empty()), CALLER),
            DocumentsException.Reason.NOT_FOUND);
        refused(() -> administration.fetch(new ExportFetching(SCOPE, JOB, MANIFEST), CALLER),
            DocumentsException.Reason.NOT_FOUND);
        refused(() -> administration.delete(new ExportReading(SCOPE, JOB), CALLER),
            DocumentsException.Reason.NOT_FOUND);
        verifyNoInteractions(exports);

        seen();
        when(exports.list(anyString(), any(), any(), any())).thenThrow(new ForbiddenException());
        when(exports.fetch(anyString(), any(), any(), any())).thenThrow(new ForbiddenException());
        when(exports.delete(anyString(), any(), any(), any())).thenThrow(new ForbiddenException());
        refused(() -> administration.exports(new ExportPaging(SCOPE, 50, Optional.empty()), CALLER),
            DocumentsException.Reason.SCOPE_READ_ONLY);
        refused(() -> administration.fetch(new ExportFetching(SCOPE, JOB, MANIFEST), CALLER),
            DocumentsException.Reason.SCOPE_READ_ONLY);
        refused(() -> administration.delete(new ExportReading(SCOPE, JOB), CALLER),
            DocumentsException.Reason.SCOPE_READ_ONLY);
    }

    @Test
    void the_job_of_a_fetch_is_read_in_a_transaction_that_has_ended_before_the_object_is_opened() throws Exception {
        seen();
        List<String> steps = new ArrayList<>();
        when(exports.fetch(SCOPE, SCOPE_ID, JOB, DIRECT)).thenAnswer(call -> {
            steps.add("fetch in a transaction: " + transactions.open);
            return DONE;
        });
        ExportObject object = new ExportObject(MANIFEST, new ByteArrayInputStream(new byte[0]), 0, () -> { });
        when(exports.open(SCOPE, SCOPE_ID, DONE, MANIFEST, DIRECT)).thenAnswer(call -> {
            steps.add("open in a transaction: " + transactions.open);
            return object;
        });

        ExportFetched fetched = administration.fetch(new ExportFetching(SCOPE, JOB, MANIFEST), CALLER);

        assertThat(steps).containsExactly("fetch in a transaction: true", "open in a transaction: false");
        assertThat(fetched.job()).isEqualTo(DONE);
        assertThat(fetched.object()).isSameAs(object);
        assertThat(transactions.keepingRefusals).as("the read of the job keeps an overdue job failed").isEqualTo(1);
        assertThat(AdministrationSurface.class.getMethod("fetch", ExportFetching.class, Caller.class)
            .getAnnotation(Transactional.class).value()).as("the fetch opens no transaction of the request")
            .isEqualTo(Transactional.TxType.NOT_SUPPORTED);
    }

    @Test
    void a_running_job_refuses_the_fetch_before_anything_is_opened() {
        seen();
        when(exports.fetch(SCOPE, SCOPE_ID, JOB, DIRECT)).thenThrow(DocumentsException.running(SCOPE, DONE));

        assertThatThrownBy(() -> administration.fetch(new ExportFetching(SCOPE, JOB, MANIFEST), CALLER))
            .isInstanceOfSatisfying(DocumentsException.class,
                refused -> assertThat(refused.runningJob()).contains(new RunningExport(SCOPE, JOB)));
        verify(exports, never()).open(anyString(), any(), any(), any(), any());
    }

    @Test
    void the_three_steps_of_a_deletion_run_in_a_transaction_outside_any_and_in_a_transaction() throws Exception {
        seen();
        List<String> steps = new ArrayList<>();
        when(exports.delete(SCOPE, SCOPE_ID, JOB, DIRECT)).thenAnswer(call -> {
            steps.add("delete in a transaction: " + transactions.open);
            return DONE;
        });
        when(exports.purge(SCOPE, SCOPE_ID, DONE, DIRECT)).thenAnswer(call -> {
            steps.add("purge in a transaction: " + transactions.open);
            return true;
        });
        when(exports.forget(SCOPE, SCOPE_ID, DONE, DIRECT)).thenAnswer(call -> {
            steps.add("forget in a transaction: " + transactions.open);
            return Optional.of(DONE);
        });

        ExportJobView deleted = administration.delete(new ExportReading(SCOPE, JOB), CALLER);

        assertThat(steps).containsExactly("delete in a transaction: true", "purge in a transaction: false",
            "forget in a transaction: true");
        assertThat(deleted).isEqualTo(DONE);
        assertThat(AdministrationSurface.class.getMethod("delete", ExportReading.class, Caller.class)
            .getAnnotation(Transactional.class).value()).isEqualTo(Transactional.TxType.NOT_SUPPORTED);
    }

    @Test
    void a_failure_of_the_deletion_of_the_objects_leaves_the_row_undone() {
        seen();
        when(exports.delete(SCOPE, SCOPE_ID, JOB, DIRECT)).thenReturn(DONE);
        IllegalStateException down = new IllegalStateException("probe: the store went away");
        doThrow(down).when(exports).purge(SCOPE, SCOPE_ID, DONE, DIRECT);

        assertThatThrownBy(() -> administration.delete(new ExportReading(SCOPE, JOB), CALLER)).isSameAs(down);

        InOrder order = inOrder(exports);
        order.verify(exports).delete(SCOPE, SCOPE_ID, JOB, DIRECT);
        order.verify(exports).purge(SCOPE, SCOPE_ID, DONE, DIRECT);
        verify(exports, never()).forget(anyString(), any(), any(), any());
    }

    @Test
    void a_running_job_refuses_the_deletion_and_nothing_is_deleted_or_logged() {
        seen();
        when(exports.delete(SCOPE, SCOPE_ID, JOB, DIRECT)).thenThrow(DocumentsException.running(SCOPE, DONE));

        List<String> lines = logged(() -> refused(() -> administration.delete(new ExportReading(SCOPE, JOB), CALLER),
            DocumentsException.Reason.EXPORT_RUNNING));

        verify(exports, never()).purge(anyString(), any(), any(), any());
        verify(exports, never()).forget(anyString(), any(), any(), any());
        verify(exports, never()).open(anyString(), any(), any(), any(), eq(DIRECT));
        assertThat(lines).as("no deletion began").isEmpty();
    }

    @Test
    void a_completed_deletion_logs_its_begin_and_its_end_with_the_acting_subject_and_no_value_of_the_caller() {
        seen();
        when(exports.delete(SCOPE, SCOPE_ID, JOB, DIRECT)).thenReturn(DONE);
        when(exports.purge(SCOPE, SCOPE_ID, DONE, DIRECT)).thenReturn(true);
        when(exports.forget(SCOPE, SCOPE_ID, DONE, DIRECT)).thenReturn(Optional.of(DONE));

        List<String> lines = logged(() -> administration.delete(new ExportReading(SCOPE, JOB), CALLER));

        assertThat(lines).containsExactly(
            "INFO deletion begun: export_delete export_job/" + JOB + " by subject/probe-writer scope " + SCOPE_ID,
            "INFO deletion completed: export_delete export_job/" + JOB + " by subject/probe-writer scope "
                + SCOPE_ID);
        assertThat(String.join("\n", lines)).as("the name of the scope is a value a caller chose")
            .doesNotContain(SCOPE + " ", "documents://");
    }

    @Test
    void a_deletion_the_store_breaks_off_logs_it_as_interrupted_by_the_store() {
        seen();
        when(exports.delete(SCOPE, SCOPE_ID, JOB, DIRECT)).thenReturn(DONE);
        doThrow(new IllegalStateException("probe: the store went away, secret text"))
            .when(exports).purge(SCOPE, SCOPE_ID, DONE, DIRECT);

        List<String> lines = logged(() -> assertThatThrownBy(() -> administration.delete(new ExportReading(SCOPE, JOB),
            CALLER)).isInstanceOf(IllegalStateException.class));

        assertThat(lines).containsExactly(
            "INFO deletion begun: export_delete export_job/" + JOB + " by subject/probe-writer scope " + SCOPE_ID,
            "WARN deletion interrupted: export_delete export_job/" + JOB + " by subject/probe-writer scope "
                + SCOPE_ID + ": STORE_FAILED");
        assertThat(String.join("\n", lines)).as("no text of the exception").doesNotContain("secret", "probe:");
    }

    @Test
    void a_deletion_whose_time_runs_out_logs_it_as_interrupted_by_the_deadline_and_fails() {
        seen();
        when(exports.delete(SCOPE, SCOPE_ID, JOB, DIRECT)).thenReturn(DONE);
        when(exports.purge(SCOPE, SCOPE_ID, DONE, DIRECT)).thenReturn(false);

        List<String> lines = logged(() -> assertThatThrownBy(() -> administration.delete(new ExportReading(SCOPE, JOB),
            CALLER)).isInstanceOf(IllegalStateException.class));

        assertThat(lines).last().isEqualTo("WARN deletion interrupted: export_delete export_job/" + JOB
            + " by subject/probe-writer scope " + SCOPE_ID + ": DEADLINE_PASSED");
        verify(exports, never()).forget(anyString(), any(), any(), any());
    }

    @Test
    void a_deletion_whose_row_is_gone_logs_it_as_interrupted_and_is_not_found() {
        seen();
        when(exports.delete(SCOPE, SCOPE_ID, JOB, DIRECT)).thenReturn(DONE);
        when(exports.purge(SCOPE, SCOPE_ID, DONE, DIRECT)).thenReturn(true);
        when(exports.forget(SCOPE, SCOPE_ID, DONE, DIRECT)).thenReturn(Optional.empty());

        List<String> lines = logged(() -> refused(() -> administration.delete(new ExportReading(SCOPE, JOB), CALLER),
            DocumentsException.Reason.NOT_FOUND));

        assertThat(lines).last().isEqualTo("WARN deletion interrupted: export_delete export_job/" + JOB
            + " by subject/probe-writer scope " + SCOPE_ID + ": ROW_NOT_FOUND");
    }

    @Test
    void a_fetch_logs_the_object_it_opened_with_the_acting_subject() {
        seen();
        when(exports.fetch(SCOPE, SCOPE_ID, JOB, DIRECT)).thenReturn(DONE);
        ExportObject object = new ExportObject(MANIFEST, new ByteArrayInputStream(new byte[0]), 0, () -> { });
        when(exports.open(SCOPE, SCOPE_ID, DONE, MANIFEST, DIRECT)).thenReturn(object);

        List<String> lines = logged(() -> administration.fetch(new ExportFetching(SCOPE, JOB, MANIFEST), CALLER));

        assertThat(lines).containsExactly("INFO delivered: export_fetch export_job/" + JOB
            + " manifest.json by subject/probe-writer scope " + SCOPE_ID);
    }

    /** The lines the surface logs while {@code work} runs, each its level and its formatted message. */
    private static List<String> logged(Runnable work) {
        java.util.logging.Logger logger = java.util.logging.Logger.getLogger(PlatformLog.class.getName());
        List<String> lines = new java.util.concurrent.CopyOnWriteArrayList<>();
        java.util.logging.Handler handler = new java.util.logging.Handler() {
            @Override
            public void publish(java.util.logging.LogRecord entry) {
                Object[] parameters = entry.getParameters();
                String message = parameters == null || parameters.length == 0 ? entry.getMessage()
                    : String.format(entry.getMessage(), parameters);
                lines.add((entry.getLevel().intValue() >= java.util.logging.Level.WARNING.intValue() ? "WARN "
                    : "INFO ") + message);
            }

            @Override
            public void flush() {
                // Every line is taken as it is published; nothing is held back to flush.
            }

            @Override
            public void close() {
                // The handler holds nothing to release; it is removed from the logger after the work.
            }
        };
        logger.addHandler(handler);
        try {
            work.run();
        } finally {
            logger.removeHandler(handler);
        }
        return lines;
    }

    private void seen() {
        when(directory.visible(anyString(), any(), anyString()))
            .thenReturn(Optional.of(new ScopeDirectory.VisibleScope(SCOPE_ID, SCOPE, false)));
    }

    private static void refused(ThrowingCallable call, DocumentsException.Reason reason) {
        assertThatThrownBy(call).isInstanceOfSatisfying(DocumentsException.class,
            refused -> assertThat(refused.reason()).isEqualTo(reason));
    }

    /** Transactions the test watches: whether one is open, and how often a refusal-keeping one was asked. */
    private static final class Watched extends Transactions {

        private boolean open;
        private int keepingRefusals;

        @Override
        <T> T inOne(Supplier<T> work) {
            open = true;
            try {
                return work.get();
            } finally {
                open = false;
            }
        }

        @Override
        <T> T inOneKeepingRefusals(Supplier<T> work) {
            keepingRefusals++;
            return inOne(work);
        }
    }
}
