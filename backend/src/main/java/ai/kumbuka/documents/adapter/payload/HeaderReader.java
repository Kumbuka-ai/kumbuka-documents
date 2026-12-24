/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.adapter.payload;

import java.util.Locale;
import java.util.Optional;

/**
 * A reader of the value of an HTTP header, from left to right, in the grammar
 * of RFC 9110 section 5.6: tokens, quoted strings without an escape and
 * without a control character of ASCII, and optional white space. Each step answers
 * whether it found what it was asked for and moves past it only then; a value
 * is read whole where {@link #atEnd} holds after the last step.
 */
final class HeaderReader {

    private static final String TOKEN_SIGNS = "!#$%&'*+-.^_`|~";
    private static final char DELETE = 0x7F;

    private final String text;
    private int at;

    HeaderReader(String text) {
        this.text = text;
    }

    /** Skips optional white space: spaces and tabs. */
    HeaderReader space() {
        while (at < text.length() && (text.charAt(at) == ' ' || text.charAt(at) == '\t')) {
            at++;
        }
        return this;
    }

    /** The token at the cursor, moved past; empty where none stands there. */
    Optional<String> token() {
        int start = at;
        while (at < text.length() && isTokenCharacter(text.charAt(at))) {
            at++;
        }
        return at > start ? Optional.of(text.substring(start, at)) : Optional.empty();
    }

    /**
     * The content of the quoted string at the cursor, moved past; empty where
     * none stands there, or where it holds a backslash or a control character
     * of ASCII other than the tab before its closing quote. The octets beyond
     * ASCII a header may carry stay as they are.
     */
    Optional<String> quoted() {
        if (!sees('"')) {
            return Optional.empty();
        }
        int end = at + 1;
        while (end < text.length() && text.charAt(end) != '"') {
            char character = text.charAt(end);
            if (character == '\\' || character == DELETE || (character < ' ' && character != '\t')) {
                return Optional.empty();
            }
            end++;
        }
        if (end >= text.length()) {
            return Optional.empty();
        }
        String content = text.substring(at + 1, end);
        at = end + 1;
        return Optional.of(content);
    }

    /** Whether {@code sign} stands at the cursor; moves past it where it does. */
    boolean take(char sign) {
        if (!sees(sign)) {
            return false;
        }
        at++;
        return true;
    }

    /** Whether the token at the cursor is {@code word}, in any case; moves past it where it is. */
    boolean takeWord(String word) {
        int before = at;
        Optional<String> token = token();
        if (token.isPresent() && token.get().toLowerCase(Locale.ROOT).equals(word)) {
            return true;
        }
        at = before;
        return false;
    }

    /** Whether the whole value is read. */
    boolean atEnd() {
        return at >= text.length();
    }

    /** The text from {@code start} to the cursor. */
    String since(int start) {
        return text.substring(start, at);
    }

    /** Where the cursor stands. */
    int position() {
        return at;
    }

    private boolean sees(char sign) {
        return at < text.length() && text.charAt(at) == sign;
    }

    private static boolean isTokenCharacter(char character) {
        return (character >= 'a' && character <= 'z') || (character >= 'A' && character <= 'Z')
            || (character >= '0' && character <= '9') || TOKEN_SIGNS.indexOf(character) >= 0;
    }
}
