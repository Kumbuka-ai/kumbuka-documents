/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The sums over every section of a document, as one aggregate of the store
 * computes them (the concept of sections, section 6): the outline of a read
 * with {@code include=outline} and the member {@code totals} of a document a
 * query shows carry them in one form ({@link #fields}).
 *
 * @param sectionCount how many sections the document holds
 * @param size         the sum of the sizes of their bodies, in bytes of UTF-8
 */
public record OutlineTotals(long sectionCount, long size) {

    /** The bytes of UTF-8 one token is estimated at: the estimate is the size divided by it, rounded up. */
    static final long BYTES_PER_TOKEN = 4;

    /** The sums of a document without a section. */
    static final OutlineTotals NONE = new OutlineTotals(0, 0);

    /** The estimated count of tokens of every body: the size divided by four, rounded up; an estimate, not a count. */
    long tokensEstimated() {
        return estimate(size);
    }

    /**
     * The estimated count of tokens of {@code size} bytes of UTF-8: the size
     * divided by {@value #BYTES_PER_TOKEN}, rounded up; an estimate, not a
     * count. The one rule of the sums of a document and of the estimate of a
     * section a query shows.
     */
    static long estimate(long size) {
        return (size + BYTES_PER_TOKEN - 1) / BYTES_PER_TOKEN;
    }

    /** The sums as an answer shows them: {@code section_count}, {@code size} and {@code tokens_estimated}. */
    Map<String, Object> fields() {
        Map<String, Object> sums = new LinkedHashMap<>();
        sums.put("section_count", sectionCount);
        sums.put("size", size);
        sums.put("tokens_estimated", tokensEstimated());
        return sums;
    }
}
