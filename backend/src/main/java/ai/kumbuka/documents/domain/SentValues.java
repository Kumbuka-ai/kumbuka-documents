/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import java.math.BigDecimal;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

/**
 * The member {@code values} of a create or an edit, as the adapter read it
 * from the wire (REA-0002 S3): the JSON tree of each field the call names,
 * not yet checked against any schema version. A field sent as JSON
 * {@code null} is held as empty: an edit removes its value, a create holds it
 * as a field not sent. The tree is built of texts, truth values, numbers read
 * as exact decimals ({@link BigDecimal}, DEC-0060 C12), lists and maps, as the
 * adapter hands them over; its form against a type is the type check's
 * ({@link TypeCheck}).
 *
 * @param fields the fields the call names, in the order it sent them, each with its tree or empty for
 *               {@code null}
 */
public record SentValues(Map<String, Optional<Object>> fields) {

    /** The name of the argument, and the first part of the path of every refusal of a value. */
    public static final String ARGUMENT = "values";

    /** The most fields one call names, a bound against overload. */
    public static final int FIELDS_MAXIMUM = 200;

    /** The most elements the list of a field that is many holds in one call, a bound against overload. */
    public static final int ELEMENTS_MAXIMUM = 1000;

    /** A call that names no field. */
    public static final SentValues NONE = new SentValues(Map.of());

    public SentValues {
        fields = Collections.unmodifiableMap(new LinkedHashMap<>(fields));
    }

    /** Whether the call names no field. */
    public boolean isEmpty() {
        return fields.isEmpty();
    }

    /**
     * The part of the fingerprint of the call that names these values, which
     * a repeated idempotency key is held against (C10.4): the fields by their
     * names in the order of their bytes, so that two calls that name the same
     * values in another order share it, each written as its name and its
     * tree; every part written as its length, a colon and the part, as the
     * other parts of a fingerprint are; a field sent as {@code null} as
     * {@code -}. A number keeps its scale ({@code 1.50} is not {@code 1.5}),
     * since the scale is part of what is stored.
     */
    public String fingerprint() {
        StringBuilder text = new StringBuilder();
        new TreeMap<>(fields).forEach((name, tree) -> {
            part(text, name);
            part(text, tree.map(SentValues::written).orElse("-"));
        });
        return text.toString();
    }

    /** One tree as a fingerprint writes it: its kind, then its content, every part with its length. */
    private static String written(Object tree) {
        StringBuilder text = new StringBuilder();
        switch (tree) {
            case String value -> text.append('s').append(value);
            case Boolean value -> text.append('b').append(value);
            case BigDecimal value -> text.append('n').append(value.toPlainString()).append('/')
                .append(value.scale());
            case List<?> elements -> {
                text.append('l');
                elements.forEach(element -> part(text, element == null ? "-" : written(element)));
            }
            case Map<?, ?> members -> {
                text.append('m');
                Map<String, Object> byName = new TreeMap<>();
                members.forEach((name, member) -> byName.put(String.valueOf(name), member));
                byName.forEach((name, member) -> {
                    part(text, name);
                    part(text, member == null ? "-" : written(member));
                });
            }
            default -> text.append('o').append(tree.getClass().getName()).append(':').append(tree);
        }
        return text.toString();
    }

    private static void part(StringBuilder text, String part) {
        text.append(part.length()).append(':').append(part);
    }
}
