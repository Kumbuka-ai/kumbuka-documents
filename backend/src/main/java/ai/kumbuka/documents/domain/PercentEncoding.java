/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Optional;

/**
 * Percent-encoding of a text in UTF-8 (RFC 3986 section 2.1): every byte
 * outside the unreserved characters {@code A-Z a-z 0-9 - . _ ~} is written as
 * {@code %} and two upper-case hexadecimal digits. The metadata of an object
 * of the attachment store carries its file name and its uploader so, since the
 * S3 API carries a value of metadata in ASCII alone; the value of
 * {@code filename*} of a {@code Content-Disposition} carries a name so as
 * well (RFC 8187).
 */
public final class PercentEncoding {

    private static final char[] HEX = "0123456789ABCDEF".toCharArray();
    private static final int RADIX = 16;

    private PercentEncoding() {
    }

    /** {@code text}, percent-encoded in UTF-8. */
    public static String encode(String text) {
        StringBuilder encoded = new StringBuilder();
        for (byte octet : text.getBytes(StandardCharsets.UTF_8)) {
            int value = octet & 0xFF;
            if (unreserved(value)) {
                encoded.append((char) value);
            } else {
                encoded.append('%').append(HEX[value >> 4]).append(HEX[value & 0x0F]);
            }
        }
        return encoded.toString();
    }

    /**
     * The text {@code encoded} stands for; empty where it holds a character
     * other than an unreserved one or a percent sign, a percent sign not
     * followed by two hexadecimal digits, or bytes that are no UTF-8.
     */
    public static Optional<String> decode(String encoded) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        int at = 0;
        while (at < encoded.length()) {
            char character = encoded.charAt(at);
            if (character == '%') {
                if (at + 2 >= encoded.length()) {
                    return Optional.empty();
                }
                int high = Character.digit(encoded.charAt(at + 1), RADIX);
                int low = Character.digit(encoded.charAt(at + 2), RADIX);
                if (high < 0 || low < 0) {
                    return Optional.empty();
                }
                bytes.write(high * RADIX + low);
                at += 3;
            } else if (character < 0x80 && unreserved(character)) {
                bytes.write(character);
                at++;
            } else {
                return Optional.empty();
            }
        }
        try {
            return Optional.of(StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes.toByteArray()))
                .toString());
        } catch (CharacterCodingException malformed) {
            return Optional.empty();
        }
    }

    /** Whether {@code value} is an unreserved character of RFC 3986. */
    public static boolean unreserved(int value) {
        return (value >= 'A' && value <= 'Z') || (value >= 'a' && value <= 'z') || (value >= '0' && value <= '9')
            || value == '-' || value == '.' || value == '_' || value == '~';
    }
}
