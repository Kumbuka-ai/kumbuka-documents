/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import java.util.UUID;

/**
 * The export job that waits or runs in a scope, as the refusal
 * {@code EXPORT_RUNNING} of a start carries it, so that the refusal names the
 * read of that job (REA-0001 S13, A3).
 *
 * @param scope the name of the scope, as the call addressed it
 * @param job   the job
 */
public record RunningExport(String scope, UUID job) {
}
