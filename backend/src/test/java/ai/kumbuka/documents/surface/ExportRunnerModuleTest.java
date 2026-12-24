/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.surface;

import ai.kumbuka.documents.domain.ExportFailure;
import ai.kumbuka.documents.domain.ExportHead;
import ai.kumbuka.documents.domain.ExportJobView;
import ai.kumbuka.documents.domain.ExportRun;
import ai.kumbuka.documents.domain.ExportUnit;
import ai.kumbuka.documents.tenancy.TenantContext;
import ai.kumbuka.documents.tenancy.TenantResolver;
import ai.kumbuka.documents.tenancy.ThreadLocalTenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The run of an export job in the background (REA-0001 S13) against mocked
 * steps, each step run directly instead of in a transaction of its own, and a
 * clock the test sets: the deadline of a waiting and of a running job, 60
 * minutes, written here from the order; every conditional change of the job
 * that finds no row; a run that fails or runs out of time deleting what it
 * laid down; a job the executor does not take failed and never left waiting;
 * and the tenant of the job bound during the run and released on the thread
 * after it, also after a failure, observed through the real thread-local
 * tenant context of the service. The paths through a real store and a real
 * database are the integration tests'.
 */
class ExportRunnerModuleTest {

    private static final UUID TENANT = UUID.fromString("00000000-0000-4000-8000-000000000002");
    private static final UUID CONFIGURED = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final UUID JOB = UUID.fromString("0b1c2d3e-4f50-4617-8899-aabbccddeeff");
    private static final UUID SCOPE_ID = UUID.fromString("00000000-0000-4000-8000-000000000010");
    private static final Instant CREATED = Instant.parse("2026-12-24T10:00:00Z");
    private static final ExportTicket TICKET = new ExportTicket(TENANT, JOB, "probe");
    private static final ExportHead FIRST = new ExportHead(UUID.fromString("00000000-0000-4000-8000-0000000000d1"),
        "default", "a", CREATED);
    private static final ExportHead SECOND = new ExportHead(UUID.fromString("00000000-0000-4000-8000-0000000000d2"),
        "default", "b", CREATED);

    private final ExportRun steps = mock(ExportRun.class);
    private final TenantContext tenants = mock(TenantContext.class);
    private final SetClock clock = new SetClock(CREATED.plusSeconds(1));
    private final List<ExecutorService> executors = new ArrayList<>();

    @AfterEach
    void shutDown() {
        executors.forEach(ExecutorService::shutdownNow);
    }

    @Test
    void a_job_still_waiting_sixty_minutes_after_its_creation_fails_with_its_deadline_and_never_begins() {
        ExportJobView job = queued();
        found(job);
        clock.at(CREATED.plus(Duration.ofMinutes(60)));

        runner(1_000).run(TICKET);

        verify(steps).fail(TENANT, job, "queued", ExportFailure.DEADLINE_EXCEEDED, CREATED.plus(Duration.ofMinutes(60)));
        verify(steps, never()).begin(any(), any(), any());
    }

    @Test
    void a_job_waiting_a_microsecond_less_begins() {
        ExportJobView job = queued();
        found(job);
        clock.at(CREATED.plus(Duration.ofMinutes(60)).minusNanos(1_000));

        runner(1_000).run(TICKET);

        verify(steps).begin(TENANT, job, CREATED.plus(Duration.ofMinutes(60)).minusNanos(1_000));
        verify(steps, never()).fail(any(), any(), anyString(), any(), any());
    }

    @Test
    void a_begin_that_finds_the_job_no_longer_waiting_stops_the_run_before_it_writes_anything() {
        found(queued());
        when(steps.begin(any(), any(), any())).thenReturn(false);

        runner(1_000).run(TICKET);

        verify(steps, never()).bucket(any());
        verify(steps, never()).page(any(), any(), any());
        verify(steps, never()).put(any(), anyString(), any(), anyString(), anyString());
        verify(steps, never()).fail(any(), any(), anyString(), any(), any());
    }

    @Test
    void a_job_no_longer_waiting_when_the_run_reads_it_is_left_as_it_is() {
        ExportJobView running = new ExportJobView(JOB, SCOPE_ID, "running", Optional.empty(), "probe-writer",
            CREATED, Optional.of(CREATED), Optional.empty(), Optional.empty(), Optional.empty());
        found(running);

        runner(1_000).run(TICKET);

        verify(steps, never()).begin(any(), any(), any());
        verify(steps, never()).fail(any(), any(), anyString(), any(), any());
    }

