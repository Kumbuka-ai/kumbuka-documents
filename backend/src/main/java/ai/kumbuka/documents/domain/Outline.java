/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * One page of the outline or of the full document of a document (REA-0001
 * S8, the concept of sections, section 6): the document's own fields as a read
 * with {@code include=meta} answers them, the rows of this page in the order
 * of the outline, the sums over every section of the document, how many
 * sections follow this page, and the cursor of the next page where any
 * follows. It is the answer about one object, not a page of a listing.
 *
 * @param document   the document, as it stands
 * @param sections   the rows of this page, each with its body where the view carries bodies
 * @param totals     the sums over every section of the document
 * @param remaining  how many sections follow this page; 0 on the last
 * @param nextCursor the cursor of the next page; empty on the last page
 */
public record Outline(DocumentView document, List<Map<String, Object>> sections, OutlineTotals totals,
                      long remaining, Optional<String> nextCursor) {

    public Outline {
        sections = List.copyOf(sections);
    }

    /** The content of {@code fields}, in its order; a member without a value is absent (C7.2). */
    public Map<String, Object> fields() {
        Map<String, Object> fields = new LinkedHashMap<>(document.fields());
        fields.put("sections", sections);
        Map<String, Object> sums = new LinkedHashMap<>();
        sums.put("section_count", totals.sectionCount());
        sums.put("size", totals.size());
        sums.put("tokens_estimated", totals.tokensEstimated());
        fields.put("totals", sums);
        fields.put("remaining", remaining);
        nextCursor.ifPresent(cursor -> fields.put("next_cursor", cursor));
        return fields;
    }
}
