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
 * The request of one page of the catalogue of a scope ({@code digest},
 * REA-0001 S8, A4): its size, by the rule of a listing (ADR-0049 C3, C4), and
 * the cursor of the page before. The order is fixed, by folder and slug
 * ascending; the catalogue takes no sort and no direction.
 *
 * @param size  how many documents the page holds, 1 to {@value PageRequest#MAXIMUM_SIZE}
 * @param after the cursor of the page before; empty for the first page
 */
public record DigestRequest(int size, Optional<DigestCursor> after) {

    /** Whether this is the first page, the one that names the folders. */
    public boolean first() {
        return after.isEmpty();
    }
}