    @Test
    void a_run_stores_its_parts_and_its_manifest_last_and_ends_done_with_the_digest_of_the_manifest() {
        ExportJobView job = begun();
        List<String> stored = new ArrayList<>();
        List<byte[]> manifests = new ArrayList<>();
        when(steps.put(eq(job), anyString(), any(), anyString(), anyString())).thenAnswer(call -> {
            stored.add(call.getArgument(1));
            if (ExportArchive.MANIFEST_NAME.equals(call.getArgument(1))) {
                manifests.add(Files.readAllBytes(call.<Path>getArgument(2)));
            }
            return true;
        });
        when(steps.finish(eq(TENANT), eq(job), anyString(), any())).thenReturn(true);

        runner(1).run(TICKET);

        assertThat(stored).as("one part per unit at a threshold of one byte, the manifest last")
            .containsExactly("part-1.zip", "part-2.zip", "manifest.json");
        verify(steps).bucket(job);
        verify(steps).finish(eq(TENANT), eq(job), eq(sha256(manifests.get(0))), any());
        verify(steps, never()).delete(any(), anyString());
        verify(steps, never()).fail(any(), any(), anyString(), any(), any());
    }

    @Test
    void a_finish_that_finds_the_job_no_longer_running_deletes_everything_the_run_laid_down() {
        ExportJobView job = begun();
        when(steps.put(eq(job), anyString(), any(), anyString(), anyString())).thenReturn(true);
        when(steps.finish(eq(TENANT), eq(job), anyString(), any())).thenReturn(false);

        runner(1).run(TICKET);

        verify(steps).delete(job, "part-1.zip");
        verify(steps).delete(job, "part-2.zip");
        verify(steps).delete(job, "manifest.json");
        verify(steps, never()).fail(any(), any(), anyString(), any(), any());
    }

    @Test
    void a_failure_of_the_run_deletes_what_it_laid_down_and_fails_the_job_with_the_fixed_error() {
        ExportJobView job = begun();
        when(steps.put(eq(job), anyString(), any(), anyString(), anyString())).thenReturn(true);
        when(steps.unit(TENANT, job, SECOND, "documents://probe/")).thenThrow(new IllegalStateException("probe"));

        runner(1).run(TICKET);

        verify(steps).delete(job, "part-1.zip");
        verify(steps).fail(eq(TENANT), eq(job), eq("running"), eq(ExportFailure.UNEXPECTED_FAILURE), any());
        verify(steps, never()).finish(any(), any(), anyString(), any());
    }

    @Test
    void a_failed_deletion_leaves_the_job_failed() {
        ExportJobView job = begun();
        when(steps.put(eq(job), anyString(), any(), anyString(), anyString())).thenReturn(true);
        when(steps.unit(TENANT, job, SECOND, "documents://probe/")).thenThrow(new IllegalStateException("probe"));
        org.mockito.Mockito.doThrow(new IllegalStateException("store down")).when(steps).delete(job, "part-1.zip");

        runner(1).run(TICKET);

        verify(steps).fail(eq(TENANT), eq(job), eq("running"), eq(ExportFailure.UNEXPECTED_FAILURE), any());
    }

    @Test
    void a_run_whose_sixty_minutes_pass_before_a_page_fails_with_its_deadline_and_reads_no_page() {
        ExportJobView job = queued();
        found(job);
        Instant begun = CREATED.plusSeconds(1);
        when(steps.begin(TENANT, job, begun)).thenAnswer(call -> {
            clock.at(begun.plus(Duration.ofMinutes(60)));
            return true;
        });

        runner(1).run(TICKET);

        verify(steps, never()).page(any(), any(), any());
        verify(steps).fail(eq(TENANT), eq(job), eq("running"), eq(ExportFailure.DEADLINE_EXCEEDED), any());
    }

    @Test
    void a_run_whose_sixty_minutes_pass_before_a_request_to_the_store_stores_nothing_and_fails_with_its_deadline() {
        ExportJobView job = begun();
        Instant begun = CREATED.plusSeconds(1);
        when(steps.unit(TENANT, job, FIRST, "documents://probe/")).thenAnswer(call -> {
            clock.at(begun.plus(Duration.ofMinutes(60)));
            return Optional.of(unit("a"));
        });

        runner(1).run(TICKET);

        verify(steps, never()).put(any(), anyString(), any(), anyString(), anyString());
        verify(steps).fail(eq(TENANT), eq(job), eq("running"), eq(ExportFailure.DEADLINE_EXCEEDED), any());
    }

