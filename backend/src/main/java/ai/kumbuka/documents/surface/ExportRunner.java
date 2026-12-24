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
import ai.kumbuka.documents.domain.ExportJob;
import ai.kumbuka.documents.domain.ExportJobView;
import ai.kumbuka.documents.domain.ExportRun;
import ai.kumbuka.documents.domain.ExportUnit;
import ai.kumbuka.documents.tenancy.TenantContext;
import jakarta.annotation.PreDestroy;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.context.ManagedExecutor;
import org.eclipse.microprofile.context.ThreadContext;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Supplier;

/**
 * The run of export jobs in the background (REA-0001 S13): no work of a
 * request, and no scheduler. The start hands a job over once its transaction
 * has committed ({@link #handOver}); the run then writes the archive of the job
 * into the bucket of its scope and ends the job.
 *
 * <p><strong>The executor</strong> is a {@link ManagedExecutor} of
 * MicroProfile Context Propagation, which the service reaches without a
 * dependency of its own (SmallRye Context Propagation, which Quarkus brings),
 * built for the runs alone: at most {@value #RUNNING_MAXIMUM} runs at a time
 * per instance, every further job waiting in its queue, {@code queued} in its
 * row, and no context of the request that hands a job over propagated: every
 * context the service registers is cleared on the thread of a run, the
 * request's context of CDI and its transaction among them. It is shut down with the
 * application; a job whose run it ends that way stays as it was and becomes
 * overdue ({@link ExportJob#LIMIT}), so that a restart holds the scope for an
 * hour at most. Nothing takes waiting or running jobs over at the start of the
 * service, since another instance may be running them.
 *
 * <p><strong>The tenant.</strong> The run carries no identity and no fact of
 * the call that started the job. It binds the tenant of the job explicitly
 * ({@link TenantContext#bind}) and releases it in every exit, the binding
 * closed and the thread cleared of every binding; the scope of the job comes
 * from the row of the job. Every step of {@link ExportRun} that reads or
 * writes a table fails loudly where the tenant bound on the thread is not the
 * tenant of the job.
 *
 * <p><strong>The steps</strong>, each read or change of the store a
 * transaction of its own ({@link Transactions}), and no transaction across a
 * request to the attachment store or the writing of a file: the job is read;
 * a job no longer {@code queued} is left as it is; a job that waited
 * {@link ExportJob#LIMIT} or longer is failed with {@code DEADLINE_EXCEEDED};
 * else it is moved to {@code running}. Then the bucket of the scope is laid
 * down where it is absent, the selection is read page by page
 * ({@link ExportRun#page}), every document of a page read as one unit in one
 * transaction ({@link ExportRun#unit}) and written into the open part of the
 * archive ({@link ExportArchive}); a part that is closed is stored as
 * {@code export/<job>/part-<n>.zip}, and its file deleted. After the last page
 * the open part is closed and stored, and the manifest last,
 * {@code export/<job>/manifest.json}. Only then is the job moved to
 * {@code done}, with the SHA-256 of the manifest as {@code archive_digest}.
 *
 * <p><strong>The deadline.</strong> Before every page and before every request
 * to the store that writes the archive, the run reads its clock: once
 * {@link ExportJob#LIMIT} has passed since the job started, it ends itself as
 * {@code failed} with {@code DEADLINE_EXCEEDED}.
 *
 * <p><strong>A change that finds no row.</strong> Every change of the job is
 * conditional on the state it expects. Where moving it to {@code running}
 * finds it in another state, the run stops before it writes anything; where
 * moving it to {@code done} finds it in another state, the run stops and
 * deletes what it laid down in the store.
 *
 * <p><strong>A failure.</strong> A failure nobody foresaw -- the store out of
 * reach, a statement refused -- is logged once by
 * {@link UnexpectedFailures}, with its reference and the class names of its
 * causes (C8.3); the run then deletes every object it laid down, as far as it
 * can, and fails the job with {@code UNEXPECTED_FAILURE}. A deletion that
 * fails is not logged again; the job stays {@code failed}, and what is left
 * goes with the deletion of the job. The {@code error} of a job is one of the
 * two values of {@link ExportFailure}, never the message of an exception. A
 * failure of that last step, or of the binding of the tenant, is logged once
 * by itself, and the job is left as it is.
 *
 * <p>The catch of every failure here is the outermost edge of the run, as
 * {@code RefusalMapper} and {@code McpAdapter} are of a request: no caller
 * waits for an answer, so the failure is logged and written into the job
 * instead of answered (the guard profile declares it).
 */
@ApplicationScoped
public class ExportRunner {

