/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.surface;

import ai.kumbuka.documents.domain.ExportJobView;
import ai.kumbuka.documents.domain.ExportObject;

/**
 * What a fetch of an object of the archive of an export job answers
 * (REA-0001 S13): the done job, whose digest the answer of the manifest
 * carries, and the object, opened in the store for the adapter to stream.
 *
 * @param job    the job, done
 * @param object the object of its archive, opened
 */
public record ExportFetched(ExportJobView job, ExportObject object) {
}
