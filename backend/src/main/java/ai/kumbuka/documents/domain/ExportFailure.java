/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

/**
 * Why an export job failed: one of four fixed values, stored in
 * {@code export_job.error} as the name of the constant and answered so. No
 * message of an exception and no value a caller sent is ever stored there.
 */
public enum ExportFailure {

    /** The job was still waiting, or still running, {@link ExportJob#LIMIT} after it was created or started. */
    DEADLINE_EXCEEDED,

    /** The run failed in a way nobody foresaw; the failure is logged once under a reference. */
    UNEXPECTED_FAILURE,

    /**
     * One unit grew past its bound before compression, 1 GiB in the service,
     * or its document or one of its sections carries more than
     * {@value ExportRun#TAG_MAXIMUM} tags: such a document is not exported,
     * and nothing is logged.
     */
    UNIT_OVERSIZE,

    /**
     * The directory of the stored parts would grow past its bound, 256 MiB in
     * the service, with the next part: the archive is not finished, and
     * nothing is logged.
     */
    ARCHIVE_OVERSIZE
}
