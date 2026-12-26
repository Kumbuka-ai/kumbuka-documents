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
 * The arguments of the read of an export job and of its deletion (REA-0001
 * S13), as the adapter closed their form: the scope, in its grammar, and the
 * job.
 *
 * @param scope the name of the scope
 * @param job   the job
 */
public record ExportReading(String scope, UUID job) {
}
