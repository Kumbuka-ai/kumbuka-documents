/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import java.util.Comparator;

/**
 * The key of an edge of an answer of {@code include=refs}, by which its lines
 * are ordered and told apart (REA-0001 S8): the direction, every outgoing
 * edge first; then the source, by its path in the scope, the target and the
 * origin, each compared by the code points of its text, which is the order of
 * the bytes of UTF-8 (collation C). The scope of every source is the scope of
 * the object read, so the order of the paths is the order of the complete
 * source addresses.
 *
 * @param direction {@link EdgeLine#OUTGOING} or {@link EdgeLine#INCOMING}
 * @param source    the path of the source in the scope, {@code <folder>/<document>[/<section>]}
 * @param target    the target address as written
 * @param origin    the origin
 */
public record EdgeKey(String direction, String source, String target, String origin) implements Comparable<EdgeKey> {

    private static final Comparator<String> BY_CODE_POINTS = (left, right) -> {
        int at = 0;
        while (at < left.length() && at < right.length()) {
            int one = left.codePointAt(at);
            int other = right.codePointAt(at);
            if (one != other) {
                return Integer.compare(one, other);
            }
            at += Character.charCount(one);
        }
        return Integer.compare(left.length() - at, right.length() - at);
    };

    private static final Comparator<EdgeKey> ORDER = Comparator.comparingInt(EdgeKey::rank)
        .thenComparing(EdgeKey::source, BY_CODE_POINTS)
        .thenComparing(EdgeKey::target, BY_CODE_POINTS)
        .thenComparing(EdgeKey::origin, BY_CODE_POINTS);

    @Override
    public int compareTo(EdgeKey other) {
        return ORDER.compare(this, other);
    }

    private int rank() {
        return EdgeLine.OUTGOING.equals(direction) ? 0 : 1;
    }
}
