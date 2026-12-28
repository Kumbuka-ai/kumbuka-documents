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
import java.util.regex.Pattern;

/**
 * The keys a listing of documents or of sections sorts by (ADR-0049 C18 to
 * C20, C9.1). A key is spelled as the member it names, because the caller
 * reads it back under that name (C7.6). Every key ends in slugs and never in
 * an internal identity (ADR-0049 C22): the slug of a document is unique in its
 * scope and folder, that of a section in its document, and the listing
 * completes each key to a total order ({@code repository.KeysetClause}).
 */
public enum SortKey {

    /** By the slug, the identifier of a document in its folder or of a section in its document; the default. */
    SLUG("slug"),

    /** By the time a document or a section was laid down, and among equal times by the slugs. */
    CREATED_AT("created_at");

    private static final String VALUES = QueryModel.VALUES + "/";
    private static final Pattern FIELD_NAME = Pattern.compile("[a-z][a-z0-9_]{0,62}");

    private final String value;

    SortKey(String value) {
        this.value = value;
    }

    /** The key as the declaration and a caller spell it. */
    public String value() {
        return value;
    }

    /** Every key, as spelled, in the order of the declaration. */
    public static List<String> spellings() {
        return Arrays.stream(values()).map(SortKey::value).toList();
    }

    /**
     * The name of the field {@code value} names as {@code values/<name>}, a
     * sort by the value of a declared field, which no listing offers
     * (DEC-0060 C9), where {@code <name>} is in the grammar of the name of a
     * field; empty for every other value.
     */
    public static Optional<String> byValue(String value) {
        return value.startsWith(VALUES) && FIELD_NAME.matcher(value.substring(VALUES.length())).matches()
            ? Optional.of(value.substring(VALUES.length())) : Optional.empty();
    }

    /** The key spelled {@code value}, where there is one. */
    public static Optional<SortKey> spelled(String value) {
        return Arrays.stream(values()).filter(key -> key.value.equals(value)).findFirst();
    }
}