    /** The most runs of export jobs at a time per instance (REA-0001 A4, provisional). */
    public static final int RUNNING_MAXIMUM = 2;

    private final ExportRun steps;
    private final TenantContext tenants;
    private final Clock clock;
    private final ExecutorService executor;
    private final Transactions transactions;
    private final long threshold;

    @Inject
    public ExportRunner(ExportRun steps, TenantContext tenants, Clock clock) {
        this(steps, tenants, clock, ManagedExecutor.builder().maxAsync(RUNNING_MAXIMUM).maxQueued(-1)
                .propagated().cleared(ThreadContext.ALL_REMAINING).build(),
            new Transactions(), ExportArchive.PART_MAXIMUM);
    }

    /**
     * A runner on {@code executor}, each step run by {@code transactions},
     * whose parts close at {@code threshold} bytes of units: for the tests of
     * the run, which set a small threshold.
     */
    ExportRunner(ExportRun steps, TenantContext tenants, Clock clock, ExecutorService executor,
                 Transactions transactions, long threshold) {
        this.steps = steps;
        this.tenants = tenants;
        this.clock = clock;
        this.executor = executor;
        this.transactions = transactions;
        this.threshold = threshold;
    }

    @PreDestroy
    void close() {
        executor.shutdownNow();
    }

    /**
     * Hands {@code job}, which the start of {@code ticket} laid down and
     * committed, to its run, and answers it as it then stands: as laid down
     * where the executor took it; else, the refusal of the executor logged
     * once as a failure nobody foresaw, failed with
     * {@code UNEXPECTED_FAILURE} by a change on {@code queued}, in a
     * transaction of its own, so that a job the executor did not take never
     * stays {@code queued}.
     */
    public ExportJobView handOver(ExportTicket ticket, ExportJobView job) {
        try {
            executor.execute(() -> run(ticket));
            return job;
        } catch (RejectedExecutionException refused) {
            UnexpectedFailures.report(refused);
        }
        UUID tenant = ticket.tenant();
        return transactions.inOne(() -> {
            steps.fail(tenant, job, ExportJob.QUEUED, ExportFailure.UNEXPECTED_FAILURE, now());
            return steps.job(tenant, job.id()).orElse(job);
        });
    }

    /** The run of the job of {@code ticket}, with the tenant of the job bound and released in every exit. */
    void run(ExportTicket ticket) {
        try {
            AutoCloseable bound = tenants.bind(ticket.tenant());
            try {
                carry(ticket);
            } finally {
                bound.close();
            }
        } catch (Exception failure) {
            UnexpectedFailures.report(failure);
        } finally {
            tenants.clearThread();
        }
    }

    /** The steps of the run, with the tenant of the job bound. */
    private void carry(ExportTicket ticket) {
        UUID tenant = ticket.tenant();
        Optional<ExportJobView> found = transactions.inOne(() -> steps.job(tenant, ticket.job()));
        if (found.isEmpty() || !found.get().state().equals(ExportJob.QUEUED)) {
            return;
        }
        ExportJobView job = found.get();
        Instant begun = now();
        if (job.overdue(begun)) {
            transactions.inOne(() -> steps.fail(tenant, job, ExportJob.QUEUED, ExportFailure.DEADLINE_EXCEEDED,
                begun));
            return;
        }
        if (!changed(() -> steps.begin(tenant, job, begun))) {
            return;
        }
        Instant deadline = begun.plus(ExportJob.LIMIT);
        List<String> laid = new ArrayList<>();
        ExportFailure failure;
        try {
            Optional<String> digest = archived(ticket, job, begun, deadline, laid);
            if (digest.isPresent()) {
                if (!changed(() -> steps.finish(tenant, job, digest.get(), now()))) {
                    remove(job, laid);
                }
                return;
            }
            failure = ExportFailure.DEADLINE_EXCEEDED;
        } catch (Exception unexpected) {
            UnexpectedFailures.report(unexpected);
            failure = ExportFailure.UNEXPECTED_FAILURE;
        }
        remove(job, laid);
        ExportFailure ended = failure;
        transactions.inOne(() -> steps.fail(tenant, job, ExportJob.RUNNING, ended, now()));
    }

