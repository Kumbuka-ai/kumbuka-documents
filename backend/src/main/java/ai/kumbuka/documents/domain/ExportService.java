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
import ai.kumbuka.documents.repository.FilterClause;
import ai.kumbuka.documents.repository.ScopeAccessRepository;
import io.quarkus.security.PermissionsAllowed;
import jakarta.enterprise.context.ApplicationScoped;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * The gate of the five calls on the export of a scope (REA-0001 S9, S13): the
 * start of an export, the listing of the export jobs of a scope, the read of
 * one, the fetch of an object of its archive and its deletion with its
 * archive, all under {@code documents.scope.export}, of the class export,
 * which the security layer checks against the scope the call addresses before
 * the body of each method runs. All are reserved for a person acting
 * directly: the body of every method holds the facts of the call against the
 * one rule of the reserved path first ({@link DocumentService#requireDirect}),
 * and refuses every other caller with {@code ACTOR_DELEGATED}, since their
 * class is export. A locked or a retired scope is exported, listed, fetched
 * from and deleted from as any other: the export only reads, and an archive
 * is a copy, no content.
 *
 * <p><strong>The start</strong>, after the reserved path: the fields of the
 * filter are resolved as query resolves them for the target
 * {@code document} ({@link FilterClause#of}, the refusals of query, among them
 * {@code PREDICATE_UNKNOWN}), so that no job is laid down with a filter that
 * cannot be read; then the scope's exports are locked for the transaction
 * ({@link ExportJobRepository#lockScope}) and its waiting or running job is
 * looked for under the lock. A job found overdue ({@link ExportJob#LIMIT}) is
 * failed first with {@code DEADLINE_EXCEEDED}, by a change on the state it
 * was found in; any other refuses the start with {@code EXPORT_RUNNING},
 * naming that job. Where that change finds no row -- the run of the job moved
 * it from {@code queued} to {@code running} meanwhile, which the lock of the
 * scope does not hold back --, the waiting or running job is read again under
 * the lock: where one stands, the start is refused with {@code EXPORT_RUNNING}
 * naming it; where none does, the job is laid down. Only then is the new job laid down, {@code queued}, its
 * filter stored as it was sent. The partial unique index
 * {@code uq_export_job_one_running} stands behind the lock as the last wall
 * and is never the way a start is refused.
 *
 * <p><strong>The read</strong>, after the reserved path: the job of that
 * identity in the scope, {@code NOT_FOUND} where the scope has none; a job
 * found overdue is failed first, as the start fails it, and answered as it
 * then stands. The fetch and the deletion find their job the same way, by
 * the same conditional change.
 *
 * <p><strong>The listing</strong>, after the reserved path: the waiting or
 * running job of the scope is failed first where it is overdue, by the same
 * change, and no other row is changed; then one page of the jobs of the scope
 * is read by keyset over {@code created_at} and {@code id}, both descending
 * ({@link ExportJobRepository#page}), one row beyond the page asked for, which
 * decides whether a cursor follows ({@link ExportCursor}). Nothing is counted.
 *
 * <p><strong>The fetch</strong>, in two steps: {@link #fetch} reads the job,
 * an overdue one failed first; a job that then waits or runs refuses the fetch
 * with {@code EXPORT_RUNNING}, naming it, and a failed one with
 * {@code NOT_FOUND}, since it has nothing to fetch. {@link #open} then opens
 * the object in the store with one request; the answer of the store alone
 * decides whether a part of that number stands ({@code NOT_FOUND} where it
 * does not), and the manifest is neither read nor parsed for it.
 *
 * <p><strong>The deletion</strong>, in three steps, no transaction across a
 * request to the store: {@link #delete} reads the job, an overdue one failed
 * first, and refuses one that then waits or runs with {@code EXPORT_RUNNING},
 * naming it, which is never aborted; {@link #purge} deletes every object
 * under {@code export/<job>/}, listed and each key checked against that
 * prefix, within {@link #DELETION_BOUND}, and answers whether it deleted them
 * all; {@link #forget} deletes the row, conditional on a state of
 * {@code done} or {@code failed}, and answers the job, or nothing where it
 * finds no such row. Where the second step fails or runs out of its time, the
 * surface does not run the third: the row never goes before its objects, and
 * a further deletion goes on with what is left. No other key of the bucket is
 * touched.
 *
 * <p>The class is not transactional: the surface runs the read and the
 * listing in the transaction of the call, the lock, the look-up and the
 * insert of a start in a transaction of its own, each step of a fetch and a
 * deletion that reads or writes a table in a transaction of its own, and the
 * requests to the store outside any.
 */
@ApplicationScoped
public class ExportService {

    /**
     * How long the deletion of the objects of a job sends new requests, from
     * its first: five minutes, as long as the run of a job deletes what it
     * laid down after a failure.
     */
    public static final Duration DELETION_BOUND = Duration.ofMinutes(5);

    /** The bound of the request that opens an object of an archive for its fetch, until the store answers. */
    public static final Duration OPENING_BOUND = Duration.ofSeconds(30);

    private final ExportJobRepository jobs;
    private final ScopeAccessRepository scopes;
    private final AttachmentRepository objects;
    private final Clock clock;

    public ExportService(ExportJobRepository jobs, ScopeAccessRepository scopes, AttachmentRepository objects,
                         Clock clock) {
        this.jobs = jobs;
        this.scopes = scopes;
        this.objects = objects;
        this.clock = clock;
    }

    /**
     * Lays down an export job of the scope {@code scope} of identity
     * {@code scopeId}, {@code queued}, started by {@code caller}, with the
     * filter {@code selection} where the call sent one, in the order of the
     * class, and answers it as it stands.
     *
     * @param scope     the slug of the scope, as the call addresses it
     * @param scopeId   the technical identity of that scope, as the directory resolved it
     * @param caller    the acting subject, who started the job
     * @param selection the filter as sent and as the parser of query read it; empty for the whole scope
     * @param facts     the facts of the call, where they could be established
     * @throws DocumentsException {@code EXPORT_RUNNING} with the job that waits or runs in the scope
     */
    @PermissionsAllowed(value = DocumentService.PERMISSION_SCOPE_EXPORT, permission = ScopePermission.class,
        params = "scope")
    public ExportJobView start(String scope, UUID scopeId, String caller, Optional<ExportSelection> selection,
                               Optional<CallFacts> facts) {
        DocumentService.requireDirect(facts);
        selection.ifPresent(sent -> DocumentService.refuseUnresolved(FilterClause.of(sent.filter()), false));
        scopes.findAs(caller, scope).filter(found -> found.id().equals(scopeId))
            .orElseThrow(() -> new DocumentsException(DocumentsException.Reason.NOT_FOUND));
        jobs.lockScope(scopeId);
        Instant now = now();
        Optional<ExportJobView> standing = jobs.standing(scopeId).map(ExportJobView::of);
        if (standing.isPresent()) {
            ExportJobView found = standing.get();
            if (!found.overdue(now)) {
                throw DocumentsException.running(scope, found);
            }
            if (!jobs.fail(scopeId, found.id(), found.state(), ExportFailure.DEADLINE_EXCEEDED.name(), now)) {
                Optional<ExportJobView> moved = jobs.standing(scopeId).map(ExportJobView::of);
                if (moved.isPresent()) {
                    throw DocumentsException.running(scope, moved.get());
                }
            }
        }
        return ExportJobView.of(jobs.insert(new ExportJob(UUID.randomUUID(), scopeId,
            selection.map(ExportSelection::text), caller, now)));
    }

    /**
     * The export job {@code job} of the scope {@code scope} of identity
     * {@code scopeId}, as it stands, in the order of the class.
     *
     * @param scope   the slug of the scope, as the call addresses it
     * @param scopeId the technical identity of that scope, as the directory resolved it
     * @param job     the identity of the job
     * @param facts   the facts of the call, where they could be established
     */
    @PermissionsAllowed(value = DocumentService.PERMISSION_SCOPE_EXPORT, permission = ScopePermission.class,
        params = "scope")
    public ExportJobView read(String scope, UUID scopeId, UUID job, Optional<CallFacts> facts) {
        DocumentService.requireDirect(facts);
        return settled(scopeId, job);
    }

    /**
     * One page of the export jobs of the scope {@code scope} of identity
     * {@code scopeId}, the newest first, in the order of the class: the
     * waiting or running job of the scope failed first where it is overdue.
     *
     * @param scope   the slug of the scope, as the call addresses it
     * @param scopeId the technical identity of that scope, as the directory resolved it
     * @param listing the size of the page, the cursor of the page before and the tenant the next cursor binds
     * @param facts   the facts of the call, where they could be established
     */
    @PermissionsAllowed(value = DocumentService.PERMISSION_SCOPE_EXPORT, permission = ScopePermission.class,
        params = "scope")
    public Page<ExportJobView> list(String scope, UUID scopeId, ExportListing listing, Optional<CallFacts> facts) {
        DocumentService.requireDirect(facts);
        Optional<ExportJobView> standing = jobs.standing(scopeId).map(ExportJobView::of);
        Instant now = now();
        if (standing.isPresent() && standing.get().overdue(now)) {
            ExportJobView found = standing.get();
            jobs.fail(scopeId, found.id(), found.state(), ExportFailure.DEADLINE_EXCEEDED.name(), now);
        }
        List<ExportJobView> rows = jobs.page(scopeId, listing.after()
                .map(cursor -> new ExportJobRepository.Keyset(cursor.createdAt(), cursor.job())), listing.size() + 1)
            .stream().map(ExportJobView::of).toList();
        if (rows.size() <= listing.size()) {
            return new Page<>(rows, Optional.empty());
        }
        List<ExportJobView> page = rows.subList(0, listing.size());
        ExportJobView last = page.get(page.size() - 1);
        return new Page<>(page, Optional.of(new ExportCursor(listing.tenant(), scope, last.createdAt(), last.id())
            .write()));
    }

    /**
     * The export job {@code job} of the scope {@code scope} of identity
     * {@code scopeId}, done, whose archive a fetch reads, in the order of the
     * class.
     *
     * @param scope   the slug of the scope, as the call addresses it
     * @param scopeId the technical identity of that scope, as the directory resolved it
     * @param job     the identity of the job
     * @param facts   the facts of the call, where they could be established
     * @throws DocumentsException {@code EXPORT_RUNNING} naming the job where it waits or runs,
     *                            {@code NOT_FOUND} where the scope has no such job or it failed
     */
    @PermissionsAllowed(value = DocumentService.PERMISSION_SCOPE_EXPORT, permission = ScopePermission.class,
        params = "scope")
    public ExportJobView fetch(String scope, UUID scopeId, UUID job, Optional<CallFacts> facts) {
        DocumentService.requireDirect(facts);
        ExportJobView found = ended(scope, scopeId, job);
        if (!found.state().equals(ExportJob.DONE)) {
            throw new DocumentsException(DocumentsException.Reason.NOT_FOUND);
        }
        return found;
    }

    /**
     * Opens the object {@code file} of the archive of the done job
     * {@code job}, which {@link #fetch} answered, in the bucket of the scope
     * {@code scope} of identity {@code scopeId}, with one request bounded by
     * {@link #OPENING_BOUND} until the store answers; the store alone decides whether
     * the object stands, and the manifest is not read for it.
     *
     * @param scope   the slug of the scope, as the call addresses it
     * @param scopeId the technical identity of that scope, as the directory resolved it
     * @param job     the job, as {@link #fetch} answered it
     * @param file    the object of the archive
     * @param facts   the facts of the call, where they could be established
     * @throws DocumentsException {@code NOT_FOUND} where the bucket or the object is absent
     */
    @PermissionsAllowed(value = DocumentService.PERMISSION_SCOPE_EXPORT, permission = ScopePermission.class,
        params = "scope")
    public ExportObject open(String scope, UUID scopeId, ExportJobView job, ExportFile file,
                             Optional<CallFacts> facts) {
        DocumentService.requireDirect(facts);
        AttachmentRepository.Opened opened = objects.open(AttachmentLocation.export(scopeId, job.id(), file.name()),
                OPENING_BOUND)
            .orElseThrow(() -> new DocumentsException(DocumentsException.Reason.NOT_FOUND));
        return new ExportObject(file, opened.content(), opened.size(), opened::abort);
    }

    /**
     * The first of the three steps of the deletion of the export job
     * {@code job} of the scope {@code scope} of identity {@code scopeId}, in
     * the order of the class: the job as it stands, {@code done} or
     * {@code failed}, whose objects {@link #purge} deletes next.
     *
     * @param scope   the slug of the scope, as the call addresses it
     * @param scopeId the technical identity of that scope, as the directory resolved it
     * @param job     the identity of the job
     * @param facts   the facts of the call, where they could be established
     * @throws DocumentsException {@code EXPORT_RUNNING} naming the job where it waits or runs,
     *                            {@code NOT_FOUND} where the scope has no such job
     */
    @PermissionsAllowed(value = DocumentService.PERMISSION_SCOPE_EXPORT, permission = ScopePermission.class,
        params = "scope")
    public ExportJobView delete(String scope, UUID scopeId, UUID job, Optional<CallFacts> facts) {
        DocumentService.requireDirect(facts);
        return ended(scope, scopeId, job);
    }

    /**
     * The second step of the deletion: deletes every object of the bucket of
     * the scope of identity {@code scopeId} whose key begins with
     * {@code export/<job>/}, listed page by page, each listing after the last
     * key of the one before, never derived from the manifest, so that what a
     * failed run left goes as well; an absent bucket holds nothing to delete.
     * Every key of a page is checked against that prefix before any of the
     * page is deleted: a page that names another key, and a page that names
     * none but says that more follow, are a failure of the store
     * ({@link IllegalStateException}), and nothing of that page is deleted.
     * Every request is bounded by the time left of {@link #DELETION_BOUND},
     * counted from the first, and none is sent once less than
     * {@link AttachmentRepository#SHORTEST} is left: the deletion then answers
     * {@code false}. A request that fails throws the exception of the store.
     * In either case the row of the job stays, and a further deletion goes on
     * with what is left.
     *
     * @param scope   the slug of the scope, as the call addresses it
     * @param scopeId the technical identity of that scope, as the directory resolved it
     * @param job     the job, as {@link #delete} answered it
     * @param facts   the facts of the call, where they could be established
     * @return {@code true} where every object of the job is deleted, {@code false} where the time ran out first
     */
    @PermissionsAllowed(value = DocumentService.PERMISSION_SCOPE_EXPORT, permission = ScopePermission.class,
        params = "scope")
    public boolean purge(String scope, UUID scopeId, ExportJobView job, Optional<CallFacts> facts) {
        DocumentService.requireDirect(facts);
        Instant until = clock.instant().plus(DELETION_BOUND);
        String bucket = AttachmentLocation.bucket(scopeId);
        String prefix = AttachmentLocation.exportPrefix(job.id());
        Optional<String> after = Optional.empty();
        while (true) {
            Optional<Duration> listingWithin = left(until);
            if (listingWithin.isEmpty()) {
                return false;
            }
            Optional<AttachmentRepository.Listing> listing = objects.list(bucket, prefix, after,
                listingWithin.get());
            if (listing.isEmpty()) {
                return true;
            }
            List<AttachmentRepository.Listed> listed = checked(listing.get(), prefix);
            if (!deleted(bucket, listed, until)) {
                return false;
            }
            if (!listing.get().truncated()) {
                return true;
            }
            after = Optional.of(listed.get(listed.size() - 1).key());
        }
    }

    /**
     * The keys of {@code listing}, each checked against {@code prefix}
     * before any of them is deleted.
     *
     * @throws IllegalStateException where a key lies outside the prefix, or the page names none and says more follow
     */
    private static List<AttachmentRepository.Listed> checked(AttachmentRepository.Listing listing, String prefix) {
        List<AttachmentRepository.Listed> listed = listing.objects();
        if (listed.isEmpty() && listing.truncated()) {
            throw new IllegalStateException("the store answered an empty page of a listing that goes on");
        }
        if (listed.stream().anyMatch(object -> !object.key().startsWith(prefix))) {
            throw new IllegalStateException("the store listed a key outside the prefix of the export job");
        }
        return listed;
    }

    /**
     * Deletes the objects {@code listed} of {@code bucket}, each request
     * bounded by the time left until {@code until}; {@code false} where the
     * time ran out before every one was asked.
     */
    private boolean deleted(String bucket, List<AttachmentRepository.Listed> listed, Instant until) {
        for (AttachmentRepository.Listed object : listed) {
            Optional<Duration> within = left(until);
            if (within.isEmpty()) {
                return false;
            }
            objects.delete(new AttachmentLocation(bucket, object.key()), within.get());
        }
        return true;
    }

    /**
     * The third step of the deletion: deletes the row of the job {@code job}
     * of the scope of identity {@code scopeId} by a statement conditional on
     * the scope, the identity and a state of {@code done} or {@code failed},
     * and answers the job as its row stood just before; empty where the
     * statement finds no such row.
     *
     * @param scope   the slug of the scope, as the call addresses it
     * @param scopeId the technical identity of that scope, as the directory resolved it
     * @param job     the job, as {@link #delete} answered it
     * @param facts   the facts of the call, where they could be established
     */
    @PermissionsAllowed(value = DocumentService.PERMISSION_SCOPE_EXPORT, permission = ScopePermission.class,
        params = "scope")
    public Optional<ExportJobView> forget(String scope, UUID scopeId, ExportJobView job, Optional<CallFacts> facts) {
        DocumentService.requireDirect(facts);
        Optional<ExportJobView> standing = jobs.find(scopeId, job.id()).map(ExportJobView::of);
        if (standing.isEmpty() || !jobs.delete(scopeId, job.id())) {
            return Optional.empty();
        }
        return standing;
    }

    /**
     * The job {@code job} of the scope of identity {@code scopeId} once it
     * ended: {@code NOT_FOUND} where the scope has none of that identity; an
     * overdue job failed first, as a read fails it; one that then still waits
     * or runs refused with {@code EXPORT_RUNNING}, naming it.
     */
    private ExportJobView ended(String scope, UUID scopeId, UUID job) {
        ExportJobView found = settled(scopeId, job);
        if (found.state().equals(ExportJob.QUEUED) || found.state().equals(ExportJob.RUNNING)) {
            throw DocumentsException.running(scope, found);
        }
        return found;
    }

    /**
     * The job {@code job} of the scope of identity {@code scopeId} as it
     * stands, {@code NOT_FOUND} where the scope has none of that identity; a
     * job found overdue is failed first with {@code DEADLINE_EXCEEDED}, by a
     * change on the state it was found in, and read again.
     */
    private ExportJobView settled(UUID scopeId, UUID job) {
        ExportJobView found = jobs.find(scopeId, job).map(ExportJobView::of)
            .orElseThrow(() -> new DocumentsException(DocumentsException.Reason.NOT_FOUND));
        Instant now = now();
        if (!found.overdue(now)) {
            return found;
        }
        jobs.fail(scopeId, job, found.state(), ExportFailure.DEADLINE_EXCEEDED.name(), now);
        return jobs.find(scopeId, job).map(ExportJobView::of)
            .orElseThrow(() -> new DocumentsException(DocumentsException.Reason.NOT_FOUND));
    }

    /**
     * The time left until {@code until}, at the clock's full precision; empty
     * where less than {@link AttachmentRepository#SHORTEST} is left, when no
     * request may be sent.
     */
    private Optional<Duration> left(Instant until) {
        Duration left = Duration.between(clock.instant(), until);
        return left.compareTo(AttachmentRepository.SHORTEST) < 0 ? Optional.empty() : Optional.of(left);
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }
}
