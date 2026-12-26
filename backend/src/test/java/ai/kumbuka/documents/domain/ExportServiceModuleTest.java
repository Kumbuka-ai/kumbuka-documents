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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * The start and the read of an export job (REA-0001 S13) against a mocked
 * store, in the order the order of the export fixes: the reserved path first,
 * then the resolution of the filter, then, under the lock of the scope, the
 * waiting or running job -- an overdue one failed first with
 * {@code DEADLINE_EXCEEDED}, any other refusing the start with
 * {@code EXPORT_RUNNING} and naming itself -- and only then the new job,
 * {@code queued}, its filter as sent. The deadline, 60 minutes, is written
 * here from the order. Where the failing of an overdue job finds no row --
 * its run moved it from {@code queued} to {@code running} between the read
 * and the change, which the lock of the scope does not hold back --, the job
 * is read again under the lock; that interleaving cannot be brought about on
 * a real database without a hook into the run, so both of its ways are held
 * here against the mocked store. The paths through a real database are the
 * integration tests'.
 */
class ExportServiceModuleTest {

    private static final Instant NOW = Instant.parse("2026-12-24T12:00:00Z");
    private static final UUID SCOPE_ID = UUID.fromString("00000000-0000-4000-8000-000000000010");
    private static final UUID STANDING = UUID.fromString("0b1c2d3e-4f50-4617-8899-aabbccddeeff");
    private static final String SCOPE = "probe-documents";
    private static final String WRITER = "probe-writer";
    private static final Optional<CallFacts> DIRECT = Optional.of(new CallFacts(false, true));

    private final ExportJobRepository jobs = mock(ExportJobRepository.class);
    private final ScopeAccessRepository scopes = mock(ScopeAccessRepository.class);
    private final AttachmentRepository objects = mock(AttachmentRepository.class);
    private final Scope scope = mock(Scope.class);
    private final ExportService exports = new ExportService(jobs, scopes, objects,
        Clock.fixed(NOW, ZoneOffset.UTC));

    @BeforeEach
    void setUp() {
        when(scope.id()).thenReturn(SCOPE_ID);
        when(scopes.findAs(WRITER, SCOPE)).thenReturn(Optional.of(scope));
        when(jobs.insert(any())).thenAnswer(call -> call.getArgument(0));
    }

    @Test
    void a_delegated_call_is_refused_before_anything_is_read() {
        for (Optional<CallFacts> facts : java.util.List.of(Optional.<CallFacts>empty(),
                Optional.of(new CallFacts(true, true)), Optional.of(new CallFacts(false, false)))) {
            assertThatThrownBy(() -> exports.start(SCOPE, SCOPE_ID, WRITER, Optional.empty(), facts))
                .isInstanceOfSatisfying(DocumentsException.class,
                    refused -> assertThat(refused.reason()).isEqualTo(DocumentsException.Reason.ACTOR_DELEGATED));
            assertThatThrownBy(() -> exports.read(SCOPE, SCOPE_ID, STANDING, facts))
                .isInstanceOfSatisfying(DocumentsException.class,
                    refused -> assertThat(refused.reason()).isEqualTo(DocumentsException.Reason.ACTOR_DELEGATED));
        }
        verifyNoInteractions(jobs, scopes);
    }

    @Test
    void a_filter_on_a_field_query_does_not_know_is_refused_before_the_scope_is_locked() {
        Filter filter = (Filter) QueryModel.parse("author eq 'someone'");

        assertThatThrownBy(() -> exports.start(SCOPE, SCOPE_ID, WRITER,
                Optional.of(new ExportSelection("author eq 'someone'", filter)), DIRECT))
            .isInstanceOfSatisfying(DocumentsException.class, refused -> {
                assertThat(refused.reason()).isEqualTo(DocumentsException.Reason.PREDICATE_UNKNOWN);
                assertThat(refused.offenders()).containsExactly("filter.author");
            });
        verifyNoInteractions(jobs);
    }

