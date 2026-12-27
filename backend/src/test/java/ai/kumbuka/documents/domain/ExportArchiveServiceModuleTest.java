/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import ai.kumbuka.documents.repository.AttachmentRepository;
import ai.kumbuka.documents.repository.ExportJobRepository;
import ai.kumbuka.documents.repository.ScopeAccessRepository;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import java.io.ByteArrayInputStream;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * The listing of the export jobs of a scope, the fetch of an object of an
 * archive and the deletion of a job with its archive (REA-0001 S13) against a
 * mocked store and a mocked attachment store, in the order the order of the
 * export fixes: the reserved path first in every step; a job found overdue
 * failed first by the change a read makes; a job that then waits or runs
 * refused with {@code EXPORT_RUNNING} naming itself; a failed job nothing to
 * fetch and something to delete; the objects of a deletion listed page by page
 * under {@code export/<job>/}, after the last key of the page before, within
 * five minutes and no request after them; the row deleted by a statement on a
 * job that ended, and answered as it stood. The deadline of a job, 60
 * minutes, and the keys are written here from the order; the bound of the
 * deletion, five minutes, and of the opening of an object, 30 seconds, are
 * the constants the service chose where the order asks for a fixed bound,
 * restated here as literals so that a change of either turns a test red. The
 * paths through a real database and a real store are the integration tests'.
 */
class ExportArchiveServiceModuleTest {

    private static final Instant NOW = Instant.parse("2026-12-24T12:00:00Z");
    private static final UUID TENANT = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final UUID SCOPE_ID = UUID.fromString("00000000-0000-4000-8000-000000000010");
    private static final UUID JOB = UUID.fromString("0b1c2d3e-4f50-4617-8899-aabbccddeeff");
    private static final String SCOPE = "probe-documents";
    private static final String BUCKET = "scope-00000000-0000-4000-8000-000000000010";
    private static final String PREFIX = "export/0b1c2d3e-4f50-4617-8899-aabbccddeeff/";
    private static final String DIGEST = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";
    private static final Optional<CallFacts> DIRECT = Optional.of(new CallFacts(false, true));
    private static final ExportFile MANIFEST = ExportFile.parse("manifest.json").orElseThrow();

    private final ExportJobRepository jobs = mock(ExportJobRepository.class);
    private final AttachmentRepository objects = mock(AttachmentRepository.class);
    private final SetClock clock = new SetClock(NOW);
    private final ExportService exports = new ExportService(jobs, mock(ScopeAccessRepository.class), objects, clock);

    @Test
    void a_delegated_call_is_refused_by_every_step_before_anything_is_read_or_sent() {
        ExportJobView done = view("done");
        for (Optional<CallFacts> facts : List.of(Optional.<CallFacts>empty(), Optional.of(new CallFacts(true, true)),
                Optional.of(new CallFacts(false, false)))) {
            delegated(() -> exports.list(SCOPE, SCOPE_ID, new ExportListing(TENANT, 50, Optional.empty()), facts));
            delegated(() -> exports.fetch(SCOPE, SCOPE_ID, JOB, facts));
            delegated(() -> exports.open(SCOPE, SCOPE_ID, done, MANIFEST, facts));
            delegated(() -> exports.delete(SCOPE, SCOPE_ID, JOB, facts));
            delegated(() -> exports.purge(SCOPE, SCOPE_ID, done, facts));
            delegated(() -> exports.forget(SCOPE, SCOPE_ID, done, facts));
        }
        verifyNoInteractions(jobs, objects);
    }

    @Test
    void a_waiting_or_running_job_refuses_the_fetch_and_the_deletion_naming_itself() {
        for (String state : List.of("queued", "running")) {
            ExportJob standing = job(state, NOW.minus(Duration.ofMinutes(59)),
                state.equals("running") ? Optional.of(NOW.minus(Duration.ofMinutes(59))) : Optional.empty());
            when(jobs.find(SCOPE_ID, JOB)).thenReturn(Optional.of(standing));

            running(() -> exports.fetch(SCOPE, SCOPE_ID, JOB, DIRECT));
            running(() -> exports.delete(SCOPE, SCOPE_ID, JOB, DIRECT));
        }
        verify(jobs, never()).fail(any(), any(), any(), any(), any());
        verifyNoInteractions(objects);
    }

