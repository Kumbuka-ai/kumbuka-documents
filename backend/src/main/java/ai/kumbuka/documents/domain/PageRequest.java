/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import java.util.Optional;

/**
 * The request of one page of a listing (ADR-0049, C9.1).
 *
 * @param size       how many objects the page holds, 1 to {@value #MAXIMUM_SIZE}
 * @param sort       the key the listing sorts by
 * @param descending whether the listing runs from the last to the first
 * @param after      the cursor of the page before; empty for the first page
 */
public record PageRequest(int size, SortKey sort, boolean descending, Optional<PageCursor> after) {

    /** The size of a page where the caller names none. */
    public static final int DEFAULT_SIZE = 50;

    /** The largest page. */
    public static final int MAXIMUM_SIZE = 200;

    /** The direction of a listing from the first to the last, as spelled. */
    public static final String DIRECTION_ASCENDING = "asc";

    /** The direction of a listing from the last to the first, as spelled. */
    public static final String DIRECTION_DESCENDING = "desc";
}
