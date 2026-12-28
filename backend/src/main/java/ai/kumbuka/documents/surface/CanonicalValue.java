/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.surface;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;

/**
 * The canonical form of the value of a declared field (DEC-0060 C6): the text
 * of the commitment of the audit line, from the value as the service stores it
 * ({@code domain.TypeCheck#stored}). It belongs to that later checksum alone:
 * no production path calls it -- an answer and the export carry the answer
 * form, and the store holds the value as it was sent --, and its proof is the
 * table of canonical forms the test data hold, byte for byte.
 *
 * <p>The serialisation is RFC 8785, written by {@link CanonicalJson}, the one
 * implementation of the scheme the service has, of a tree whose every scalar
 * is a JSON string or a JSON boolean: boolean a JSON boolean; number a JSON
 * string matching {@code -?(0|[1-9][0-9]*)(\.[0-9]*[1-9])?}, the stored
 * decimal exactly, without trailing zeros of its fraction, {@code 0} for every
 * zero; date, datetime and time the stored text, which is already
 * {@code YYYY-MM-DD}, {@code YYYY-MM-DDTHH:MM:SS.sssZ} and
 * {@code HH:MM:SS.sss}; duration the string of its stored whole number of
 * milliseconds; text the JSON string of the stored text normalised to Unicode
 * NFC; choice, ref and secret_ref their stored string; a field that is many a
 * JSON array of these in the stored order. The implementation canonicalises
 * an object or an array alone, so a single value is written as the one
 * element of an array and taken out of its brackets, which the scheme writes
 * around the canonical form of the element and nothing else. No number
 * reaches the scheme as a JSON number, so the binary floating point form RFC
 * 8785 gives a JSON number never applies: that is why {@link CanonicalJson}
 * suffices. Its strings are
 * escaped as ECMAScript's {@code JSON.stringify} escapes them, which RFC 8785
 * prescribes: {@code "} and {@code \} with a backslash, U+0008, U+0009,
 * U+000A, U+000C and U+000D as {@code \b \t \n \f \r}, every other character
 * below U+0020 as a backslash, {@code u} and four hex digits in lower case, and every other character,
 * {@code /} and every character outside ASCII included, unescaped in UTF-8.
 */
public final class CanonicalValue {

    private CanonicalValue() {
    }

    /**
     * The canonical form of a value of {@code type}, as UTF-8 bytes.
     *
     * @param type   the name of the type of its field, of the community part of the catalogue
     * @param many   whether its field is many
     * @param stored its elements as stored: one for a field that is not many
     * @throws IllegalArgumentException for a type outside the community part of the catalogue, or a field that is
     *                                  not many with other than one element
     */
    public static byte[] of(String type, boolean many, List<String> stored) {
        if (!many && stored.size() != 1) {
            throw new IllegalArgumentException("a field that is not many holds one element");
        }
        List<Object> elements = new ArrayList<>();
        stored.forEach(element -> elements.add(element(type, element)));
        String array = CanonicalJson.write(elements);
        String text = many ? array : array.substring(1, array.length() - 1);
        return text.getBytes(StandardCharsets.UTF_8);
    }

    /** One stored element as the scalar of the tree the scheme writes. */
    private static Object element(String type, String stored) {
        return switch (type) {
            case "boolean" -> Boolean.valueOf(stored);
            case "number" -> number(new BigDecimal(stored));
            case "text" -> Normalizer.normalize(stored, Normalizer.Form.NFC);
            case "date", "datetime", "time", "duration", "choice", "ref", "secret_ref" -> stored;
            default -> throw new IllegalArgumentException("no canonical form of the type " + type);
        };
    }

    /** A decimal as the canonical string of C6: exact, no trailing zero of the fraction, {@code 0} for zero. */
    private static String number(BigDecimal value) {
        return value.signum() == 0 ? "0" : value.stripTrailingZeros().toPlainString();
    }
}