    @Test
    void an_overdue_job_is_failed_first_and_then_has_nothing_to_fetch_and_is_deleted() {
        ExportJob overdue = job("running", NOW.minus(Duration.ofMinutes(90)), Optional.of(NOW.minus(Duration.ofMinutes(60))));
        ExportJob failed = job("failed", NOW.minus(Duration.ofMinutes(90)), Optional.of(NOW.minus(Duration.ofMinutes(60))));
        when(jobs.find(SCOPE_ID, JOB)).thenReturn(Optional.of(overdue), Optional.of(failed), Optional.of(overdue),
            Optional.of(failed));

        assertThatThrownBy(() -> exports.fetch(SCOPE, SCOPE_ID, JOB, DIRECT))
            .isInstanceOfSatisfying(DocumentsException.class,
                refused -> assertThat(refused.reason()).isEqualTo(DocumentsException.Reason.NOT_FOUND));
        ExportJobView deletable = exports.delete(SCOPE, SCOPE_ID, JOB, DIRECT);

        verify(jobs, times(2)).fail(SCOPE_ID, JOB, "running", "DEADLINE_EXCEEDED", NOW);
        assertThat(deletable.state()).isEqualTo("failed");
    }

    @Test
    void a_failed_job_has_nothing_to_fetch_a_done_one_is_fetched_and_an_absent_one_is_not_found() {
        ExportJob failed = job("failed", NOW.minus(Duration.ofMinutes(5)), Optional.of(NOW.minus(Duration.ofMinutes(5))));
        when(jobs.find(SCOPE_ID, JOB)).thenReturn(Optional.of(failed));
        notFound(() -> exports.fetch(SCOPE, SCOPE_ID, JOB, DIRECT));

        ExportJob done = job("done", NOW.minus(Duration.ofMinutes(5)), Optional.of(NOW.minus(Duration.ofMinutes(5))));
        when(jobs.find(SCOPE_ID, JOB)).thenReturn(Optional.of(done));
        assertThat(exports.fetch(SCOPE, SCOPE_ID, JOB, DIRECT).state()).isEqualTo("done");

        when(jobs.find(SCOPE_ID, JOB)).thenReturn(Optional.empty());
        notFound(() -> exports.fetch(SCOPE, SCOPE_ID, JOB, DIRECT));
        notFound(() -> exports.delete(SCOPE, SCOPE_ID, JOB, DIRECT));
        verifyNoInteractions(objects);
    }

    @Test
    void an_object_is_opened_at_its_key_in_the_bucket_of_the_scope_bounded_by_thirty_seconds_or_is_not_found() {
        ExportFile part = ExportFile.parse("part-2.zip").orElseThrow();
        AttachmentRepository.Opened opened = mock(AttachmentRepository.Opened.class);
        ByteArrayInputStream bytes = new ByteArrayInputStream(new byte[] {1, 2, 3});
        when(opened.content()).thenReturn(bytes);
        when(opened.size()).thenReturn(3L);
        when(objects.open(new AttachmentLocation(BUCKET, PREFIX + "part-2.zip"), Duration.ofSeconds(30)))
            .thenReturn(Optional.of(opened));

        ExportObject object = exports.open(SCOPE, SCOPE_ID, view("done"), part, DIRECT);

        assertThat(object.content()).isSameAs(bytes);
        assertThat(object.size()).isEqualTo(3);
        assertThat(object.file()).isEqualTo(part);
        object.abort();
        verify(opened).abort();
        when(objects.open(new AttachmentLocation(BUCKET, PREFIX + "manifest.json"), Duration.ofSeconds(30)))
            .thenReturn(Optional.empty());
        notFound(() -> exports.open(SCOPE, SCOPE_ID, view("done"), MANIFEST, DIRECT));
        verifyNoInteractions(jobs);
    }

