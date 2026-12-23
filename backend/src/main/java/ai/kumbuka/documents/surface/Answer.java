/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.surface;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The answer about one object, a document or a section (C6.1): its complete
 * address, its fields, its conflict token, and the calls open from it, named
 * on the caller's surface. The answer of a read on a former address is the
 * answer about the redirect (REA-0001 A1): no conflict token, since a redirect
 * has none, and the current address, to which REST answers 308. An object
 * of a page of query names, beside these, the members its selection left out
 * of {@code fields} (REA-0001 S8; the concept of the documents, section 7),
 * and, where the query expands, what its expansion found from it under
 * {@code expanded}; no other answer carries either.
 *
 * @param address the complete address, accepted unchanged by {@code read} (C6.4)
 * @param fields  the object as the caller reads it, the members without a value absent (C7.2)
 * @param token   its conflict token (C10.1); empty for a redirect
 * @param next    the calls open to the caller
 * @param current the complete current address, where the answer is about a redirect
 * @param omitted the names of the members the selection of a query left out of {@code fields}, in the order of
 *                the complete object; empty for every other answer, and where the selection left out none
 * @param expanded the branches of {@code expanded}, one per relation, in the order of the relations; empty for
 *                 every other answer, without {@code expand}, and for an object on the last level of an expansion
 */
public record Answer(String address, Map<String, Object> fields, Optional<String> token, List<Step> next,
                     Optional<String> current, List<String> omitted, List<Branch> expanded) {

    public Answer {
        omitted = List.copyOf(omitted);
        expanded = List.copyOf(expanded);
    }

    /**
     * One branch of {@code expanded}: the edges of the object in one relation
     * the call shows, and how many the budget of the call no longer admitted.
     *
     * @param relation  the name of the relation
     * @param edges     the edges shown, in their order
     * @param remaining how many edges of the object in the relation the budget no longer admitted; an incoming
     *                  edge left out for a vanished source is not counted
     */
    public record Branch(String relation, List<Linked> edges, long remaining) {

        public Branch {
            edges = List.copyOf(edges);
        }
    }

    /**
     * One edge of a branch: its members as {@code include=refs} shows them,
     * and the answer about the object at its other end where it shows one.
     *
     * @param edge   the members of the edge, in their order
     * @param object the answer about the object at its other end; empty where the edge shows none
     */
    public record Linked(Map<String, Object> edge, Optional<Answer> object) {
    }

    /** The answer about a document or a section that stands, under its conflict token. */
    public Answer(String address, Map<String, Object> fields, String token, List<Step> next) {
        this(address, fields, Optional.of(token), next, Optional.empty(), List.of(), List.of());
    }

    /** The answer about a redirect, or about an object without a conflict token, which names nothing omitted. */
    public Answer(String address, Map<String, Object> fields, Optional<String> token, List<Step> next,
                  Optional<String> current) {
        this(address, fields, token, next, current, List.of(), List.of());
    }

    /**
     * The answer about an object of query, under its conflict token, naming
     * the members its selection left out, with what its expansion found.
     */
    public static Answer listed(String address, Map<String, Object> fields, String token, List<Step> next,
                                List<String> omitted, List<Branch> expanded) {
        return new Answer(address, fields, Optional.of(token), next, Optional.empty(), omitted, expanded);
    }
}
