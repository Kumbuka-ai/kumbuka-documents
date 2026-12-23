/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import java.util.List;
import java.util.Optional;

/**
 * The state of the machine-maintained summary of a document or a section, as
 * a query shows it and filters by it under {@value #MEMBER} (the concept of
 * the documents, section 6, "The query surface"): {@value #ABSENT} where the
 * object carries no machine field {@link MachineField#SUMMARY};
 * {@value #STALE} where the version of the object differs from the input
 * version of that field, the rule by which {@link DerivedField#stale()} marks it; else
 * {@value #PRESENT}. The summary an edit writes on a document is another
 * field and changes nothing here: only a machine field can fall behind the
 * text it was derived from.
 */
public final class SummaryState {

    /** The member of an object of query, and the field of the filter, that carries the state. */
    public static final String MEMBER = "derived_summary_state";

    /** The object carries no machine-maintained summary. */
    public static final String ABSENT = "absent";

    /** The object carries a machine-maintained summary derived from its present version. */
    public static final String PRESENT = "present";

    /** The object carries a machine-maintained summary derived from another version than its present one. */
    public static final String STALE = "stale";

    /** The values of the state, in the order the declaration names them. */
    public static final List<String> VALUES = List.of(ABSENT, PRESENT, STALE);

    private SummaryState() {
    }

    /**
     * The state of an object at {@code version} whose machine-maintained
     * summary was derived from {@code inputVersion}: {@value #ABSENT} where
     * {@code inputVersion} is empty, because the object carries none.
     */
    public static String of(Optional<Long> inputVersion, long version) {
        if (inputVersion.isEmpty()) {
            return ABSENT;
        }
        return inputVersion.get() == version ? PRESENT : STALE;
    }
}
