/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import java.util.Comparator;
import java.util.Optional;

/**
 * One edge as {@code include=refs} answers it (REA-0001 S8): its direction as
 * seen from the object read, its source, its target as written, its origin,
 * its state, the current address of its target where the target is a former
 * address whose redirect the read followed, and for an edge of origin
 * {@code field} the name of its field and, where the edge comes in to the
 * object read and its field is paired, the name of the inverse, which its
 * field definition declares and which is stored nowhere at the target.
 *
 * <p>The edges of an object are ordered by {@link #ORDER}: every outgoing one
 * before every incoming one, and within each direction by source, target,
 * origin and field, each compared by the code points of its text -- the order
 * of the bytes of UTF-8, collation C. Two edges equal in direction, source,
 * target, origin and field are one line of the answer: how often a body names
 * a target is no statement of the read (REA-0001 S8, decision of the order);
 * two fields of one source that name the same target are two lines. Neither
 * the state, nor the current address, nor the inverse is part of the key.
 *
 * @param direction {@link #OUTGOING} or {@link #INCOMING}
 * @param source    the document or section the edge goes out from, by its path in the scope
 * @param target    the target address as written
 * @param origin    {@code prose} or {@code field}
 * @param state     the state: as stored where the store holds it, or as the read computed it
 * @param current   the current address of the target within the scope, where the read followed a redirect
 * @param field     the name of the field of an edge of origin {@code field}; empty for an edge of the prose
 * @param inverse   the name of the inverse of a paired field, on an incoming edge alone; empty otherwise
 */
public record EdgeLine(String direction, DocumentPath source, String target, String origin, String state,
                       Optional<DocumentPath> current, Optional<String> field, Optional<String> inverse) {

    /** The direction of an edge that goes out from the object read. */
    public static final String OUTGOING = "outgoing";

    /** The direction of an edge that comes in to the object read, or to one of its sections. */
    public static final String INCOMING = "incoming";

    /** The order of the edges of an object, which the cursor of a page follows. */
    public static final Comparator<EdgeLine> ORDER = Comparator.comparing(EdgeLine::key);

    /** A line of the prose as the store holds it, before the read computes its state: no current address. */
    public EdgeLine(String direction, DocumentPath source, String target, String origin, String state) {
        this(direction, source, target, origin, state, Optional.empty(), Optional.empty(), Optional.empty());
    }

    /** A line as the store holds it, with the field and the inverse it names, before the read computes its state. */
    public EdgeLine(String direction, DocumentPath source, String target, String origin, String state,
                    Optional<String> field, Optional<String> inverse) {
        this(direction, source, target, origin, state, Optional.empty(), field, inverse);
    }

    /** The key that orders the line and that the cursor of its page carries. */
    public EdgeKey key() {
        return new EdgeKey(direction, source.text(), target, origin, field.orElse(""));
    }

    /** The same line in {@code computed} state, with the current address {@code at} where it has one. */
    EdgeLine in(String computed, Optional<DocumentPath> at) {
        return new EdgeLine(direction, source, target, origin, computed, at, field, inverse);
    }

    /**
     * The state a read computed for the target of an edge, and the current
     * address where the target is a former address.
     *
     * @param state   the state
     * @param current the current address within the scope; empty where the read followed no redirect
     */
    record Mark(String state, Optional<DocumentPath> current) {
    }
}
