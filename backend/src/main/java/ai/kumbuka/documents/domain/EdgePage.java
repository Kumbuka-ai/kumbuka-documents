/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import java.util.List;
import java.util.Optional;

/**
 * One page of the edges of a document or of a section ({@code include=refs},
 * REA-0001 S8): the object read, at most {@link #MAXIMUM_EDGES} edges in their
 * order, how many follow after the page, and the cursor of the next page where
 * any follow.
 *
 * @param document   the document read, or the document of the section read
 * @param section    the section read; empty where the document was read
 * @param edges      the edges of the page, in their order
 * @param remaining  how many edges follow after the page
 * @param nextCursor the cursor of the next page; empty where none follows
 */
public record EdgePage(DocumentView document, Optional<SectionView> section, List<EdgeLine> edges, long remaining,
                       Optional<String> nextCursor) {

    /** The most edges a page holds (the bound of a listing page in REA-0001 A4; provisional until measured). */
    public static final int MAXIMUM_EDGES = 200;

    public EdgePage {
        edges = List.copyOf(edges);
    }
}
