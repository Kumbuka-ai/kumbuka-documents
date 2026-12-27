/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.repository;

import ai.kumbuka.documents.domain.ExportJob;
import ai.kumbuka.documents.tenancy.TenantBound;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.persistence.EntityManager;
import jakarta.persistence.TypedQuery;
import jakarta.transaction.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * The export jobs in the store ({@code export_job}, V4; REA-0001 S13). The
 * access API lives here and nowhere else (C17.1), bound to the tenant and in a
 * transaction on every public method (C19.3). The runtime role holds SELECT,
 * INSERT, UPDATE and DELETE on the table (V4); the start inserts a job, the
 * read, the listing and the run read it, every change of its state is a
 * conditional statement on the state it expects, which answers whether it
 * found the row, and so is its deletion, which takes a job that is
 * {@code done} or {@code failed} alone.
 *
 * <p>Every statement binds the scope of the job besides its identity, but for
 * {@link #find(UUID)}, by which the run of a job reads its row by its identity
 * -- first, again after a failure before its archive is begun, and after the
 * executor refused it -- and learns its scope from it; the tenant of every statement is bound by the ORM and by
 * the tenant policy of the table.
 */
@ApplicationScoped
@TenantBound
public class ExportJobRepository {

    private static final String SCOPE = "scope";
    private static final String ID = "id";
    private static final String NOW = "now";
    private static final String FROM = "from";

    private final EntityManager entities;

    public ExportJobRepository(EntityManager entities) {
        this.entities = entities;
    }

    /**
     * Takes the lock of the exports of the scope {@code scopeId}, held until
     * the transaction ends, and waits while another transaction holds it: a
     * transaction-bound advisory lock of PostgreSQL over the scope, whose
     * identity names its tenant. Two starts in one scope are serialised by it:
     * the second looks for the waiting or running job of the scope only once
     * the first has committed, and finds it. The partial unique index
     * {@code uq_export_job_one_running} stays the last wall behind the lock.
     */
    @Transactional
    public void lockScope(UUID scopeId) {
        entities.createNativeQuery("SELECT 1 FROM (SELECT pg_advisory_xact_lock(hashtextextended("
                + "CAST(:lock AS text), 0))) AS held")
            .setParameter("lock", LockText.of("export", scopeId.toString()))
            .getSingleResult();
    }

    /** The job of the scope {@code scopeId} that waits or runs; empty where none does. */
    @Transactional
    public Optional<ExportJob> standing(UUID scopeId) {
        return entities.createQuery("SELECT j FROM ExportJob j WHERE j.scopeId = :scope AND j.state IN :states",
                ExportJob.class)
            .setParameter(SCOPE, scopeId).setParameter("states", List.of(ExportJob.QUEUED, ExportJob.RUNNING))
            .getResultStream().findFirst();
    }

    /** The job {@code id} of the scope {@code scopeId}; empty where the scope has none of that identity. */
    @Transactional
    public Optional<ExportJob> find(UUID scopeId, UUID id) {
        return entities.createQuery("SELECT j FROM ExportJob j WHERE j.scopeId = :scope AND j.id = :id",
                ExportJob.class)
            .setParameter(SCOPE, scopeId).setParameter(ID, id).getResultStream().findFirst();
    }

    /** The job {@code id} of the bound tenant, whatever its scope: the reads of the run of a job by its identity. */
    @Transactional
    public Optional<ExportJob> find(UUID id) {
        return entities.createQuery("SELECT j FROM ExportJob j WHERE j.id = :id", ExportJob.class)
            .setParameter(ID, id).getResultStream().findFirst();
    }

    /**
     * At most {@code limit} jobs of the scope {@code scopeId}, the newest
     * first: by {@code created_at} descending, and by {@code id} descending
     * where two share it, after the job created at {@code createdAt} with the
     * identity {@code id} in that order where {@code after} names one -- a
     * keyset over both, with no offset, so that no job is handed out twice
     * and none is skipped while the caller pages.
     */
    @Transactional
    public List<ExportJob> page(UUID scopeId, Optional<Keyset> after, int limit) {
        String keyset = after.isPresent()
            ? " AND (j.createdAt < :at OR (j.createdAt = :at AND j.id < :id))" : "";
        TypedQuery<ExportJob> query = entities.createQuery("SELECT j FROM ExportJob j WHERE j.scopeId = :scope" + keyset
                + " ORDER BY j.createdAt DESC, j.id DESC", ExportJob.class)
            .setParameter(SCOPE, scopeId).setMaxResults(limit);
        after.ifPresent(last -> query.setParameter("at", last.createdAt()).setParameter(ID, last.id()));
        return query.getResultList();
    }

    /** Stores a new job. */
    @Transactional
    public ExportJob insert(ExportJob job) {
        entities.persist(job);
        entities.flush();
        return job;
    }

    /**
     * Moves the job {@code id} of the scope {@code scopeId} from {@code queued}
     * to {@code running}, started at {@code now}; whether it found the job
     * waiting.
     */
    @Transactional
    public boolean begin(UUID scopeId, UUID id, Instant now) {
        return changed(entities.createQuery("UPDATE ExportJob j SET j.state = :to, j.startedAt = :now"
                + " WHERE j.scopeId = :scope AND j.id = :id AND j.state = :from")
            .setParameter("to", ExportJob.RUNNING).setParameter(NOW, now).setParameter(SCOPE, scopeId)
            .setParameter(ID, id).setParameter(FROM, ExportJob.QUEUED).executeUpdate());
    }

    /**
     * Moves the job {@code id} of the scope {@code scopeId} from
     * {@code running} to {@code done}, finished at {@code now}, with the
     * digest of its manifest; whether it found the job running.
     */
    @Transactional
    public boolean finish(UUID scopeId, UUID id, String archiveDigest, Instant now) {
        return changed(entities.createQuery("UPDATE ExportJob j SET j.state = :to, j.finishedAt = :now,"
                + " j.archiveDigest = :digest WHERE j.scopeId = :scope AND j.id = :id AND j.state = :from")
            .setParameter("to", ExportJob.DONE).setParameter(NOW, now).setParameter("digest", archiveDigest)
            .setParameter(SCOPE, scopeId).setParameter(ID, id).setParameter(FROM, ExportJob.RUNNING)
            .executeUpdate());
    }

    /**
     * Moves the job {@code id} of the scope {@code scopeId} from {@code from},
     * {@code queued} or {@code running}, to {@code failed}, finished at
     * {@code now}, with {@code error}; whether it found the job in
     * {@code from}. A job that fails while it waits is started at the same
     * moment, since the row holds that a job that no longer waits has started
     * ({@code ck_export_job_started}, {@code ck_export_job_time_order}).
     */
    @Transactional
    public boolean fail(UUID scopeId, UUID id, String from, String error, Instant now) {
        String started = ExportJob.QUEUED.equals(from) ? " j.startedAt = :now," : "";
        return changed(entities.createQuery("UPDATE ExportJob j SET j.state = :to," + started
                + " j.finishedAt = :now, j.error = :error WHERE j.scopeId = :scope AND j.id = :id"
                + " AND j.state = :from")
            .setParameter("to", ExportJob.FAILED).setParameter(NOW, now).setParameter("error", error)
            .setParameter(SCOPE, scopeId).setParameter(ID, id).setParameter(FROM, from).executeUpdate());
    }

    /**
     * Deletes the row of the job {@code id} of the scope {@code scopeId}
     * where it stands {@code done} or {@code failed}; whether it found it so.
     * A job that waits or runs is never deleted here.
     */
    @Transactional
    public boolean delete(UUID scopeId, UUID id) {
        return changed(entities.createQuery("DELETE FROM ExportJob j WHERE j.scopeId = :scope AND j.id = :id"
                + " AND j.state IN :states")
            .setParameter(SCOPE, scopeId).setParameter(ID, id)
            .setParameter("states", List.of(ExportJob.DONE, ExportJob.FAILED)).executeUpdate());
    }

    /**
     * Where a page of jobs goes on: after the job created at
     * {@code createdAt} with the identity {@code id}.
     *
     * @param createdAt when that job was started, as its row keeps it
     * @param id        its identity
     */
    public record Keyset(Instant createdAt, UUID id) {
    }

    /**
     * Whether a conditional statement changed the row; the persistence
     * context forgets what it read before, so that a read after it in the
     * same transaction reads the row as it now stands.
     */
    private boolean changed(int rows) {
        entities.clear();
        return rows == 1;
    }
}
