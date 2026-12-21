/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

/**
 * The sums over every section of a document, as one aggregate of the store
 * computes them (the concept of sections, section 6).
 *
 * @param sectionCount how many sections the document holds
 * @param size         the sum of the sizes of their bodies, in bytes of UTF-8
 */
public record OutlineTotals(long sectionCount, long size) {

    /** The bytes of UTF-8 one token is estimated at: the estimate is the size divided by it, rounded up. */
    static final long BYTES_PER_TOKEN = 4;

    /** The estimated count of tokens of every body: the size divided by four, rounded up; an estimate, not a count. */
    long tokensEstimated() {
        return (size + BYTES_PER_TOKEN - 1) / BYTES_PER_TOKEN;
    }
}
