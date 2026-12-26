/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import java.util.Optional;
import java.util.UUID;

/**
 * The request of one page of the export jobs of a scope (REA-0001 S13): its
 * size, by the rule of a listing (ADR-0049 C3, C4), the cursor of the page
 * before, and the tenant the cursor of the next page binds. The order is
 * fixed, the newest job first; the listing takes no sort, no direction and no
 * filter, and counts nothing.
 *
 * @param tenant the tenant of the scope, which the cursor of the next page binds
 * @param size   how many jobs the page holds at most, 1 to {@value PageRequest#MAXIMUM_SIZE}
 * @param after  the cursor of the page before; empty for the first page
 */
public record ExportListing(UUID tenant, int size, Optional<ExportCursor> after) {
}
