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
import ai.kumbuka.documents.domain.ExportUnitWriter;
import ai.kumbuka.documents.tenancy.TenantContext;
import ai.kumbuka.documents.tenancy.TenantResolver;
import ai.kumbuka.documents.tenancy.ThreadLocalTenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.mockito.stubbing.Answer;

import java.io.IOException;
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
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The run of an export job in the background (REA-0001 S13) against mocked
 * steps, each step run directly instead of in a transaction of its own, a
 * clock the test sets and bounds the test sets small: the deadline of a
 * waiting and of a running job, 60 minutes, written here from the order, read
 * before a page, before a document, between two pages of sections, before a
 * request to the store and after the manifest is stored; every conditional
 * change of the job that finds no row; a failure before the archive is begun
 * failing the job on the state it is found in; a failed run setting the state
 * first and deleting what it laid down after, the key of an object named
 * before the request that writes it, and starting no new deletion once five
 * minutes have passed; a unit past its bound ending as {@code UNIT_OVERSIZE},
 * and so a unit of too many tags; a part whose line passes the bound of the
 * directory ending as {@code ARCHIVE_OVERSIZE}, the part just stored deleted
 * and no temporary file left; a deadline passed before the manifest is
 * written storing no manifest; a request cut off at the deadline ending with
 * it, its key deleted, the bound of a request the time left until the
 * deadline and that of a deletion the time left of its five minutes;
 * a job the executor does not take failed rather than left waiting, unless
 * failing it fails itself, when it stays queued until overdue, the real
 * executor refusing beyond its queue; and the tenant of the job bound during
 * the run and released on the thread after it, also after a failure, observed
 * through the real thread-local tenant context of the service. The paths
 * through a real store and a real database are the integration tests'.
 */
class ExportRunnerModuleTest {

    private static final UUID TENANT = UUID.fromString("00000000-0000-4000-8000-000000000002");
    private static final UUID CONFIGURED = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final UUID JOB = UUID.fromString("0b1c2d3e-4f50-4617-8899-aabbccddeeff");
    private static final UUID SCOPE_ID = UUID.fromString("00000000-0000-4000-8000-000000000010");
    private static final Instant CREATED = Instant.parse("2026-12-24T10:00:00Z");
    private static final Instant BEGUN = CREATED.plusSeconds(1);
    private static final Instant DEADLINE = BEGUN.plus(Duration.ofMinutes(60));
    private static final String PREFIX = "documents://probe/";
    private static final ExportTicket TICKET = new ExportTicket(TENANT, JOB, "probe");
    private static final ExportHead FIRST = new ExportHead(UUID.fromString("00000000-0000-4000-8000-0000000000d1"),
        "default", "a", CREATED);
    private static final ExportHead SECOND = new ExportHead(UUID.fromString("00000000-0000-4000-8000-0000000000d2"),
        "default", "b", CREATED);

    private final ExportRun steps = mock(ExportRun.class);
    private final TenantContext tenants = mock(TenantContext.class);
    private final SetClock clock = new SetClock(BEGUN);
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

