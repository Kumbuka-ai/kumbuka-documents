/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * What a derive call writes on a document or a section, in its declared form:
 * the arguments have passed the form checks of the adapters (C1.2). Each
 * member of {@code values} names one built-in machine-maintained field
 * ({@link MachineField#NAMES}) and carries its new value -- the text of a
 * summary, or the tokens of the tag suggestions, deduplicated and in
 * {@link TagAttachment#BYTE_ORDER} -- or empty, which deletes the field. The
 * provenance the caller states travels with it: the model and the node, and
 * the version of the object whose text the caller read.
 *
 * @param values       the fields the call names, each with its value or empty for a deletion; at least one
 * @param model        the model the caller states, 1 to {@link MachineField#PROVENANCE_MAXIMUM} characters
 * @param node         the node the caller states, where it sends one
 * @param inputVersion the version of the object whose text the caller read, from 1
 */
public record Derivation(Map<String, Optional<Object>> values, String model, Optional<String> node,
                         long inputVersion) {

    public Derivation {
        values = Map.copyOf(values);
    }

    /** A derivation of the built-in fields: the summary and the tag suggestions, each where the call names it. */
    public static Derivation of(Optional<Optional<String>> summary, Optional<Optional<List<String>>> tagSuggestions,
                                String model, Optional<String> node, long inputVersion) {
        Map<String, Optional<Object>> values = new LinkedHashMap<>();
        summary.ifPresent(text -> values.put(MachineField.SUMMARY, text.map(Object.class::cast)));
        tagSuggestions.ifPresent(tokens -> values.put(MachineField.TAG_SUGGESTIONS, tokens.map(Object.class::cast)));
        return new Derivation(values, model, node, inputVersion);
    }
}
