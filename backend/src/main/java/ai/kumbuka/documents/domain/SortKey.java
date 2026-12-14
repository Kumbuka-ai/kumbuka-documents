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

/**
 * The keys a listing of documents sorts by (ADR-0049 C18 to C20, C9.1). A key
 * is spelled as the member it names, because the caller reads it back under
 * that name (C7.6). Every key is a total order: the slug is unique in its scope
 * and folder, and the creation time ends in the slug as its last key, never in
 * an internal identity (ADR-0049 C22).
 */
public enum SortKey {

    /** By the slug, the identifier of a document in its folder; the default of a listing. */
    SLUG("slug"),

    /** By the time a document was laid down, and among equal times by its slug. */
    CREATED_AT("created_at");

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

    /** The key spelled {@code value}, where there is one. */
    public static Optional<SortKey> spelled(String value) {
        return Arrays.stream(values()).filter(key -> key.value.equals(value)).findFirst();
    }
}