    @Test
    void a_filter_naming_a_person_is_admitted_as_in_query_and_stored_as_sent() {
        String text = "creator eq 'probe-writer' and existence eq 'trashed'";
        when(jobs.standing(SCOPE_ID)).thenReturn(Optional.empty());

        ExportJobView started = exports.start(SCOPE, SCOPE_ID, WRITER,
            Optional.of(new ExportSelection(text, (Filter) QueryModel.parse(text))), DIRECT);

        assertThat(started.state()).isEqualTo("queued");
        assertThat(started.filter()).contains(text);
        assertThat(started.requestedBy()).isEqualTo(WRITER);
        assertThat(started.createdAt()).isEqualTo(NOW);
        assertThat(started.startedAt()).isEmpty();
        assertThat(started.scopeId()).isEqualTo(SCOPE_ID);
    }

    @Test
    void a_waiting_or_running_job_refuses_the_start_and_is_named_by_the_refusal() {
        for (String state : java.util.List.of("queued", "running")) {
            ExportJob standing = job(state, NOW.minus(Duration.ofMinutes(59)), state.equals("running")
                ? Optional.of(NOW.minus(Duration.ofMinutes(59))) : Optional.empty());
            when(jobs.standing(SCOPE_ID)).thenReturn(Optional.of(standing));

            assertThatThrownBy(() -> exports.start(SCOPE, SCOPE_ID, WRITER, Optional.empty(), DIRECT))
                .isInstanceOfSatisfying(DocumentsException.class, refused -> {
                    assertThat(refused.reason()).isEqualTo(DocumentsException.Reason.EXPORT_RUNNING);
                    assertThat(refused.runningJob()).contains(new RunningExport(SCOPE, STANDING));
                });
        }
        verify(jobs, never()).insert(any());
        verify(jobs, never()).fail(any(), any(), any(), any(), any());
    }

    @Test
    void an_overdue_job_of_either_state_is_failed_first_under_the_lock_and_the_start_goes_on() {
        for (String state : java.util.List.of("queued", "running")) {
            ExportJobRepository store = mock(ExportJobRepository.class);
            when(store.insert(any())).thenAnswer(call -> call.getArgument(0));
            ExportService service = new ExportService(store, scopes, objects, Clock.fixed(NOW, ZoneOffset.UTC));
            ExportJob standing = job(state, NOW.minus(Duration.ofMinutes(state.equals("queued") ? 60 : 90)),
                state.equals("running") ? Optional.of(NOW.minus(Duration.ofMinutes(60))) : Optional.empty());
            when(store.standing(SCOPE_ID)).thenReturn(Optional.of(standing));
            when(store.fail(SCOPE_ID, STANDING, state, "DEADLINE_EXCEEDED", NOW)).thenReturn(true);

            ExportJobView started = service.start(SCOPE, SCOPE_ID, WRITER, Optional.empty(), DIRECT);

            InOrder order = inOrder(scopes, store);
            order.verify(store).lockScope(SCOPE_ID);
            order.verify(store).standing(SCOPE_ID);
            order.verify(store).fail(SCOPE_ID, STANDING, state, "DEADLINE_EXCEEDED", NOW);
            ArgumentCaptor<ExportJob> laid = ArgumentCaptor.forClass(ExportJob.class);
            order.verify(store).insert(laid.capture());
            assertThat(laid.getValue().state()).isEqualTo("queued");
            assertThat(laid.getValue().selection()).isEmpty();
            assertThat(started.id()).isNotEqualTo(STANDING);
        }
    }

