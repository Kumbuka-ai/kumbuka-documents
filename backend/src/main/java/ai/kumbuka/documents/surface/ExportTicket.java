/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.surface;

import java.util.UUID;

/**
 * What the start of an export hands its run in the background: the tenant of
 * the job, which the run binds itself, the job, whose row the run reads for
 * everything else, the scope's identity among it, and the name of the scope
 * as the directory resolved it at the start, which the addresses of the units
 * and the manifest carry. No identity of the caller and no fact of the call
 * travels with it.
 *
 * @param tenant the tenant of the job
 * @param job    the job
 * @param scope  the name of its scope
 */
public record ExportTicket(UUID tenant, UUID job, String scope) {
}
