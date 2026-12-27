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
import ai.kumbuka.documents.tenancy.TenantContext;
import jakarta.annotation.PreDestroy;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.context.ManagedExecutor;
import org.eclipse.microprofile.context.ThreadContext;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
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
 * built for the runs alone ({@link #executor}): at most
 * {@value #RUNNING_MAXIMUM} runs at a time per instance and at most
 * {@value #QUEUED_MAXIMUM} waiting in its queue, {@code queued} in their rows;
 * a job beyond that is refused by the executor, and {@link #handOver} fails it
 * with {@code UNEXPECTED_FAILURE}. No context of the request that hands a job
 * over is propagated: every context the service registers is cleared on the
 * thread of a run, the request's context of CDI and its transaction among
 * them. It is shut down with the application; a job whose run it ends that
 * way stays {@code queued} or {@code running} as it was and becomes overdue
 * ({@link ExportJob#LIMIT}), so that a
 * restart holds the scope for an hour at most. Nothing takes waiting or
 * running jobs over at the start of the service, since another instance may
 * be running them.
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
 * request to the attachment store: the job is read; a job no longer
 * {@code queued} is left as it is; a job that waited {@link ExportJob#LIMIT}
 * or longer is failed with {@code DEADLINE_EXCEEDED}; else it is moved to
 * {@code running}. Then the bucket of the scope is laid down where it is
 * absent, the selection is read page by page ({@link ExportRun#page}), every
 * document of a page read as one unit in one transaction
 * ({@link ExportRun#unit}) and written, piece by piece while it is read, into
 * the local temporary file of the open part of the archive
 * ({@link ExportArchive}) -- the one place where a transaction spans the
 * writing of a file, and never a request to the store. A part that is closed
 * is stored as {@code export/<job>/part-<n>.zip}, and its file deleted. After
 * the last page the open part is closed and stored, the manifest written into
 * a file of its own and stored last, {@code export/<job>/manifest.json}. Only
 * then is the job moved to {@code done}, with the SHA-256 of the manifest as
 * {@code archive_digest}.
 *
 * <p><strong>The deadline.</strong> Before every page, before every document,
 * between two pages of the sections of a document, before every request to
 * the store that writes the archive, before the file of the manifest is
 * created and before every line of the directory is copied into it, and after
 * the manifest is stored, before the job is moved to {@code done}, the run
 * reads its clock: once {@link ExportJob#LIMIT} has passed since the job
 * started, it ends itself as {@code failed} with {@code DEADLINE_EXCEEDED}, a
 * manifest begun deleted and not sent. Every request that lays down the
 * bucket or writes the archive is bounded as a whole -- its connection, the
 * transfer of its bytes and every retry -- by the time left until the
 * deadline; a request cut off at it ends the run with {@code DEADLINE_EXCEEDED}
 * as well, and a time left below one millisecond counts as passed, no request
 * sent ({@code AttachmentRepository.SHORTEST}).
 *
 * <p><strong>The bound of a unit.</strong> A unit that grows past
 * {@value #UNIT_MAXIMUM} bytes before compression, its closing bytes counted,
 * ends the run as {@code failed} with {@code UNIT_OVERSIZE}, whether it passes
 * the bound in a section or only with its end, and so does a unit whose
 * document or one of whose sections carries more than
 * {@value ExportRun#TAG_MAXIMUM} tags ({@link ExportRun.UnitOutcome#OVERSIZE});
 * the unit is recorded in no part and no directory, and that is no failure
 * nobody foresaw and is not logged.
 *
 * <p><strong>The bound of the directory.</strong> A part whose line would take
 * the directory of the stored parts past {@value ExportArchive#DIRECTORY_MAXIMUM}
 * bytes, its line end counted, ends the run as {@code failed} with
 * {@code ARCHIVE_OVERSIZE}; the line is not written, the part just stored is
 * deleted with the other objects, and that is not logged either.
 *
 * <p><strong>A change that finds no row.</strong> Every change of the job is
 * conditional on the state it expects. Where moving it to {@code running}
 * finds it in another state, the run stops before it writes anything; where
 * moving it to {@code done} finds it in another state, the run stops and
 * deletes what it laid down in the store.
 *
 * <p><strong>A failure.</strong> A failure nobody foresaw -- the store out of
 * reach, a statement refused -- is logged once by {@link UnexpectedFailures},
 * with its reference and the class names of its causes (C8.3). Where it falls
 * before the archive is begun -- in the first read of the job, the failure of
 * an overdue waiting job or the move to {@code running} --, the job is read
 * again and failed with {@code UNEXPECTED_FAILURE} by a change on the state it
 * then stands in, {@code queued} or {@code running}. Where it falls later, or
 * the deadline passes, or a unit or the directory passes its bound, the job is
 * failed first, by a change on {@code running}, and the run then deletes every
 * object it laid down -- the parts begun, counted before the request that
 * writes each, {@code part-1.zip} to {@code part-<n>.zip}, and the manifest,
 * marked before its request --, also where that change throws or finds no
 * row. The deletion starts no new request once {@code CLEANUP} (five minutes)
 * has passed since it began, and bounds each of its requests as a whole by
 * the time left of it, one below a millisecond not sent, so that a store that
 * hangs holds no place of the executor for long; it forms the name of each
 * object only once the time is asked, and no list of them; a deletion that fails is not logged again; the job stays
 * {@code failed}, and what is left goes with the deletion of the job. The
 * {@code error} of a job is one of the four values of {@link ExportFailure},
 * never the message of an exception. Where the failing of the job itself fails, or the binding or
 * the release of the tenant, that failure is logged once by itself, and the
 * job stays as it is; it becomes overdue only where it still stands
 * {@code queued} or {@code running}, since the release of the tenant comes
 * after the run, when the job may already be {@code done} or {@code failed}.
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

    /** The most runs of export jobs waiting in the queue of an instance. */
    public static final int QUEUED_MAXIMUM = 100;

    /** The most bytes of one unit before compression: 1 GiB. */
    public static final long UNIT_MAXIMUM = 1L << 30;

    /** How long the deletion of the objects of a failed run starts new requests. */
    static final Duration CLEANUP = Duration.ofMinutes(5);

    private final ExportRun steps;
    private final TenantContext tenants;
    private final Clock clock;
    private final ExecutorService executor;
    private final Transactions transactions;
    private final Limits limits;

    @Inject
    public ExportRunner(ExportRun steps, TenantContext tenants, Clock clock) {
        this(steps, tenants, clock, executor(RUNNING_MAXIMUM, QUEUED_MAXIMUM), new Transactions(), Limits.SERVICE);
    }

    /**
     * A runner on {@code executor}, each step run by {@code transactions},
     * within {@code limits}: for the tests of the run, which set small ones.
     */
    ExportRunner(ExportRun steps, TenantContext tenants, Clock clock, ExecutorService executor,
                 Transactions transactions, Limits limits) {
        this.steps = steps;
        this.tenants = tenants;
        this.clock = clock;
        this.executor = executor;
        this.transactions = transactions;
        this.limits = limits;
    }

    /**
     * The executor of the runs: at most {@code running} at a time and at most
     * {@code queued} waiting, no context propagated, every registered one
     * cleared.
     */
    static ExecutorService executor(int running, int queued) {
        return ManagedExecutor.builder().maxAsync(running).maxQueued(queued).propagated()
            .cleared(ThreadContext.ALL_REMAINING).build();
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
     * transaction of its own, so that a job the executor did not take does not
     * stay {@code queued}; where that transaction fails itself, the failure
     * reaches the caller, which answers it as a failure nobody foresaw, and
     * the job stays {@code queued} until it is overdue.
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
        Optional<Begun> begun;
        try {
            begun = begin(ticket);
        } catch (Exception unexpected) {
            UnexpectedFailures.report(unexpected);
            failAsFound(ticket);
            return;
        }
        if (begun.isEmpty()) {
            return;
        }
        ExportJobView job = begun.get().job();
        Instant deadline = begun.get().at().plus(ExportJob.LIMIT);
        Laid laid = new Laid();
        ExportFailure failure;
        try {
            Ending ending = archived(ticket, job, begun.get().at(), deadline, laid);
            if (ending.digest().isPresent()) {
                String digest = ending.digest().get();
                if (!changed(() -> steps.finish(tenant, job, digest, now()))) {
                    remove(job, laid);
                }
                return;
            }
            failure = ending.failure().orElse(ExportFailure.UNEXPECTED_FAILURE);
        } catch (Exception unexpected) {
            UnexpectedFailures.report(unexpected);
            failure = ExportFailure.UNEXPECTED_FAILURE;
        }
        ExportFailure ended = failure;
        try {
            transactions.inOne(() -> steps.fail(tenant, job, ExportJob.RUNNING, ended, now()));
        } finally {
            remove(job, laid);
        }
    }

    /**
     * Reads the job of {@code ticket} and moves it to {@code running}; empty
     * where it is gone or no longer waits, or where it waited too long and is
     * failed with {@code DEADLINE_EXCEEDED}.
     */
    private Optional<Begun> begin(ExportTicket ticket) {
        UUID tenant = ticket.tenant();
        Optional<ExportJobView> found = transactions.inOne(() -> steps.job(tenant, ticket.job()));
        if (found.isEmpty() || !found.get().state().equals(ExportJob.QUEUED)) {
            return Optional.empty();
        }
        ExportJobView job = found.get();
        Instant at = now();
        if (job.overdue(at)) {
            transactions.inOne(() -> steps.fail(tenant, job, ExportJob.QUEUED, ExportFailure.DEADLINE_EXCEEDED, at));
            return Optional.empty();
        }
        if (!changed(() -> steps.begin(tenant, job, at))) {
            return Optional.empty();
        }
        return Optional.of(new Begun(job, at));
    }

    /**
     * Fails the job of {@code ticket} with {@code UNEXPECTED_FAILURE} after a
     * failure before its archive was begun, by a change on the state it is
     * read in now, where that is {@code queued} or {@code running}.
     */
    private void failAsFound(ExportTicket ticket) {
        UUID tenant = ticket.tenant();
        transactions.inOne(() -> steps.job(tenant, ticket.job()))
            .filter(job -> job.state().equals(ExportJob.QUEUED) || job.state().equals(ExportJob.RUNNING))
            .ifPresent(job -> transactions.inOne(() -> steps.fail(tenant, job, job.state(),
                ExportFailure.UNEXPECTED_FAILURE, now())));
    }

    /**
     * Writes the archive of {@code job} and answers the SHA-256 of its
     * manifest; else the failure that stopped it, the deadline, the bound of
     * a unit or the bound of the directory. Every object it lays down is
     * counted in {@code laid} before the request that writes it.
     */
    private Ending archived(ExportTicket ticket, ExportJobView job, Instant begun, Instant deadline,
                            Laid laid) throws IOException {
        UUID tenant = ticket.tenant();
        ExportArchive archive = new ExportArchive(limits.partBytes(), limits.partUnits(), limits.directoryBytes(),
            begun);
        try {
            if (late(deadline)) {
                return Ending.LATE;
            }
            if (!steps.bucket(job, until(deadline))) {
                return Ending.LATE;
            }
            Writing writing = new Writing(ticket, job, deadline, archive, laid);
            Optional<ExportHead> after = Optional.empty();
            boolean more = true;
            while (more) {
                if (late(deadline)) {
                    return Ending.LATE;
                }
                Optional<ExportHead> last = after;
                List<ExportHead> page = transactions.inOne(() -> steps.page(tenant, job, last));
                Optional<ExportFailure> stopped = written(writing, page);
                if (stopped.isPresent()) {
                    return Ending.failed(stopped.get());
                }
                more = page.size() == ExportRun.PAGE_SIZE;
                after = page.isEmpty() ? after : Optional.of(page.get(page.size() - 1));
            }
            Optional<ExportArchive.Part> rest = archive.finish();
            if (rest.isPresent()) {
                Optional<ExportFailure> unstored = stored(writing, rest.get());
                if (unstored.isPresent()) {
                    return Ending.failed(unstored.get());
                }
            }
            return manifested(writing);
        } finally {
            archive.discard();
        }
    }

    /**
     * Writes the manifest of the archive of {@code writing} and stores it
     * last, its file deleted in every exit, the deadline asked before the
     * file, before every line, before the request and after it; answers the
     * SHA-256 of the manifest, or the deadline.
     */
    private Ending manifested(Writing writing) throws IOException {
        ExportJobView job = writing.job();
        Instant deadline = writing.deadline();
        Optional<ExportArchive.Manifest> written = writing.archive().manifest(new ExportArchive.ManifestHead(
            writing.ticket().scope(), job.id(), job.filter(), steps.trashIncluded(job), job.createdAt(), now()),
            () -> late(deadline));
        if (written.isEmpty()) {
            return Ending.LATE;
        }
        ExportArchive.Manifest manifest = written.get();
        try {
            if (late(deadline)) {
                return Ending.LATE;
            }
            writing.laid().manifest = true;
            if (!laidDown(steps.put(job, ExportArchive.MANIFEST_NAME, manifest.file(), manifest.sha256(),
                    ExportRun.JSON, until(deadline)))) {
                return Ending.LATE;
            }
        } finally {
            Files.deleteIfExists(manifest.file());
        }
        return late(deadline) ? Ending.LATE : Ending.done(manifest.sha256());
    }

    /**
     * Writes the unit of every document of {@code page} that still stands into
     * the archive of {@code writing}, each read in a transaction of its own,
     * and stores every part that closes; answers what stopped it, the
     * deadline, the bound of a unit or the bound of the directory, and
     * nothing where it wrote them all.
     */
    private Optional<ExportFailure> written(Writing writing, List<ExportHead> page) throws IOException {
        for (ExportHead head : page) {
            if (late(writing.deadline())) {
                return Optional.of(ExportFailure.DEADLINE_EXCEEDED);
            }
            CanonicalUnit unit = writing.archive().unit(limits.unitBytes(), () -> late(writing.deadline()));
            Optional<ExportFailure> stopped = ended(writing, unit, unit(writing, head, unit));
            if (stopped.isPresent()) {
                return stopped;
            }
        }
        return Optional.empty();
    }

    /**
     * What a unit read into {@code unit} with {@code outcome} stops: the bound
     * of a unit, the deadline, or, for a unit written in full that closes a
     * part, what stopped the storing of that part; nothing where the run goes
     * on.
     */
    private Optional<ExportFailure> ended(Writing writing, CanonicalUnit unit, ExportRun.UnitOutcome outcome)
            throws IOException {
        return switch (outcome) {
            case OVERSIZE -> Optional.of(ExportFailure.UNIT_OVERSIZE);
            case STOPPED -> Optional.of(unit.oversize() ? ExportFailure.UNIT_OVERSIZE
                : ExportFailure.DEADLINE_EXCEEDED);
            case GONE -> Optional.empty();
            case WRITTEN -> {
                Optional<ExportArchive.Part> closed = writing.archive().written(unit);
                yield closed.isPresent() ? stored(writing, closed.get()) : Optional.empty();
            }
        };
    }

    /** Reads the unit of {@code head} into {@code unit}, in a transaction of its own. */
    private ExportRun.UnitOutcome unit(Writing writing, ExportHead head, CanonicalUnit unit) throws IOException {
        UUID tenant = writing.ticket().tenant();
        String prefix = AddressParser.prefix(writing.ticket().scope());
        try {
            return transactions.inOne(() -> {
                try {
                    return steps.unit(tenant, writing.job(), head, prefix, unit);
                } catch (IOException unwritten) {
                    throw new UncheckedIOException(unwritten);
                }
            });
        } catch (UncheckedIOException unwritten) {
            throw unwritten.getCause();
        }
    }

    /**
     * Stores the closed part {@code part}, where the deadline has not passed,
     * counted among the objects laid down before the request, the request cut
     * off at the deadline, records it in the directory of the archive, and
     * deletes its file in every exit; answers what stopped it, the deadline
     * or the bound of the directory, and nothing where it stored and recorded
     * it.
     */
    private Optional<ExportFailure> stored(Writing writing, ExportArchive.Part part) throws IOException {
        try {
            if (late(writing.deadline())) {
                return Optional.of(ExportFailure.DEADLINE_EXCEEDED);
            }
            writing.laid().parts++;
            if (!part.name().equals(ExportArchive.partName(writing.laid().parts))) {
                throw new IllegalStateException("the parts of an archive are stored in the order of their numbers");
            }
            if (!laidDown(steps.put(writing.job(), part.name(), part.file(), part.sha256(), ExportRun.ZIP,
                    until(writing.deadline())))) {
                return Optional.of(ExportFailure.DEADLINE_EXCEEDED);
            }
            if (!writing.archive().recorded(part)) {
                return Optional.of(ExportFailure.ARCHIVE_OVERSIZE);
            }
            return Optional.empty();
        } finally {
            Files.deleteIfExists(part.file());
        }
    }

    /**
     * Whether a conditional change of the job, run in a transaction of its
     * own, found the job in the state it expects.
     */
    private boolean changed(Supplier<Boolean> change) {
        return Boolean.TRUE.equals(transactions.inOne(change));
    }

    /**
     * Whether the store wrote an object of the archive: false where its
     * request was cut off at the deadline. No object stands at the key of the
     * archive of a job before its run writes it, so one that does is a failure
     * nobody foresaw.
     */
    private static boolean laidDown(ExportRun.Stored stored) {
        if (stored == ExportRun.Stored.STANDING) {
            throw new IllegalStateException("an object stood at a key of the archive before the run wrote it");
        }
        return stored == ExportRun.Stored.WRITTEN;
    }

    /**
     * Deletes the objects {@code laid} of the archive of {@code job} --
     * {@code part-1.zip} to {@code part-<n>.zip}, then the manifest --, as far
     * as the store lets it, each name formed only once the time for the
     * deletion is asked and has not passed, each request cut off where it
     * passes; starts no new request once it has passed, and forms no list of
     * names.
     */
    void remove(ExportJobView job, Laid laid) {
        Instant until = exact().plus(limits.cleanup());
        if (!removeParts(job, 1, laid.parts, until)) {
            return;
        }
        if (laid.manifest && exact().isBefore(until)) {
            delete(job, ExportArchive.MANIFEST_NAME, until);
        }
    }

    /**
     * Deletes the parts {@code part-<first>.zip} to {@code part-<last>.zip} of
     * the archive of {@code job}, each request cut off at {@code until};
     * answers whether the time was left for every one of them. The loop asks
     * before it counts on, so that it ends at {@code last} without overflow,
     * {@link Integer#MAX_VALUE} among them.
     */
    boolean removeParts(ExportJobView job, int first, int last, Instant until) {
        if (first > last) {
            return true;
        }
        for (int number = first; ; number++) {
            if (!exact().isBefore(until)) {
                return false;
            }
            delete(job, ExportArchive.partName(number), until);
            if (number == last) {
                return true;
            }
        }
    }

    /**
     * Deletes the object {@code name} of the archive of {@code job}, its
     * request cut off at {@code until}; a deletion that fails is no reason to
     * stop.
     */
    private void delete(ExportJobView job, String name, Instant until) {
        try {
            steps.delete(job, name, until(until));
        } catch (Exception left) {
            // Logged no second time: the failure of the run was logged, and what is left goes with the job.
        }
    }

    /** Whether the deadline of the run has passed, asked of the clock at its full precision. */
    private boolean late(Instant deadline) {
        return !exact().isBefore(deadline);
    }

    /**
     * The time left until {@code end}, measured from the clock at its full
     * precision, so that a rest below a microsecond is not rounded up into
     * the bound of a request; not positive once it has passed.
     */
    private Duration until(Instant end) {
        return Duration.between(exact(), end);
    }

    /**
     * The time of the clock cut to microseconds, as the database keeps it:
     * for what is written into a row or compared with a stored time -- the
     * begin, the end and the failure of a job, whether it is overdue -- and
     * for the times of the manifest, whose form stays as it is.
     */
    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }

    /** The time of the clock at its full precision: for the deadline of the run and the bounds of its requests. */
    private Instant exact() {
        return clock.instant();
    }

    /**
     * The bounds of a run.
     *
     * @param partBytes the bytes of units at which a part closes
     * @param partUnits the units at which a part closes
     * @param unitBytes      the most bytes of one unit
     * @param directoryBytes the most bytes of the directory of the stored parts
     * @param cleanup        how long the deletion of the objects of a failed run starts new requests
     */
    record Limits(long partBytes, int partUnits, long unitBytes, long directoryBytes, Duration cleanup) {

        /** The bounds of the service. */
        static final Limits SERVICE = new Limits(ExportArchive.PART_MAXIMUM, ExportArchive.PART_UNITS, UNIT_MAXIMUM,
            ExportArchive.DIRECTORY_MAXIMUM, CLEANUP);
    }

    /**
     * What a run laid down, each counted before the request that writes it:
     * the parts begun, numbered from 1, and whether the manifest was.
     */
    static final class Laid {

        private int parts;
        private boolean manifest;

        /** Nothing laid down yet. */
        Laid() {
        }

        /** {@code parts} parts begun, and the manifest where {@code manifest}: for the tests of the deletion. */
        Laid(int parts, boolean manifest) {
            this.parts = parts;
            this.manifest = manifest;
        }
    }

    /** A job the run moved to {@code running}, and when. */
    private record Begun(ExportJobView job, Instant at) {
    }

    /**
     * How the writing of an archive ended: the SHA-256 of its manifest, or
     * the failure that stopped it.
     */
    private record Ending(Optional<String> digest, Optional<ExportFailure> failure) {

        static final Ending LATE = failed(ExportFailure.DEADLINE_EXCEEDED);

        static Ending done(String digest) {
            return new Ending(Optional.of(digest), Optional.empty());
        }

        static Ending failed(ExportFailure failure) {
            return new Ending(Optional.empty(), Optional.of(failure));
        }
    }

    /** What a run writes the archive with: its ticket and job, its deadline, the archive, the objects laid down. */
    private record Writing(ExportTicket ticket, ExportJobView job, Instant deadline, ExportArchive archive,
                           Laid laid) {
    }
}
