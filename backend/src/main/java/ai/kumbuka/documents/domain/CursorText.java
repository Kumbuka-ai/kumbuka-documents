/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

/**
 * The parts of the text of a cursor of a view ({@link OutlineCursor}), of the
 * edges ({@link EdgeCursor}) and of the catalogue ({@link DigestCursor}): the
 * text decoded from Base64 of URLs into UTF-8 and split at each {@code |}. A
 * text whose part holds U+0000 is no cursor, since the store holds no U+0000
 * in a text and the parts of a cursor are bound to its statements.
 */
final class CursorText {

    /** The character U+0000, which no text column of PostgreSQL holds. */
    private static final char NUL = '\u0000';

    private CursorText() {
    }

    /**
     * The parts {@code text} spells, none of them holding U+0000.
     *
     * @throws IllegalArgumentException where the text is no Base64 of URLs or a part holds U+0000
     */
    static String[] parts(String text) {
        String[] parts = new String(Base64.getUrlDecoder().decode(text), StandardCharsets.UTF_8).split("\\|", -1);
        for (String part : parts) {
            if (part.indexOf(NUL) >= 0) {
                throw new IllegalArgumentException("a part of the cursor holds U+0000");
            }
        }
        return parts;
    }
}
