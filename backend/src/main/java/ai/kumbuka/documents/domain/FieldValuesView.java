/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * The schema version of a document and the values of its declared fields as
 * a reader is shown them (REA-0002 S3, S4), outside the transaction (C1.5):
 * the number of the version, empty where the document carries none, and the
 * values by field name in the order of the declaration of that version, each
 * in its answer form ({@link TypeCheck#answered}) and passed through the read
 * filter ({@link ReadFilter}); a field never written is absent, a field that
 * is many and holds the empty list is present with it (DEC-0060 C4).
 *
 * @param schemaVersion the number of the schema version the document carries; empty where it carries none
 * @param values        the values, by field name; empty where the document holds none
 */
public record FieldValuesView(Optional<Long> schemaVersion, Map<String, Object> values) {

    /** A document without a schema version, which holds no value. */
    public static final FieldValuesView NONE = new FieldValuesView(Optional.empty(), Map.of());

    public FieldValuesView {
        values = Collections.unmodifiableMap(new LinkedHashMap<>(values));
    }
}
