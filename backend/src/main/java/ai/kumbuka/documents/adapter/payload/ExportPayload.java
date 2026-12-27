/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.adapter.payload;

import ai.kumbuka.documents.domain.ExportJobView;
import ai.kumbuka.documents.surface.ExportCall;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;
import java.util.Optional;

/**
 * The answer of the start of an export, of the read of an export job and of
 * its deletion, and each job of a page of the listing, the same for all four
 * (REA-0001 S13): the job as it stands, or for a deletion as its row stood
 * just before it was deleted. A member without a value is absent (C7.2). It
 * carries no number of documents, sections or parts.
 *
 * @param path          the path of the read of the job, {@code /api/<scope>/admin/exports/<job>}
 * @param job           the job
 * @param state         {@code queued}, {@code running}, {@code done} or {@code failed}
 * @param filter        the filter as the start was sent it; absent where it was sent none
 * @param requestedBy   the subject of the start
 * @param createdAt     when it was started
 * @param startedAt     when its run began; absent while it waits
 * @param finishedAt    when it ended; absent while it waits or runs
 * @param error         {@code DEADLINE_EXCEEDED}, {@code UNEXPECTED_FAILURE}, {@code UNIT_OVERSIZE} or
 *                      {@code ARCHIVE_OVERSIZE} where it failed; absent otherwise
 * @param archiveDigest the SHA-256 of its manifest where it is done, 64 lower-case hexadecimal digits; absent
 *                      otherwise
 */
public record ExportPayload(@JsonProperty("path") String path, @JsonProperty("job") String job,
                            @JsonProperty("state") String state, @JsonProperty("filter") Optional<String> filter,
                            @JsonProperty("requested_by") String requestedBy,
                            @JsonProperty("created_at") Instant createdAt,
                            @JsonProperty("started_at") Optional<Instant> startedAt,
                            @JsonProperty("finished_at") Optional<Instant> finishedAt,
                            @JsonProperty("error") Optional<String> error,
                            @JsonProperty("archive_digest") Optional<String> archiveDigest) {

    /** The payload of {@code job} of the scope named {@code scope}. */
    public static ExportPayload of(String scope, ExportJobView job) {
        return new ExportPayload(ExportCall.path(scope, job.id()), job.id().toString(), job.state(), job.filter(),
            job.requestedBy(), job.createdAt(), job.startedAt(), job.finishedAt(), job.error(), job.archiveDigest());
    }
}
