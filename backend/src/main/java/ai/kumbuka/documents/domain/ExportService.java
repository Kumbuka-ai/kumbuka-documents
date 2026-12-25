/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import ai.kumbuka.documents.repository.ExportJobRepository;
import ai.kumbuka.documents.repository.FilterClause;
import ai.kumbuka.documents.repository.ScopeAccessRepository;
import io.quarkus.security.PermissionsAllowed;
import jakarta.enterprise.context.ApplicationScoped;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.UUID;

/**
 * The gate of the two calls on the export of a scope (REA-0001 S9, S13): the
 * start of an export and the read of an export job, both under
 * {@code documents.scope.export}, of the class export, which the security
 * layer checks against the scope the call addresses before the body runs.
 * Both are reserved for a person acting directly: the body holds the facts
 * of the call against the one rule of the reserved path first
 * ({@link DocumentService#requireDirect}), and refuses every other caller with
 * {@code ACTOR_DELEGATED}, the read as well as the start, since its class is
 * export. A locked or a retired scope is exported: the export only reads.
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
 * then stands.
 *
 * <p>The class is not transactional: the surface runs each call in one
 * transaction, the lock, the look-up and the insert of a start among it.
 */
@ApplicationScoped
public class ExportService {

    private final ExportJobRepository jobs;
    private final ScopeAccessRepository scopes;
    private final Clock clock;

    public ExportService(ExportJobRepository jobs, ScopeAccessRepository scopes, Clock clock) {
        this.jobs = jobs;
        this.scopes = scopes;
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

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }
}