    @Test
    void a_failure_that_finds_the_job_no_longer_running_ends_the_run_quietly() {
        ExportJobView job = begun();
        when(steps.page(TENANT, job, Optional.empty())).thenThrow(new IllegalStateException("probe"));
        when(steps.fail(any(), any(), anyString(), any(), any())).thenReturn(false);

        runner(1).run(TICKET);

        verify(steps).fail(eq(TENANT), eq(job), eq("running"), eq(ExportFailure.UNEXPECTED_FAILURE), any());
    }

    @Test
    void the_tenant_of_the_job_is_bound_during_the_run_and_released_on_the_thread_after_it_also_after_a_failure()
            throws Exception {
        ThreadLocalTenantContext context = new ThreadLocalTenantContext();
        Field resolver = ThreadLocalTenantContext.class.getDeclaredField("resolver");
        resolver.setAccessible(true);
        resolver.set(context, (TenantResolver) () -> CONFIGURED);
        ExecutorService worker = executor();
        List<UUID> during = new ArrayList<>();
        when(steps.job(TENANT, JOB)).thenAnswer(call -> {
            during.add(context.current());
            return Optional.empty();
        }).thenAnswer(call -> {
            during.add(context.current());
            throw new IllegalStateException("probe");
        });
        ExportRunner runner = new ExportRunner(steps, context, clock, worker, direct(), 1);

        runner.handOver(TICKET, queued());
        assertThat(worker.submit(context::current).get(10, TimeUnit.SECONDS))
            .as("after a run the thread answers the configured tenant again").isEqualTo(CONFIGURED);
        runner.handOver(TICKET, queued());
        assertThat(worker.submit(context::current).get(10, TimeUnit.SECONDS))
            .as("after a failed run too").isEqualTo(CONFIGURED);

        assertThat(during).as("each run read under the tenant of its job").containsExactly(TENANT, TENANT);
    }

    @Test
    void a_job_the_executor_does_not_take_is_failed_and_never_left_waiting() {
        ExecutorService closed = executor();
        closed.shutdownNow();
        ExportJobView job = queued();
        ExportJobView failed = new ExportJobView(JOB, SCOPE_ID, "failed", Optional.empty(), "probe-writer", CREATED,
            Optional.of(CREATED), Optional.of(CREATED), Optional.of("UNEXPECTED_FAILURE"), Optional.empty());
        when(steps.job(TENANT, JOB)).thenReturn(Optional.of(failed));

        ExportJobView answered = new ExportRunner(steps, tenants, clock, closed, direct(), 1).handOver(TICKET, job);

        verify(steps).fail(eq(TENANT), eq(job), eq("queued"), eq(ExportFailure.UNEXPECTED_FAILURE), any());
        assertThat(answered.state()).isEqualTo("failed");
    }

    /** A runner on the test's thread, each step run directly, whose parts close at {@code threshold} bytes. */
    private ExportRunner runner(long threshold) {
        when(tenants.bind(any())).thenReturn(() -> { });
        return new ExportRunner(steps, tenants, clock, executor(), direct(), threshold);
    }

    /** A waiting job found by the run, which begins, reads one page of two documents, each a unit. */
    private ExportJobView begun() {
        ExportJobView job = queued();
        found(job);
        when(steps.begin(any(), eq(job), any())).thenReturn(true);
        when(steps.page(TENANT, job, Optional.empty())).thenReturn(List.of(FIRST, SECOND));
        when(steps.unit(TENANT, job, FIRST, "documents://probe/")).thenReturn(Optional.of(unit("a")));
        when(steps.unit(TENANT, job, SECOND, "documents://probe/")).thenReturn(Optional.of(unit("b")));
        return job;
    }

    private void found(ExportJobView job) {
        when(steps.job(TENANT, JOB)).thenReturn(Optional.of(job));
    }

    private static ExportJobView queued() {
        return new ExportJobView(JOB, SCOPE_ID, "queued", Optional.empty(), "probe-writer", CREATED, Optional.empty(),
            Optional.empty(), Optional.empty(), Optional.empty());
    }

    private static ExportUnit unit(String slug) {
        return new ExportUnit("documents://probe/default/" + slug, "default/" + slug + ".json", Map.of("n", slug));
    }

    private ExecutorService executor() {
        ExecutorService executor = Executors.newSingleThreadExecutor();
        executors.add(executor);
        return executor;
    }

    private static Transactions direct() {
        return new Transactions() {
            @Override
            <T> T inOne(Supplier<T> work) {
                return work.get();
            }
        };
    }

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException absent) {
            throw new IllegalStateException("no SHA-256 in this runtime", absent);
        }
    }

    /** A clock the test sets. */
    private static final class SetClock extends Clock {

        private Instant now;

        SetClock(Instant now) {
            this.now = now;
        }

        void at(Instant instant) {
            this.now = instant;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