    /**
     * Writes the archive of {@code job} and answers the SHA-256 of its
     * manifest; empty where the deadline passed first. Every object it lays
     * down is named in {@code laid}, in the order it was laid down.
     */
    private Optional<String> archived(ExportTicket ticket, ExportJobView job, Instant begun, Instant deadline,
                                      List<String> laid) throws IOException {
        UUID tenant = ticket.tenant();
        ExportArchive archive = new ExportArchive(threshold, begun);
        List<ExportArchive.Part> parts = new ArrayList<>();
        try {
            if (late(deadline)) {
                return Optional.empty();
            }
            steps.bucket(job);
            Optional<ExportHead> after = Optional.empty();
            boolean more = true;
            while (more) {
                if (late(deadline)) {
                    return Optional.empty();
                }
                Optional<ExportHead> last = after;
                List<ExportHead> page = transactions.inOne(() -> steps.page(tenant, job, last));
                if (!written(new Writing(ticket, job, deadline, archive, laid, parts), page)) {
                    return Optional.empty();
                }
                more = page.size() == ExportRun.PAGE_SIZE;
                after = page.isEmpty() ? after : Optional.of(page.get(page.size() - 1));
            }
            Optional<ExportArchive.Part> rest = archive.finish();
            if (rest.isPresent() && !stored(job, rest.get(), deadline, laid, parts)) {
                return Optional.empty();
            }
            byte[] manifest = ExportArchive.manifest(ticket.scope(), job.id(), job.filter(),
                steps.trashIncluded(job), job.createdAt(), now(), parts);
            if (late(deadline)) {
                return Optional.empty();
            }
            String digest = ExportArchive.sha256(manifest);
            Path file = ExportArchive.temporary(".json");
            try {
                Files.write(file, manifest);
                laidDown(steps.put(job, ExportArchive.MANIFEST_NAME, file, digest, ExportRun.JSON));
                laid.add(ExportArchive.MANIFEST_NAME);
            } finally {
                Files.deleteIfExists(file);
            }
            return Optional.of(digest);
        } finally {
            archive.discard();
        }
    }

    /**
     * Writes the unit of every document of {@code page} that still stands into
     * the archive of {@code writing}, each read in a transaction of its own,
     * and stores every part that closes; whether the deadline let it store
     * them all.
     */
    private boolean written(Writing writing, List<ExportHead> page) throws IOException {
        UUID tenant = writing.ticket().tenant();
        String prefix = AddressParser.prefix(writing.ticket().scope());
        for (ExportHead head : page) {
            Optional<ExportUnit> unit = transactions.inOne(() -> steps.unit(tenant, writing.job(), head, prefix));
            Optional<ExportArchive.Part> closed = unit.isPresent() ? writing.archive().add(unit.get())
                : Optional.empty();
            if (closed.isPresent() && !stored(writing.job(), closed.get(), writing.deadline(), writing.laid(),
                    writing.parts())) {
                return false;
            }
        }
        return true;
    }

    /**
     * Whether a conditional change of the job, run in a transaction of its
     * own, found the job in the state it expects.
     */
    private boolean changed(Supplier<Boolean> change) {
        return Boolean.TRUE.equals(transactions.inOne(change));
    }

    /**
     * What a run writes the archive with: its ticket and job, its deadline,
     * the archive, the objects it laid down and the parts it stored.
     */
    private record Writing(ExportTicket ticket, ExportJobView job, Instant deadline, ExportArchive archive,
                           List<String> laid, List<ExportArchive.Part> parts) {
    }

    /**
     * Stores the closed part {@code part} of the archive of {@code job}, where
     * the deadline has not passed, and deletes its file in every exit;
     * whether it stored it.
     */
    private boolean stored(ExportJobView job, ExportArchive.Part part, Instant deadline, List<String> laid,
                           List<ExportArchive.Part> parts) throws IOException {
        try {
            if (late(deadline)) {
                return false;
            }
            laidDown(steps.put(job, part.name(), part.file(), part.sha256(), ExportRun.ZIP));
            laid.add(part.name());
            parts.add(part);
            return true;
        } finally {
            Files.deleteIfExists(part.file());
        }
    }

    /**
     * Holds that the store wrote an object of the archive: no object stands
     * at the key of the archive of a job before its run writes it, so one that
     * does is a failure nobody foresaw.
     */
    private static void laidDown(boolean written) {
        if (!written) {
            throw new IllegalStateException("an object stood at a key of the archive before the run wrote it");
        }
    }

    /** Deletes the objects {@code laid} of the archive of {@code job}, as far as the store lets it. */
    private void remove(ExportJobView job, List<String> laid) {
        for (String name : laid) {
            try {
                steps.delete(job, name);
            } catch (Exception left) {
                // Logged no second time: the failure of the run was logged, and what is left goes with the job.
            }
        }
    }

    /** Whether the deadline of the run has passed. */
    private boolean late(Instant deadline) {
        return !now().isBefore(deadline);
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }
}
