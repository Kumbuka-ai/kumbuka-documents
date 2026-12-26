/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.surface;

import ai.kumbuka.documents.domain.ExportFile;

import java.util.UUID;

/**
 * The arguments of the fetch of an object of the archive of an export job
 * (REA-0001 S13), as the adapter closed their form: the scope, in its
 * grammar, the job and the object.
 *
 * @param scope the name of the scope
 * @param job   the job
 * @param file  the object of its archive
 */
public record ExportFetching(String scope, UUID job, ExportFile file) {
}
