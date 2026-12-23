/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.surface;

/**
 * Where the parser stopped in a filter of {@code query} it does not take, as
 * the message of {@code ARGUMENT_INVALID} on {@code filter} states it
 * (REA-0001 A3, the position in the message): the character, counted from 1.
 * It carries no text of the filter: the place is a count, and no value a
 * caller sent can become one (DEC-0043 R18).
 */
public final class FilterPosition {

    /** The position as the declaration states the message: its part named, not counted. */
    static final FilterPosition DECLARED = new FilterPosition("<character>");

    private final String character;

    private FilterPosition(String character) {
        this.character = character;
    }

    /**
     * The position of the character {@code character}, counted from 1.
     *
     * @throws IllegalArgumentException where the count is below 1
     */
    public static FilterPosition at(int character) {
        if (character < 1) {
            throw new IllegalArgumentException("a position counts from 1");
        }
        return new FilterPosition(Integer.toString(character));
    }

    /** The character the parser stopped at, from 1. */
    public String character() {
        return character;
    }
}
