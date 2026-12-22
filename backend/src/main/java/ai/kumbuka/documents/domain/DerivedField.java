/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import java.time.Instant;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * A machine-maintained field as a caller reads it, outside the transaction
 * (C1.5): its value, whether it is stale, and its provenance (the concept of
 * the documents, section 4). It is stale exactly where the version of its
 * owner now differs from the version whose text the writer read: a write of a
 * section makes the fields of the section stale, an effective edit of a
 * document the fields of the document. A changed section leaves the fields of
 * its document as they are, since the input of a field of a document is the
 * version of the document.
 *
 * @param name         the name of the field
 * @param value        its value: a text for a summary, a list of texts for the tag suggestions
 * @param stale        whether the version of the owner differs from {@code inputVersion}
 * @param writtenBy    the subject of the caller who wrote it
 * @param model        the model the writer stated
 * @param node         the node the writer stated; empty where it stated none
 * @param witnessed    whether the platform witnessed the call of the model
 * @param writtenAt    when it was written, from the service clock
 * @param inputVersion the version of the owner whose text the writer read
 */
public record DerivedField(String name, Object value, boolean stale, String writtenBy, String model,
                           Optional<String> node, boolean witnessed, Instant writtenAt, long inputVersion) {

    /** The order in which a read shows the fields of an object: by {@link MachineField#NAMES}. */
    private static final Comparator<DerivedField> ORDER = Comparator.comparingInt(field -> {
        int place = MachineField.NAMES.indexOf(field.name());
        return place < 0 ? MachineField.NAMES.size() : place;
    });

    /** {@code field} as its owner, now at {@code version}, shows it. */
    static DerivedField of(MachineField field, long version) {
        return new DerivedField(field.name(), field.value(), field.inputVersion() != version, field.writtenBy(),
            field.model(), field.node(), field.witnessed(), field.writtenAt(), field.inputVersion());
    }

    /**
     * The member {@code derived} of the fields of an object: one member per
     * field, by its name, in the order of {@link MachineField#NAMES}, each
     * with {@code value}, {@code stale} and {@code provenance}; a node the
     * writer did not state is absent (C7.2).
     */
    public static Map<String, Object> shown(Collection<DerivedField> fields) {
        Map<String, Object> shown = new LinkedHashMap<>();
        fields.stream().sorted(ORDER).forEach(field -> shown.put(field.name(), field.member()));
        return shown;
    }

    private Map<String, Object> member() {
        Map<String, Object> provenance = new LinkedHashMap<>();
        provenance.put("written_by", writtenBy);
        provenance.put("model", model);
        node.ifPresent(stated -> provenance.put("node", stated));
        provenance.put("witnessed", witnessed);
        provenance.put("written_at", writtenAt);
        provenance.put("input_version", inputVersion);
        Map<String, Object> member = new LinkedHashMap<>();
        member.put("value", value);
        member.put("stale", stale);
        member.put("provenance", provenance);
        return member;
    }
}
