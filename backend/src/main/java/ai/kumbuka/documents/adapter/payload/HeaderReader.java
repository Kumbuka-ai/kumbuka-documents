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
 * of RFC 9110 section 5.6: tokens, quoted strings with their quoted-pairs
 * and without a control character of ASCII other than the tab, which they
 * take as it stands and as a quoted-pair, and optional white space. Each step answers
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
     * The content of the quoted string at the cursor, its quoted-pairs
     * resolved, moved past (RFC 9110 section 5.6.4): a backslash followed by
     * a tab, a space, a visible character of ASCII or an octet beyond ASCII
     * stands for that character. Empty where no quoted string stands there,
     * where it holds a control character of ASCII other than the tab, where a
     * backslash stands before any other character or at the end, or where its
     * closing quote is missing. The octets beyond ASCII a header may carry
     * stay as they are.
     */
    Optional<String> quoted() {
        if (!sees('"')) {
            return Optional.empty();
        }
        StringBuilder content = new StringBuilder();
        int end = at + 1;
        while (end < text.length() && text.charAt(end) != '"') {
            char character = text.charAt(end);
            if (character == '\\') {
                end++;
                if (end >= text.length() || !isQuotable(text.charAt(end))) {
                    return Optional.empty();
                }
                character = text.charAt(end);
            } else if (isControl(character)) {
                return Optional.empty();
            }
            content.append(character);
            end++;
        }
        if (end >= text.length()) {
            return Optional.empty();
        }
        at = end + 1;
        return Optional.of(content.toString());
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

    /** Whether a quoted-pair may stand for {@code character}: a tab, a space, a visible character, an octet beyond ASCII. */
    private static boolean isQuotable(char character) {
        return !isControl(character);
    }

    /** Whether {@code character} is a control character of ASCII other than the tab. */
    private static boolean isControl(char character) {
        return character == DELETE || (character < ' ' && character != '\t');
    }

    private static boolean isTokenCharacter(char character) {
        return (character >= 'a' && character <= 'z') || (character >= 'A' && character <= 'Z')
            || (character >= '0' && character <= '9') || TOKEN_SIGNS.indexOf(character) >= 0;
    }
}