    @Test
    void an_overdue_waiting_job_its_run_moved_to_running_meanwhile_refuses_the_start_and_is_named() {
        ExportJob waiting = job("queued", NOW.minus(Duration.ofMinutes(61)), Optional.empty());
        ExportJob running = job("running", NOW.minus(Duration.ofMinutes(61)), Optional.of(NOW.minusSeconds(1)));
        when(jobs.standing(SCOPE_ID)).thenReturn(Optional.of(waiting), Optional.of(running));
        when(jobs.fail(SCOPE_ID, STANDING, "queued", "DEADLINE_EXCEEDED", NOW)).thenReturn(false);

        assertThatThrownBy(() -> exports.start(SCOPE, SCOPE_ID, WRITER, Optional.empty(), DIRECT))
            .isInstanceOfSatisfying(DocumentsException.class, refused -> {
                assertThat(refused.reason()).isEqualTo(DocumentsException.Reason.EXPORT_RUNNING);
                assertThat(refused.runningJob()).contains(new RunningExport(SCOPE, STANDING));
            });
        InOrder order = inOrder(jobs);
        order.verify(jobs).lockScope(SCOPE_ID);
        order.verify(jobs).fail(SCOPE_ID, STANDING, "queued", "DEADLINE_EXCEEDED", NOW);
        order.verify(jobs).standing(SCOPE_ID);
        verify(jobs, never()).insert(any());
    }

    @Test
    void an_overdue_job_gone_from_the_scope_meanwhile_lets_the_start_lay_its_job_down() {
        ExportJob waiting = job("queued", NOW.minus(Duration.ofMinutes(61)), Optional.empty());
        when(jobs.standing(SCOPE_ID)).thenReturn(Optional.of(waiting), Optional.empty());
        when(jobs.fail(SCOPE_ID, STANDING, "queued", "DEADLINE_EXCEEDED", NOW)).thenReturn(false);

        ExportJobView started = exports.start(SCOPE, SCOPE_ID, WRITER, Optional.empty(), DIRECT);

        assertThat(started.state()).isEqualTo("queued");
        assertThat(started.id()).isNotEqualTo(STANDING);
        verify(jobs).insert(any());
    }

    @Test
    void the_read_answers_the_job_of_the_scope_and_fails_an_overdue_one_first() {
        ExportJob waiting = job("queued", NOW.minus(Duration.ofMinutes(60)), Optional.empty());
        ExportJob failed = job("failed", NOW.minus(Duration.ofMinutes(60)), Optional.of(NOW));
        when(jobs.find(SCOPE_ID, STANDING)).thenReturn(Optional.of(waiting), Optional.of(failed));

        ExportJobView read = exports.read(SCOPE, SCOPE_ID, STANDING, DIRECT);

        verify(jobs).fail(SCOPE_ID, STANDING, "queued", "DEADLINE_EXCEEDED", NOW);
        assertThat(read.state()).isEqualTo("failed");

        UUID absent = UUID.fromString("00000000-0000-4000-8000-00000000abcd");
        when(jobs.find(SCOPE_ID, absent)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> exports.read(SCOPE, SCOPE_ID, absent, DIRECT))
            .isInstanceOfSatisfying(DocumentsException.class,
                refused -> assertThat(refused.reason()).isEqualTo(DocumentsException.Reason.NOT_FOUND));
    }

    @Test
    void a_job_a_minute_short_of_its_deadline_is_read_as_it_stands() {
        ExportJob running = job("running", NOW.minus(Duration.ofMinutes(100)),
            Optional.of(NOW.minus(Duration.ofMinutes(59))));
        when(jobs.find(SCOPE_ID, STANDING)).thenReturn(Optional.of(running));

        assertThat(exports.read(SCOPE, SCOPE_ID, STANDING, DIRECT).state()).isEqualTo("running");
        verify(jobs, never()).fail(any(), any(), any(), any(), any());
    }

    /** A job of the scope in {@code state}, created at {@code created}, started at {@code started}. */
    private static ExportJob job(String state, Instant created, Optional<Instant> started) {
        ExportJob job = mock(ExportJob.class);
        when(job.id()).thenReturn(STANDING);
        when(job.scopeId()).thenReturn(SCOPE_ID);
        when(job.state()).thenReturn(state);
        when(job.selection()).thenReturn(Optional.empty());
        when(job.requestedBy()).thenReturn(WRITER);
        when(job.createdAt()).thenReturn(created);
        when(job.startedAt()).thenReturn(started);
        when(job.finishedAt()).thenReturn(Optional.empty());
        when(job.error()).thenReturn(Optional.empty());
        when(job.archiveDigest()).thenReturn(Optional.empty());
        return job;
    }
}
