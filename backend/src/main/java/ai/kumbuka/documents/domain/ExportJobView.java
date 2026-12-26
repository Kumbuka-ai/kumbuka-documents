/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * An export job as it stands (REA-0001 S13), read from its row: what the start
 * and the read of the job answer, and what the run of the job carries from one
 * transaction to the next instead of the entity (C1.5). It carries no number
 * of documents, sections or parts.
 *
 * @param id            the job
 * @param scopeId       the technical identity of its scope, from its row
 * @param state         {@code queued}, {@code running}, {@code done} or {@code failed}
 * @param filter        the filter as the start was sent it; empty where it was sent none
 * @param requestedBy   the subject of the start
 * @param createdAt     when it was started
 * @param startedAt     when its run began; empty while it waits
 * @param finishedAt    when it ended; empty while it waits or runs
 * @param error         the fixed error of a failed job ({@link ExportFailure}); empty otherwise
 * @param archiveDigest the SHA-256 of the manifest of a done job; empty otherwise
 */
public record ExportJobView(UUID id, UUID scopeId, String state, Optional<String> filter, String requestedBy,
                            Instant createdAt, Optional<Instant> startedAt, Optional<Instant> finishedAt,
                            Optional<String> error, Optional<String> archiveDigest) {

    /** The job as its row stands. */
    static ExportJobView of(ExportJob job) {
        return new ExportJobView(job.id(), job.scopeId(), job.state(), job.selection(), job.requestedBy(),
            job.createdAt(), job.startedAt(), job.finishedAt(), job.error(), job.archiveDigest());
    }

    /** Whether the job is overdue at {@code now} ({@link ExportJob#LIMIT}): its run is taken for gone. */
    public boolean overdue(Instant now) {
        return ExportJob.overdue(state, createdAt, startedAt, now);
    }

    /** The moment from which the job is overdue while it runs: {@link ExportJob#LIMIT} after it started. */
    public Optional<Instant> deadline() {
        return startedAt.map(started -> started.plus(ExportJob.LIMIT));
    }
}
