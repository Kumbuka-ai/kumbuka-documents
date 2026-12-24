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
 * What an object of a query carries under {@code expanded} (REA-0001 S8; the
 * concept of the documents, section 6): one branch per relation the
 * expansion follows from it, in the order of {@link Relation}. An object of
 * the page carries every relation of the call; an object shown at the other
 * end of an edge carries the one relation it was reached by, where it does
 * not lie on the last level.
 *
 * @param branches the branches, in the order of {@link Relation}
 */
public record Expanded(List<Branch> branches) {

    public Expanded {
        branches = List.copyOf(branches);
    }

    /**
     * The edges of one object in one relation the call shows, in
     * {@link EdgeLine#ORDER}, and how many of its edges in that relation the
     * budget of the call no longer admitted; under a filter of the relation,
     * of the edges the filter lets through alone.
     *
     * @param relation  the relation
     * @param edges     the edges shown
     * @param remaining how many edges of the object in the relation the budget no longer admitted, of those the
     *                  filter of the relation lets through where it carries one; 0 where it admitted all; an incoming
     *                  edge left out for a vanished source is not counted
     */
    public record Branch(Relation relation, List<Link> edges, long remaining) {

        public Branch {
            edges = List.copyOf(edges);
        }
    }

    /**
     * One edge as {@code include=refs} shows it, and the object at its other
     * end where the call shows one: of an outgoing edge, the live object at its
     * target, or at its current address where it is {@code moved}; of an
     * incoming edge, its source. An edge without its object either has none to
     * show -- {@code trashed}, {@code unresolved}, {@code cross-service-unchecked}
     * -- or names an object that stands in the answer already, earlier in the
     * same relation or on the page. Under a filter of the relation, an edge
     * stands only where its object meets the filter: an edge to an object that
     * stands in the answer already stands, without {@code object}, where that
     * object meets the filter, and an edge that has no object to show --
     * {@code trashed}, {@code unresolved}, {@code cross-service-unchecked} --
     * does not stand at all. The object carries the members the
     * selection of its relation chooses for its kind ({@link Expand.Reach}),
     * the standard selection of its kind where the relation names none.
     *
     * @param line   the edge, in the state the call computed for it
     * @param object the object at its other end; empty where the edge carries none
     */
    public record Link(EdgeLine line, Optional<Hit> object) {
    }
}