        verify(steps, never()).bucket(any(), any());
        verify(steps, never()).page(any(), any(), any());
        verify(steps, never()).put(any(), anyString(), any(), anyString(), anyString(), any());
        verify(steps, never()).fail(any(), any(), anyString(), any(), any());
    }

    @Test
    void a_job_no_longer_waiting_when_the_run_reads_it_is_left_as_it_is() {
        found(job("running"));

        runner(1_000).run(TICKET);

        verify(steps, never()).begin(any(), any(), any());
        verify(steps, never()).fail(any(), any(), anyString(), any(), any());
    }

    @Test
    void a_failure_of_the_first_read_fails_the_job_on_the_state_it_is_read_in_then() {
        ExportJobView job = queued();
        when(steps.job(TENANT, JOB)).thenThrow(new IllegalStateException("probe")).thenReturn(Optional.of(job));

        runner(1_000).run(TICKET);

        verify(steps).fail(eq(TENANT), eq(job), eq("queued"), eq(ExportFailure.UNEXPECTED_FAILURE), any());
        verify(steps, never()).begin(any(), any(), any());
    }

    @Test
    void a_failure_of_the_move_to_running_fails_the_job_on_the_state_it_is_read_in_then() {
        ExportJobView job = queued();
        ExportJobView running = job("running");
        when(steps.job(TENANT, JOB)).thenReturn(Optional.of(job), Optional.of(running));
        when(steps.begin(TENANT, job, BEGUN)).thenThrow(new IllegalStateException("probe"));

        runner(1_000).run(TICKET);

        verify(steps).fail(eq(TENANT), eq(running), eq("running"), eq(ExportFailure.UNEXPECTED_FAILURE), any());
        verify(steps, never()).bucket(any(), any());
    }

    @Test
    void a_run_stores_its_parts_and_its_manifest_last_and_ends_done_with_the_digest_of_the_manifest() {
        ExportJobView job = begun();
        List<String> stored = new ArrayList<>();
        List<byte[]> manifests = new ArrayList<>();
        when(steps.put(eq(job), anyString(), any(), anyString(), anyString(), any())).thenAnswer(call -> {
            stored.add(call.getArgument(1));
            if (ExportArchive.MANIFEST_NAME.equals(call.getArgument(1))) {
                manifests.add(Files.readAllBytes(call.<Path>getArgument(2)));
            }
            return ExportRun.Stored.WRITTEN;
        });
        when(steps.finish(eq(TENANT), eq(job), anyString(), any())).thenReturn(true);

        runner(1).run(TICKET);

        assertThat(stored).as("one part per unit at a bound of one byte, the manifest last")
            .containsExactly("part-1.zip", "part-2.zip", "manifest.json");
        verify(steps).bucket(eq(job), any());
        verify(steps).finish(eq(TENANT), eq(job), eq(sha256(manifests.get(0))), any());
        verify(steps, never()).delete(any(), anyString(), any());
        verify(steps, never()).fail(any(), any(), anyString(), any(), any());
    }

    @Test
    void a_finish_that_finds_the_job_no_longer_running_deletes_everything_the_run_laid_down() {
        ExportJobView job = begun();
        stores(job);
        when(steps.finish(eq(TENANT), eq(job), anyString(), any())).thenReturn(false);

        runner(1).run(TICKET);

        verify(steps).delete(eq(job), eq("part-1.zip"), any());
        verify(steps).delete(eq(job), eq("part-2.zip"), any());
        verify(steps).delete(eq(job), eq("manifest.json"), any());
        verify(steps, never()).fail(any(), any(), anyString(), any(), any());
    }

    @Test
    void a_failed_run_sets_its_state_first_and_deletes_what_it_laid_down_after() throws IOException {
        ExportJobView job = begun();
        stores(job);
        when(steps.unit(eq(TENANT), eq(job), eq(SECOND), eq(PREFIX), any())).thenThrow(new IllegalStateException("probe"));
        when(steps.fail(any(), any(), anyString(), any(), any())).thenReturn(true);

        runner(1).run(TICKET);

        InOrder order = inOrder(steps);
        order.verify(steps).fail(eq(TENANT), eq(job), eq("running"), eq(ExportFailure.UNEXPECTED_FAILURE), any());
        order.verify(steps).delete(eq(job), eq("part-1.zip"), any());
        verify(steps, never()).finish(any(), any(), anyString(), any());
    }

    @Test
    void a_failed_run_deletes_what_it_laid_down_also_where_setting_its_state_throws_or_finds_no_row()
            throws IOException {
        ExportJobView job = begun();
        stores(job);
        when(steps.unit(eq(TENANT), eq(job), eq(SECOND), eq(PREFIX), any())).thenThrow(new IllegalStateException("probe"));
        when(steps.fail(any(), any(), anyString(), any(), any())).thenThrow(new IllegalStateException("database"));

        runner(1).run(TICKET);

        verify(steps).delete(eq(job), eq("part-1.zip"), any());

        ExportRun other = mock(ExportRun.class);
        ExportJobView second = queued();
        when(other.job(TENANT, JOB)).thenReturn(Optional.of(second));
        when(other.begin(any(), any(), any())).thenReturn(true);
        when(other.bucket(any(), any())).thenReturn(true);
        when(other.page(TENANT, second, Optional.empty())).thenReturn(List.of(FIRST, SECOND));
        when(other.unit(eq(TENANT), eq(second), eq(FIRST), eq(PREFIX), any())).thenAnswer(writes("a"));
        when(other.unit(eq(TENANT), eq(second), eq(SECOND), eq(PREFIX), any()))
            .thenThrow(new IllegalStateException("probe"));
        when(other.put(eq(second), anyString(), any(), anyString(), anyString(), any()))
            .thenReturn(ExportRun.Stored.WRITTEN);
        when(other.fail(any(), any(), anyString(), any(), any())).thenReturn(false);
        when(tenants.bind(any())).thenReturn(() -> { });
        new ExportRunner(other, tenants, clock, executor(), direct(), limits(1)).run(TICKET);

        verify(other).delete(eq(second), eq("part-1.zip"), any());
    }

    @Test
    void a_failed_deletion_leaves_the_job_failed() throws IOException {
        ExportJobView job = begun();
        stores(job);
        when(steps.unit(eq(TENANT), eq(job), eq(SECOND), eq(PREFIX), any())).thenThrow(new IllegalStateException("probe"));
        doThrow(new IllegalStateException("store down")).when(steps).delete(eq(job), eq("part-1.zip"), any());

        runner(1).run(TICKET);

        verify(steps).fail(eq(TENANT), eq(job), eq("running"), eq(ExportFailure.UNEXPECTED_FAILURE), any());
    }

    @Test
    void the_deletion_starts_no_new_request_once_five_minutes_have_passed() throws IOException {
        ExportJobView job = begun();
        stores(job);
        when(steps.finish(eq(TENANT), eq(job), anyString(), any())).thenReturn(false);
        advanceOnDelete(job, "part-1.zip", Duration.ofMinutes(5));

        runner(1).run(TICKET);

        verify(steps).delete(eq(job), eq("part-1.zip"), any());
        verify(steps, never()).delete(eq(job), eq("part-2.zip"), any());
        verify(steps, never()).delete(eq(job), eq("manifest.json"), any());
        assertThat(ExportRunner.CLEANUP).as("five minutes, from the change list of the review").isEqualTo(Duration.ofMinutes(5));
    }

    @Test
    void the_key_of_a_part_whose_request_fails_is_deleted_all_the_same() {
        ExportJobView job = begun();
        when(steps.put(eq(job), eq("part-1.zip"), any(), anyString(), anyString(), any()))
            .thenThrow(new IllegalStateException("accepted, then the answer was lost"));

        runner(1).run(TICKET);

        verify(steps).delete(eq(job), eq("part-1.zip"), any());
        verify(steps).fail(eq(TENANT), eq(job), eq("running"), eq(ExportFailure.UNEXPECTED_FAILURE), any());
    }

    @Test
    void the_key_of_the_manifest_whose_request_fails_is_deleted_all_the_same() {
        ExportJobView job = begun();
        when(steps.put(eq(job), anyString(), any(), anyString(), anyString(), any())).thenAnswer(call -> {
            if (ExportArchive.MANIFEST_NAME.equals(call.getArgument(1))) {
                throw new IllegalStateException("accepted, then the answer was lost");
            }
            return ExportRun.Stored.WRITTEN;
        });

        runner(1).run(TICKET);

        verify(steps).delete(eq(job), eq("manifest.json"), any());
        verify(steps).delete(eq(job), eq("part-1.zip"), any());
        verify(steps).delete(eq(job), eq("part-2.zip"), any());
    }

    @Test
    void a_run_whose_sixty_minutes_pass_before_a_page_fails_with_its_deadline_and_reads_no_page() {
        ExportJobView job = queued();
        found(job);
        when(steps.begin(TENANT, job, BEGUN)).thenAnswer(call -> {
            clock.at(DEADLINE);
            return true;
        });

        runner(1).run(TICKET);

        verify(steps, never()).page(any(), any(), any());
        verify(steps).fail(eq(TENANT), eq(job), eq("running"), eq(ExportFailure.DEADLINE_EXCEEDED), any());
    }

    @Test
    void a_run_whose_sixty_minutes_pass_between_two_documents_reads_no_further_document() throws IOException {
        ExportJobView job = begun();
        when(steps.unit(eq(TENANT), eq(job), eq(FIRST), eq(PREFIX), any())).thenAnswer(call -> {
            ExportRun.UnitOutcome outcome = writes("a").answer(call);
            clock.at(DEADLINE);
            return outcome;
        });

        runner(1_000).run(TICKET);

        verify(steps, never()).unit(eq(TENANT), eq(job), eq(SECOND), eq(PREFIX), any());
        verify(steps).fail(eq(TENANT), eq(job), eq("running"), eq(ExportFailure.DEADLINE_EXCEEDED), any());
        verify(steps, never()).put(any(), anyString(), any(), anyString(), anyString(), any());
    }

    @Test
    void a_run_whose_sixty_minutes_pass_between_two_pages_of_sections_stops_the_unit() throws IOException {
        ExportJobView job = begun();
        List<Boolean> proceeded = new ArrayList<>();
        when(steps.unit(eq(TENANT), eq(job), eq(FIRST), eq(PREFIX), any())).thenAnswer(call -> {
            ExportUnitWriter writer = call.getArgument(4);
            writer.begin("documents://probe/default/a", "default/a.json", Map.of("n", "a"));
            proceeded.add(writer.proceed());
            writer.section(Map.of("slug", "one"));
            clock.at(DEADLINE);
            proceeded.add(writer.proceed());
            return ExportRun.UnitOutcome.STOPPED;
        });

        runner(1_000).run(TICKET);

        assertThat(proceeded).as("the first page goes on, the second does not").containsExactly(true, false);
        verify(steps).fail(eq(TENANT), eq(job), eq("running"), eq(ExportFailure.DEADLINE_EXCEEDED), any());
    }

    @Test
    void a_run_whose_sixty_minutes_pass_while_its_manifest_is_stored_ends_with_its_deadline_and_not_done() {
        ExportJobView job = begun();
        when(steps.put(eq(job), anyString(), any(), anyString(), anyString(), any())).thenAnswer(call -> {
            if (ExportArchive.MANIFEST_NAME.equals(call.getArgument(1))) {
                clock.at(DEADLINE);
            }
            return ExportRun.Stored.WRITTEN;
        });

        runner(1).run(TICKET);

        verify(steps, never()).finish(any(), any(), anyString(), any());
        InOrder order = inOrder(steps);
        order.verify(steps).fail(eq(TENANT), eq(job), eq("running"), eq(ExportFailure.DEADLINE_EXCEEDED), any());
        order.verify(steps).delete(eq(job), eq("manifest.json"), any());
    }

    @Test
    void a_run_whose_sixty_minutes_pass_before_a_request_to_the_store_stores_nothing_and_fails_with_its_deadline()
            throws IOException {
        ExportJobView job = begun();
        when(steps.unit(eq(TENANT), eq(job), eq(FIRST), eq(PREFIX), any())).thenAnswer(call -> {
            ExportRun.UnitOutcome outcome = writes("a").answer(call);
            clock.at(DEADLINE);
            return outcome;
        });

        runner(1).run(TICKET);

        verify(steps, never()).put(any(), anyString(), any(), anyString(), anyString(), any());
        verify(steps).fail(eq(TENANT), eq(job), eq("running"), eq(ExportFailure.DEADLINE_EXCEEDED), any());
    }

    @Test
    void a_unit_past_its_bound_ends_the_run_as_unit_oversize_and_deletes_what_was_laid_down() throws IOException {
        ExportJobView job = begun();
        stores(job);
        when(steps.unit(eq(TENANT), eq(job), eq(SECOND), eq(PREFIX), any())).thenAnswer(call -> {
            ExportUnitWriter writer = call.getArgument(4);
            writer.begin("documents://probe/default/b", "default/b.json", Map.of("n", "b"));
            writer.proceed();
            return writer.section(Map.of("body", "x".repeat(200))) ? ExportRun.UnitOutcome.WRITTEN
                : ExportRun.UnitOutcome.STOPPED;
        });
        when(tenants.bind(any())).thenReturn(() -> { });

        new ExportRunner(steps, tenants, clock, executor(), direct(),
            new ExportRunner.Limits(1, 10, 100, ExportArchive.DIRECTORY_MAXIMUM, ExportRunner.CLEANUP)).run(TICKET);

        verify(steps).fail(eq(TENANT), eq(job), eq("running"), eq(ExportFailure.UNIT_OVERSIZE), any());
        verify(steps).delete(eq(job), eq("part-1.zip"), any());
    }

    @Test
    void a_unit_whose_closing_bytes_pass_its_bound_ends_the_run_as_unit_oversize_and_is_not_done()
            throws IOException {
        ExportJobView job = begun();
        stores(job);
        when(steps.unit(eq(TENANT), eq(job), eq(SECOND), eq(PREFIX), any())).thenAnswer(call -> {
            ExportUnitWriter writer = call.getArgument(4);
            writer.begin("documents://probe/default/b", "default/b.json", Map.of("n", "b"));
            writer.proceed();
            if (!writer.section(Map.of("a", "1"))) {
                return ExportRun.UnitOutcome.STOPPED;
            }
            return writer.end() ? ExportRun.UnitOutcome.WRITTEN : ExportRun.UnitOutcome.STOPPED;
        });
        when(tenants.bind(any())).thenReturn(() -> { });

        new ExportRunner(steps, tenants, clock, executor(), direct(),
            new ExportRunner.Limits(1, 10, 31, ExportArchive.DIRECTORY_MAXIMUM, ExportRunner.CLEANUP)).run(TICKET);

        verify(steps).fail(eq(TENANT), eq(job), eq("running"), eq(ExportFailure.UNIT_OVERSIZE), any());
        verify(steps, never()).finish(any(), any(), anyString(), any());
        verify(steps).delete(eq(job), eq("part-1.zip"), any());
        verify(steps, never()).put(eq(job), eq("part-2.zip"), any(), anyString(), anyString(), any());
        verify(steps, never()).put(eq(job), eq("manifest.json"), any(), anyString(), anyString(), any());
    }

    @Test
    void a_unit_whose_document_or_section_carries_too_many_tags_ends_the_run_as_unit_oversize() throws IOException {
        ExportJobView job = begun();
        stores(job);
        when(steps.unit(eq(TENANT), eq(job), eq(SECOND), eq(PREFIX), any()))
            .thenReturn(ExportRun.UnitOutcome.OVERSIZE);

        runner(1).run(TICKET);

        verify(steps).fail(eq(TENANT), eq(job), eq("running"), eq(ExportFailure.UNIT_OVERSIZE), any());
        verify(steps, never()).finish(any(), any(), anyString(), any());
        verify(steps).delete(eq(job), eq("part-1.zip"), any());
        verify(steps, never()).put(eq(job), eq("manifest.json"), any(), anyString(), anyString(), any());
    }

    @Test
    void a_part_whose_line_would_pass_the_bound_of_the_directory_ends_the_run_as_archive_oversize()
            throws IOException {
        ExportJobView job = begun();
        stores(job);
        when(tenants.bind(any())).thenReturn(() -> { });
        List<Path> before = temporaryFiles();

        new ExportRunner(steps, tenants, clock, executor(), direct(),
            new ExportRunner.Limits(1, 10, ExportRunner.UNIT_MAXIMUM, 1, ExportRunner.CLEANUP)).run(TICKET);

        verify(steps).put(eq(job), eq("part-1.zip"), any(), anyString(), anyString(), any());
        verify(steps).fail(eq(TENANT), eq(job), eq("running"), eq(ExportFailure.ARCHIVE_OVERSIZE), any());
        verify(steps).delete(eq(job), eq("part-1.zip"), any());
        verify(steps, never()).put(eq(job), eq("part-2.zip"), any(), anyString(), anyString(), any());
        verify(steps, never()).put(eq(job), eq("manifest.json"), any(), anyString(), anyString(), any());
        verify(steps, never()).finish(any(), any(), anyString(), any());
        assertThat(temporaryFiles()).as("no temporary file of the run is left").isEqualTo(before);
    }

    @Test
    void a_run_whose_sixty_minutes_pass_before_its_manifest_is_written_stores_no_manifest_and_leaves_no_file() {
        ExportJobView job = begun();
        stores(job);
        when(steps.trashIncluded(job)).thenAnswer(call -> {
            clock.at(DEADLINE);
            return false;
        });
        List<Path> before = temporaryFiles();

        runner(1).run(TICKET);

        verify(steps, never()).put(eq(job), eq("manifest.json"), any(), anyString(), anyString(), any());
        verify(steps).fail(eq(TENANT), eq(job), eq("running"), eq(ExportFailure.DEADLINE_EXCEEDED), any());
        verify(steps, never()).delete(eq(job), eq("manifest.json"), any());
        verify(steps).delete(eq(job), eq("part-2.zip"), any());
        assertThat(temporaryFiles()).isEqualTo(before);
    }

    @Test
    void a_request_cut_off_at_the_deadline_ends_the_run_with_its_deadline_and_its_key_is_deleted() {
        ExportJobView job = begun();
        when(steps.put(eq(job), eq("part-1.zip"), any(), anyString(), anyString(), any()))
            .thenReturn(ExportRun.Stored.OVERDUE);
        org.mockito.ArgumentCaptor<Duration> within = org.mockito.ArgumentCaptor.forClass(Duration.class);
        org.mockito.ArgumentCaptor<Duration> deletion = org.mockito.ArgumentCaptor.forClass(Duration.class);

        runner(1).run(TICKET);

        verify(steps).put(eq(job), eq("part-1.zip"), any(), anyString(), anyString(), within.capture());
        assertThat(within.getValue()).as("the time left until the deadline, sixty minutes after the begin")
            .isEqualTo(Duration.ofMinutes(60));
        verify(steps).fail(eq(TENANT), eq(job), eq("running"), eq(ExportFailure.DEADLINE_EXCEEDED), any());
        verify(steps).delete(eq(job), eq("part-1.zip"), deletion.capture());
        assertThat(deletion.getValue()).as("the time left of the five minutes of the deletion")
            .isEqualTo(Duration.ofMinutes(5));
        verify(steps, never()).put(eq(job), eq("part-2.zip"), any(), anyString(), anyString(), any());
    }

    @Test
    void a_rest_below_a_microsecond_before_the_deadline_is_no_full_millisecond_in_the_bound_of_a_request() {
        ExportJobView job = begun();
        stores(job);
        Instant almost = DEADLINE.minusMillis(1).plusNanos(1);
        when(steps.bucket(eq(job), any())).thenAnswer(call -> {
            clock.at(almost);
            return true;
        });
        org.mockito.ArgumentCaptor<Duration> within = org.mockito.ArgumentCaptor.forClass(Duration.class);

        runner(1).run(TICKET);

        verify(steps).put(eq(job), eq("part-1.zip"), any(), anyString(), anyString(), within.capture());
        assertThat(within.getValue()).as("one millisecond less one nanosecond is left, at the clock's precision")
            .isEqualTo(Duration.ofNanos(999_999))
            .isLessThan(Duration.ofMillis(1));
    }

    @Test
    void a_bucket_whose_requests_are_cut_off_at_the_deadline_ends_the_run_with_it_and_reads_no_page() {
        ExportJobView job = begun();
        when(steps.bucket(eq(job), any())).thenReturn(false);
        org.mockito.ArgumentCaptor<Duration> within = org.mockito.ArgumentCaptor.forClass(Duration.class);

        runner(1).run(TICKET);

        verify(steps).bucket(eq(job), within.capture());
        assertThat(within.getValue()).as("the time left until the deadline, sixty minutes after the begin")
            .isEqualTo(Duration.ofMinutes(60));
        verify(steps, never()).page(any(), any(), any());
        verify(steps).fail(eq(TENANT), eq(job), eq("running"), eq(ExportFailure.DEADLINE_EXCEEDED), any());
        verify(steps, never()).put(any(), anyString(), any(), anyString(), anyString(), any());
    }

    @Test
    void a_deletion_whose_five_minutes_have_passed_before_its_first_name_sends_no_request_and_builds_no_list() {
        when(tenants.bind(any())).thenReturn(() -> { });
        ExportRunner runner = new ExportRunner(steps, tenants, clock, executor(), direct(),
            new ExportRunner.Limits(1, 10, ExportRunner.UNIT_MAXIMUM, ExportArchive.DIRECTORY_MAXIMUM, Duration.ZERO));
        ExportJobView job = job("failed");

        assertTimeoutPreemptively(Duration.ofSeconds(10),
            () -> runner.remove(job, new ExportRunner.Laid(Integer.MAX_VALUE, true)),
            "no list of the names of 2147483647 parts is built before the time of the deletion is asked");

        verify(steps, never()).delete(any(), anyString(), any());
    }

    @Test
    void the_deletion_of_the_parts_ends_at_the_last_number_an_int_holds_without_counting_past_it() {
        ExportRunner runner = runner(1);
        ExportJobView job = job("failed");

        boolean left = assertTimeoutPreemptively(Duration.ofSeconds(10),
            () -> runner.removeParts(job, Integer.MAX_VALUE - 1, Integer.MAX_VALUE, BEGUN.plus(Duration.ofMinutes(5))),
            "the count of the parts ends at 2147483647 and does not run over into the negative numbers");

        assertThat(left).isTrue();
        verify(steps).delete(eq(job), eq("part-2147483646.zip"), any());
        verify(steps).delete(eq(job), eq("part-2147483647.zip"), any());
        verify(steps, org.mockito.Mockito.times(2)).delete(eq(job), anyString(), any());
    }

    @Test
    void a_failure_whose_change_finds_the_job_no_longer_running_ends_the_run_without_a_further_change() {
        ExportJobView job = begun();
        when(steps.page(TENANT, job, Optional.empty())).thenThrow(new IllegalStateException("probe"));
        when(steps.fail(any(), any(), anyString(), any(), any())).thenReturn(false);

        runner(1).run(TICKET);

        verify(steps).fail(eq(TENANT), eq(job), eq("running"), eq(ExportFailure.UNEXPECTED_FAILURE), any());
        verify(steps, never()).finish(any(), any(), anyString(), any());
        verify(steps, never()).delete(any(), anyString(), any());
        verify(steps, never()).put(any(), anyString(), any(), anyString(), anyString(), any());
    }

    @Test
    void a_full_page_of_documents_is_followed_by_the_next_page_after_its_last_head() throws IOException {
        ExportJobView job = queued();
        found(job);
        when(steps.begin(any(), eq(job), any())).thenReturn(true);
        when(steps.bucket(eq(job), any())).thenReturn(true);
        List<ExportHead> full = new ArrayList<>();
        for (int n = 0; n < ExportRun.PAGE_SIZE; n++) {
            full.add(new ExportHead(new UUID(0xD0, n), "default", "d" + n, CREATED));
        }
        when(steps.page(TENANT, job, Optional.empty())).thenReturn(full);
        when(steps.page(TENANT, job, Optional.of(full.get(full.size() - 1)))).thenReturn(List.of(SECOND));
        when(steps.unit(eq(TENANT), eq(job), any(), eq(PREFIX), any())).thenReturn(ExportRun.UnitOutcome.GONE);
        when(steps.unit(eq(TENANT), eq(job), eq(SECOND), eq(PREFIX), any())).thenAnswer(writes("b"));
        stores(job);
        when(steps.finish(eq(TENANT), eq(job), anyString(), any())).thenReturn(true);

        runner(1_000).run(TICKET);

        verify(steps).page(TENANT, job, Optional.of(full.get(full.size() - 1)));
        verify(steps).put(eq(job), eq("part-1.zip"), any(), anyString(), anyString(), any());
        verify(steps).finish(eq(TENANT), eq(job), anyString(), any());
        assertThat(ExportRun.PAGE_SIZE).as("a full page is 50 heads").isEqualTo(50);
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
        ExportRunner runner = new ExportRunner(steps, context, clock, worker, direct(), limits(1));

        runner.handOver(TICKET, queued());
        assertThat(worker.submit(context::current).get(10, TimeUnit.SECONDS))
            .as("after a run the thread answers the configured tenant again").isEqualTo(CONFIGURED);
        runner.handOver(TICKET, queued());
        assertThat(worker.submit(context::current).get(10, TimeUnit.SECONDS))
            .as("after a failed run too").isEqualTo(CONFIGURED);

        assertThat(during).as("every read of the runs under the tenant of their job").hasSizeGreaterThan(1)
            .containsOnly(TENANT);
    }

    @Test
    void a_job_the_executor_does_not_take_is_failed_and_never_left_waiting() {
        ExecutorService closed = executor();
        closed.shutdownNow();
        ExportJobView job = queued();
        when(steps.job(TENANT, JOB)).thenReturn(Optional.of(job("failed")));

        ExportJobView answered = new ExportRunner(steps, tenants, clock, closed, direct(), limits(1))
            .handOver(TICKET, job);

        verify(steps).fail(eq(TENANT), eq(job), eq("queued"), eq(ExportFailure.UNEXPECTED_FAILURE), any());
        assertThat(answered.state()).isEqualTo("failed");
    }

    @Test
    void the_executor_of_the_service_refuses_a_run_beyond_two_running_and_a_hundred_waiting() throws Exception {
        ExecutorService real = ExportRunner.executor(ExportRunner.RUNNING_MAXIMUM, ExportRunner.QUEUED_MAXIMUM);
        executors.add(real);
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch started = new CountDownLatch(2);
        for (int n = 0; n < 2 + 100; n++) {
            real.execute(() -> {
                started.countDown();
                try {
                    release.await(30, TimeUnit.SECONDS);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
            });
        }
        assertThat(started.await(10, TimeUnit.SECONDS)).as("two run at once").isTrue();
        ExportJobView job = queued();
        when(steps.job(TENANT, JOB)).thenReturn(Optional.of(job("failed")));

        ExportJobView answered = new ExportRunner(steps, tenants, clock, real, direct(), limits(1))
            .handOver(TICKET, job);
        release.countDown();

        verify(steps).fail(eq(TENANT), eq(job), eq("queued"), eq(ExportFailure.UNEXPECTED_FAILURE), any());
        assertThat(answered.state()).as("failed, not queued").isEqualTo("failed");
        assertThat(ExportRunner.QUEUED_MAXIMUM).as("a hundred, from the change list of the review").isEqualTo(100);
    }

    /** A runner on the test's thread, each step run directly, whose parts close at {@code partBytes} bytes. */
    private ExportRunner runner(long partBytes) {
        when(tenants.bind(any())).thenReturn(() -> { });
        return new ExportRunner(steps, tenants, clock, executor(), direct(), limits(partBytes));
    }

    private static ExportRunner.Limits limits(long partBytes) {
        return new ExportRunner.Limits(partBytes, 10_000, ExportRunner.UNIT_MAXIMUM, ExportArchive.DIRECTORY_MAXIMUM,
            ExportRunner.CLEANUP);
    }

    /** A waiting job found by the run, which begins, reads one page of two documents, each a unit. */
    private ExportJobView begun() {
        ExportJobView job = queued();
        found(job);
        when(steps.begin(any(), eq(job), any())).thenReturn(true);
        when(steps.bucket(eq(job), any())).thenReturn(true);
        when(steps.page(TENANT, job, Optional.empty())).thenReturn(List.of(FIRST, SECOND));
        try {
            when(steps.unit(eq(TENANT), eq(job), eq(FIRST), eq(PREFIX), any())).thenAnswer(writes("a"));
            when(steps.unit(eq(TENANT), eq(job), eq(SECOND), eq(PREFIX), any())).thenAnswer(writes("b"));
        } catch (IOException unwritten) {
            throw new IllegalStateException(unwritten);
        }
        return job;
    }

    private void stores(ExportJobView job) {
        when(steps.put(eq(job), anyString(), any(), anyString(), anyString(), any()))
            .thenReturn(ExportRun.Stored.WRITTEN);
    }

    private void advanceOnDelete(ExportJobView job, String name, Duration by) {
        org.mockito.Mockito.doAnswer(call -> {
            clock.at(clock.instant().plus(by));
            return null;
        }).when(steps).delete(eq(job), eq(name), any());
    }

    /** A unit {@code {"n": slug}} without sections, written in full through the writer the run hands over. */
    private static Answer<ExportRun.UnitOutcome> writes(String slug) {
        return call -> {
            ExportUnitWriter writer = call.getArgument(4);
            if (!writer.begin("documents://probe/default/" + slug, "default/" + slug + ".json", Map.of("n", slug))
                    || !writer.proceed()) {
                return ExportRun.UnitOutcome.STOPPED;
            }
            return writer.end() ? ExportRun.UnitOutcome.WRITTEN : ExportRun.UnitOutcome.STOPPED;
        };
    }

    private void found(ExportJobView job) {
        when(steps.job(TENANT, JOB)).thenReturn(Optional.of(job));
    }

    private static ExportJobView queued() {
        return new ExportJobView(JOB, SCOPE_ID, "queued", Optional.empty(), "probe-writer", CREATED, Optional.empty(),
            Optional.empty(), Optional.empty(), Optional.empty());
    }

    private static ExportJobView job(String state) {
        return new ExportJobView(JOB, SCOPE_ID, state, Optional.empty(), "probe-writer", CREATED, Optional.of(CREATED),
            Optional.empty(), Optional.empty(), Optional.empty());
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

    /** The temporary files of export runs, {@code kumbuka-export-*}, standing now. */
    private static List<Path> temporaryFiles() {
        try (var listed = Files.list(Path.of(System.getProperty("java.io.tmpdir")))) {
            return listed.filter(path -> path.getFileName().toString().startsWith("kumbuka-export-")).sorted()
                .toList();
        } catch (IOException unlisted) {
            throw new IllegalStateException(unlisted);
        }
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