    @Test
    void the_deletion_lists_every_page_under_the_prefix_of_the_job_after_the_last_key_and_deletes_what_it_lists() {
        when(objects.list(eq(BUCKET), eq(PREFIX), eq(Optional.empty()), any())).thenReturn(Optional.of(listing(true,
            PREFIX + "manifest.json", PREFIX + "part-1.zip")));
        when(objects.list(eq(BUCKET), eq(PREFIX), eq(Optional.of(PREFIX + "part-1.zip")), any()))
            .thenReturn(Optional.of(listing(false, PREFIX + "part-2.zip")));

        assertThat(exports.purge(SCOPE, SCOPE_ID, view("failed"), DIRECT)).as("every object deleted").isTrue();

        InOrder order = inOrder(objects);
        order.verify(objects).list(eq(BUCKET), eq(PREFIX), eq(Optional.empty()), eq(Duration.ofMinutes(5)));
        order.verify(objects).delete(eq(new AttachmentLocation(BUCKET, PREFIX + "manifest.json")), any());
        order.verify(objects).delete(eq(new AttachmentLocation(BUCKET, PREFIX + "part-1.zip")), any());
        order.verify(objects).list(eq(BUCKET), eq(PREFIX), eq(Optional.of(PREFIX + "part-1.zip")), any());
        order.verify(objects).delete(eq(new AttachmentLocation(BUCKET, PREFIX + "part-2.zip")), any());
        verify(objects, times(3)).delete(any(), any());
        verifyNoInteractions(jobs);
    }

    @Test
    void the_deletion_of_a_job_whose_bucket_is_absent_deletes_nothing() {
        when(objects.list(eq(BUCKET), eq(PREFIX), eq(Optional.empty()), any())).thenReturn(Optional.empty());

        assertThat(exports.purge(SCOPE, SCOPE_ID, view("done"), DIRECT)).as("nothing to delete").isTrue();

        verify(objects, never()).delete(any(), any());
    }

    @Test
    void the_deletion_sends_no_request_once_its_five_minutes_have_passed_and_answers_that_it_ran_out() {
        when(objects.list(eq(BUCKET), eq(PREFIX), eq(Optional.empty()), any())).thenReturn(Optional.of(listing(true,
            PREFIX + "part-1.zip", PREFIX + "part-2.zip")));
        doAnswer(call -> {
            clock.at(NOW.plus(Duration.ofMinutes(5)).minusNanos(999_999));
            return null;
        }).when(objects).delete(eq(new AttachmentLocation(BUCKET, PREFIX + "part-1.zip")), any());

        assertThat(exports.purge(SCOPE, SCOPE_ID, view("done"), DIRECT)).as("the time ran out").isFalse();

        verify(objects).delete(eq(new AttachmentLocation(BUCKET, PREFIX + "part-1.zip")), eq(Duration.ofMinutes(5)));
        verify(objects, never()).delete(eq(new AttachmentLocation(BUCKET, PREFIX + "part-2.zip")), any());
        verify(objects, times(1)).list(any(), any(), any(), any());
    }

    @Test
    void a_failure_of_the_store_in_the_middle_of_the_list_stops_the_deletion_with_it() {
        when(objects.list(eq(BUCKET), eq(PREFIX), eq(Optional.empty()), any())).thenReturn(Optional.of(listing(false,
            PREFIX + "manifest.json", PREFIX + "part-1.zip", PREFIX + "part-2.zip")));
        IllegalStateException down = new IllegalStateException("probe: the store went away");
        doThrow(down).when(objects).delete(eq(new AttachmentLocation(BUCKET, PREFIX + "part-1.zip")), any());

        assertThatThrownBy(() -> exports.purge(SCOPE, SCOPE_ID, view("done"), DIRECT)).isSameAs(down);

        verify(objects).delete(eq(new AttachmentLocation(BUCKET, PREFIX + "manifest.json")), any());
        verify(objects, never()).delete(eq(new AttachmentLocation(BUCKET, PREFIX + "part-2.zip")), any());
    }

