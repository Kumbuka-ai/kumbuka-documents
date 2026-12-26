/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.surface;

import ai.kumbuka.documents.domain.ExportCursor;

import java.util.Optional;

/**
 * The arguments of the listing of the export jobs of a scope (REA-0001 S13),
 * as the adapter closed their form: the scope, in its grammar, the page size
 * and the cursor of the page before.
 *
 * @param scope the name of the scope
 * @param size  how many jobs the page holds at most
 * @param after the cursor of the page before; empty for the first page
 */
public record ExportPaging(String scope, int size, Optional<ExportCursor> after) {
}
