/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import org.jspecify.annotations.Nullable;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

/**
 * The member {@code values} of a create, an edit, a write or a raise, as the
 * adapter read it from the wire (REA-0002 S3): the JSON tree of each field the
 * call names, not yet checked against any schema version. A field sent as
 * JSON {@code null} is held as empty: an edit, a write in place and a raise
 * remove its value, a create and a write that lays a section down hold it as
 * a field not sent. The value of a field is a scalar -- a text, a truth
 * value, a number read as an exact decimal ({@link BigDecimal}, DEC-0060
 * C12) -- or a list of scalars, as the adapter hands it over; its form against
 * a type is the type check's ({@link TypeCheck}). Its shape is held before
 * the tree is copied or fingerprinted ({@link #misshapen}): at most
 * {@value #FIELDS_MAXIMUM} fields, at most {@value #ELEMENTS_MAXIMUM} elements
 * a list, nothing nested deeper than a list of scalars; a call beyond is
 * refused with {@code ARGUMENT_INVALID} naming its path.
 *
 * @param fields the fields the call names, in the order it sent them, each with its tree or empty for
 *               {@code null}
 */
public record SentValues(Map<String, Optional<Object>> fields) {

    /**
     * The name of the argument, and the first part of the path of every
     * refusal of a value but of a value a raise finds on a section, whose
     * path begins with {@code sections.<section>.}.
     */
    public static final String ARGUMENT = "values";

    /** The most fields one call names, a bound against overload. */
    public static final int FIELDS_MAXIMUM = 200;

    /** The most elements the list of a field that is many holds in one call, a bound against overload. */
    public static final int ELEMENTS_MAXIMUM = 1000;

    /** A call that names no field. */
    public static final SentValues NONE = new SentValues(Map.of());

    public SentValues {
        List<String> misshapen = misshapen(fields);
        if (!misshapen.isEmpty()) {
            throw DocumentsException.offenders(DocumentsException.Reason.ARGUMENT_INVALID, misshapen);
        }
        fields = Collections.unmodifiableMap(new LinkedHashMap<>(fields));
    }

    /**
     * The paths at which {@code members}, the member {@code values} as it
     * arrived, leaves its shape, empty where it holds it: {@code values}
     * where it names more than {@value #FIELDS_MAXIMUM} fields, else
     * {@code values.<field>} for each field whose value is an object, a list
     * of more than {@value #ELEMENTS_MAXIMUM} elements, or a list that holds
     * an object or a list. It looks at one level of a list and no deeper, and
     * at the size of a list before its elements, so its cost is bounded by
     * the bounds it holds, whatever arrived. A field's value may be held as
     * empty ({@link Optional}) or as it arrived; {@code null} is a field sent
     * as {@code null}.
     */
    public static List<String> misshapen(Map<?, ?> members) {
        if (members.size() > FIELDS_MAXIMUM) {
            return List.of(ARGUMENT);
        }
        List<String> paths = new ArrayList<>();
        members.forEach((name, value) -> {
            Object tree = value instanceof Optional<?> held ? held.orElse(null) : value;
            if (!shaped(tree)) {
                paths.add(ARGUMENT + "." + name);
            }
        });
        return List.copyOf(paths);
    }

    /** Whether {@code tree} is {@code null}, a scalar, or a list of at most {@value #ELEMENTS_MAXIMUM} scalars. */
    private static boolean shaped(@Nullable Object tree) {
        if (tree instanceof List<?> elements) {
            return elements.size() <= ELEMENTS_MAXIMUM
                && elements.stream().noneMatch(element -> element instanceof List<?> || element instanceof Map<?, ?>);
        }
        return !(tree instanceof Map<?, ?>);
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
     * {@code -}. A number is written compactly as its unscaled value and its
     * scale ({@code 150e2} for {@code 1.50}, which is not {@code 1.5}), never
     * in plain notation, which for {@code 1e999999999} would be a billion
     * characters; the scale is part of what is stored.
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
            case BigDecimal value -> text.append('n').append(value.unscaledValue()).append('e')
                .append(value.scale());
            case List<?> elements -> {
                text.append('l');
                elements.forEach(element -> part(text, element == null ? "-" : written(element)));
            }
            default -> text.append('o').append(tree.getClass().getName()).append(':').append(tree);
        }
        return text.toString();
    }

    private static void part(StringBuilder text, String part) {
        text.append(part.length()).append(':').append(part);
    }
}