    @Test
    void the_row_is_deleted_by_a_statement_on_an_ended_job_and_answered_as_it_stood_or_is_not_found() {
        ExportJob done = job("done", NOW.minus(Duration.ofMinutes(5)), Optional.of(NOW.minus(Duration.ofMinutes(5))));
        when(jobs.find(SCOPE_ID, JOB)).thenReturn(Optional.of(done));
        when(jobs.delete(SCOPE_ID, JOB)).thenReturn(true, false);

        ExportJobView deleted = exports.forget(SCOPE, SCOPE_ID, view("done"), DIRECT).orElseThrow();
        assertThat(deleted.id()).isEqualTo(JOB);
        assertThat(deleted.state()).isEqualTo("done");
        assertThat(deleted.archiveDigest()).contains(DIGEST);

        assertThat(exports.forget(SCOPE, SCOPE_ID, view("done"), DIRECT)).as("the statement found no row").isEmpty();
        when(jobs.find(SCOPE_ID, JOB)).thenReturn(Optional.empty());
        assertThat(exports.forget(SCOPE, SCOPE_ID, view("done"), DIRECT)).as("no such row").isEmpty();
        verify(jobs, times(2)).delete(SCOPE_ID, JOB);
    }

    @Test
    void a_page_that_names_a_key_outside_the_prefix_of_the_job_stops_the_deletion_and_nothing_of_it_is_deleted() {
        for (String foreign : List.of("file/" + DIGEST, "export/0b1c2d3e-4f50-4617-8899-aabbccddeef0/part-1.zip",
                "export/0b1c2d3e-4f50-4617-8899-aabbccddeeff", "Export/0b1c2d3e-4f50-4617-8899-aabbccddeeff/x")) {
            AttachmentRepository store = mock(AttachmentRepository.class);
            ExportService service = new ExportService(jobs, mock(ScopeAccessRepository.class), store, clock);
            when(store.list(eq(BUCKET), eq(PREFIX), eq(Optional.empty()), any())).thenReturn(Optional.of(listing(false,
                PREFIX + "manifest.json", foreign, PREFIX + "part-1.zip")));

            assertThatThrownBy(() -> service.purge(SCOPE, SCOPE_ID, view("done"), DIRECT)).as(foreign)
                .isInstanceOf(IllegalStateException.class);

            verify(store, never()).delete(any(), any());
        }
    }

    @Test
    void an_empty_page_that_says_more_follow_is_a_failure_of_the_store_and_no_end() {
        when(objects.list(eq(BUCKET), eq(PREFIX), eq(Optional.empty()), any())).thenReturn(Optional.of(listing(true)));

        assertThatThrownBy(() -> exports.purge(SCOPE, SCOPE_ID, view("done"), DIRECT))
            .isInstanceOf(IllegalStateException.class);

        verify(objects, times(1)).list(any(), any(), any(), any());
        verify(objects, never()).delete(any(), any());
    }

    @Test
    void the_listing_fails_the_overdue_job_of_the_scope_first_and_changes_no_other_row() {
        ExportJob overdue = job("queued", NOW.minus(Duration.ofMinutes(60)), Optional.empty());
        when(jobs.standing(SCOPE_ID)).thenReturn(Optional.of(overdue));
        when(jobs.page(eq(SCOPE_ID), any(), anyInt())).thenReturn(List.of());

        exports.list(SCOPE, SCOPE_ID, new ExportListing(TENANT, 50, Optional.empty()), DIRECT);

        InOrder order = inOrder(jobs);
        order.verify(jobs).fail(SCOPE_ID, JOB, "queued", "DEADLINE_EXCEEDED", NOW);
        order.verify(jobs).page(SCOPE_ID, Optional.empty(), 51);
        verify(jobs, times(1)).fail(any(), any(), anyString(), anyString(), any());
    }

    @Test
    void the_listing_leaves_a_job_short_of_its_deadline_as_it_stands() {
        ExportJob fresh = job("running", NOW.minus(Duration.ofMinutes(90)), Optional.of(NOW.minus(Duration.ofMinutes(59))));
        when(jobs.standing(SCOPE_ID)).thenReturn(Optional.of(fresh));
        when(jobs.page(eq(SCOPE_ID), any(), anyInt())).thenReturn(List.of(fresh));

        Page<ExportJobView> page = exports.list(SCOPE, SCOPE_ID, new ExportListing(TENANT, 50, Optional.empty()),
            DIRECT);

        assertThat(page.objects()).extracting(ExportJobView::state).containsExactly("running");
        verify(jobs, never()).fail(any(), any(), any(), any(), any());
    }

