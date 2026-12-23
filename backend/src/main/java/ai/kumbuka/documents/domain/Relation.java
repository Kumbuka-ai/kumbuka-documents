/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;

/**
 * The relations a query follows with {@code expand} (REA-0001 S8; the concept
 * of the documents, section 6, "The query surface"), the one table its check,
 * its order and its description read: the two directions of the edges of an
 * object, named as {@code include=refs} names them, and which edges belong to
 * an object is decided by the same rule (the sections concept, section 5). The
 * service carries edges from prose alone; the relations a folder declares come
 * with the declarations of the folders (REA-0002). The order of the constants
 * is the order of the members of {@code expanded} and of the budget.
 */
public enum Relation {

    /** The edges that go out from the object: of a document, its own and those of every one of its sections. */
    OUTGOING(EdgeLine.OUTGOING),

    /**
     * The edges that come in to the object: those of its scope whose target is
     * its address, of a document also those whose target is the address of one
     * of its sections, each from a live source.
     */
    INCOMING(EdgeLine.INCOMING);

    private final String member;

    Relation(String member) {
        this.member = member;
    }

    /** The name of the relation, as {@code expand} names it and {@code expanded} carries it. */
    public String member() {
        return member;
    }

    /** The direction an edge of this relation carries, as {@code include=refs} names it. */
    public String direction() {
        return member;
    }

    /** The relation {@code name} names; empty where it names none. */
    static Optional<Relation> named(String name) {
        return Arrays.stream(values()).filter(relation -> relation.member.equals(name)).findFirst();
    }

    /** The names of the relations, in their order. */
    public static List<String> names() {
        return Arrays.stream(values()).map(Relation::member).toList();
    }
}
