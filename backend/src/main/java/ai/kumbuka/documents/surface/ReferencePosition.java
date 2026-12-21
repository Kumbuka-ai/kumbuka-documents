/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.surface;

import java.util.List;
import java.util.stream.Stream;

/**
 * Where a section body names a malformed reference, as the message of
 * {@code REFERENCE_MALFORMED} states it (REA-0001 A3): the kind of the
 * reference -- one of the known schemes ({@link AddressProduction#KNOWN_SCHEMES})
 * or {@code attachments} -- and the line and the column at which it begins,
 * both counted from 1, the column in code points. It carries no text of the
 * body: the kind is a constant of the service and the place a count, so no
 * value a caller sent can become one (DEC-0043 R18).
 */
public final class ReferencePosition {

    /** The kind of a reference to an object of the attachment store. */
    public static final String ATTACHMENTS = "attachments";

    /** Every kind, the constant itself kept, never the text a caller handed in. */
    private static final List<String> KINDS = Stream.concat(AddressProduction.KNOWN_SCHEMES.stream(),
        Stream.of(ATTACHMENTS)).toList();

    /** The position as the declaration states the message: its parts named, not counted. */
    static final ReferencePosition DECLARED = new ReferencePosition("<kind>", "<line>", "<column>");

    private final String kind;
    private final String line;
    private final String column;

    private ReferencePosition(String kind, String line, String column) {
        this.kind = kind;
        this.line = line;
        this.column = column;
    }

    /**
     * The position of a reference of {@code kind} at {@code line} and
     * {@code column}.
     *
     * @throws IllegalArgumentException where {@code kind} is no kind of a reference, or a count is below 1
     */
    public static ReferencePosition at(String kind, int line, int column) {
        int known = KINDS.indexOf(kind);
        if (known < 0) {
            throw new IllegalArgumentException("no kind of a reference");
        }
        if (line < 1 || column < 1) {
            throw new IllegalArgumentException("a position counts from 1");
        }
        return new ReferencePosition(KINDS.get(known), Integer.toString(line), Integer.toString(column));
    }

    /** The kind of the reference. */
    public String kind() {
        return kind;
    }

    /** The line it begins on, from 1. */
    public String line() {
        return line;
    }

    /** The column it begins at, from 1, in code points. */
    public String column() {
        return column;
    }
}