    @Test
    void a_full_page_has_a_cursor_of_its_last_job_and_the_next_page_goes_on_after_it_the_last_page_has_none() {
        Instant created = Instant.parse("2026-12-24T10:00:00.123456Z");
        UUID second = UUID.fromString("0b1c2d3e-4f50-4617-8899-aabbccddee00");
        UUID third = UUID.fromString("0b1c2d3e-4f50-4617-8899-aabbccddee01");
        when(jobs.standing(SCOPE_ID)).thenReturn(Optional.empty());
        List<ExportJob> rows = List.of(job(JOB, created), job(second, created), job(third, created));
        when(jobs.page(SCOPE_ID, Optional.empty(), 3)).thenReturn(rows);

        Page<ExportJobView> first = exports.list(SCOPE, SCOPE_ID, new ExportListing(TENANT, 2, Optional.empty()),
            DIRECT);

        assertThat(first.objects()).extracting(ExportJobView::id).containsExactly(JOB, second);
        assertThat(first.nextCursor()).isPresent();
        ExportCursor cursor = ExportCursor.read(first.nextCursor().orElseThrow());
        assertThat(cursor).isEqualTo(new ExportCursor(TENANT, SCOPE, created, second));

        List<ExportJob> rest = List.of(job(third, created));
        when(jobs.page(SCOPE_ID, Optional.of(new ExportJobRepository.Keyset(created, second)), 3)).thenReturn(rest);
        Page<ExportJobView> last = exports.list(SCOPE, SCOPE_ID, new ExportListing(TENANT, 2, Optional.of(cursor)),
            DIRECT);
        assertThat(last.objects()).extracting(ExportJobView::id).containsExactly(third);
        assertThat(last.nextCursor()).as("the last page").isEmpty();
    }

    private static void delegated(org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(DocumentsException.class,
            refused -> assertThat(refused.reason()).isEqualTo(DocumentsException.Reason.ACTOR_DELEGATED));
    }

    private static void notFound(org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(DocumentsException.class,
            refused -> assertThat(refused.reason()).isEqualTo(DocumentsException.Reason.NOT_FOUND));
    }

    private static void running(org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(DocumentsException.class, refused -> {
            assertThat(refused.reason()).isEqualTo(DocumentsException.Reason.EXPORT_RUNNING);
            assertThat(refused.runningJob()).contains(new RunningExport(SCOPE, JOB));
        });
    }

    private static AttachmentRepository.Listing listing(boolean truncated, String... keys) {
        List<AttachmentRepository.Listed> listed = new ArrayList<>();
        for (String key : keys) {
            listed.add(new AttachmentRepository.Listed(key, 1, NOW));
        }
        return new AttachmentRepository.Listing(listed, truncated);
    }

    /** The job of the scope in {@code state}, as a view, done with the digest above. */
    private static ExportJobView view(String state) {
        return new ExportJobView(JOB, SCOPE_ID, state, Optional.empty(), "probe-writer", NOW.minusSeconds(600),
            Optional.of(NOW.minusSeconds(600)), Optional.of(NOW.minusSeconds(300)),
            state.equals("failed") ? Optional.of("UNEXPECTED_FAILURE") : Optional.empty(),
            state.equals("done") ? Optional.of(DIGEST) : Optional.empty());
    }

    /** A done job {@code id} of the scope, created at {@code created}. */
    private static ExportJob job(UUID id, Instant created) {
        ExportJob job = job("done", created, Optional.of(created));
        when(job.id()).thenReturn(id);
        return job;
    }

    /** A job of the scope in {@code state}, created at {@code created}, started at {@code started}. */
    private static ExportJob job(String state, Instant created, Optional<Instant> started) {
        ExportJob job = mock(ExportJob.class);
        when(job.id()).thenReturn(JOB);
        when(job.scopeId()).thenReturn(SCOPE_ID);
        when(job.state()).thenReturn(state);
        when(job.selection()).thenReturn(Optional.empty());
        when(job.requestedBy()).thenReturn("probe-writer");
        when(job.createdAt()).thenReturn(created);
        when(job.startedAt()).thenReturn(started);
        when(job.finishedAt()).thenReturn(Optional.empty());
        when(job.error()).thenReturn(Optional.empty());
        when(job.archiveDigest()).thenReturn(state.equals("done") ? Optional.of(DIGEST) : Optional.empty());
        return job;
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
