/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import java.util.Optional;

/**
 * A document as a raise leaves it (REA-0002 S4), and the change of its schema
 * version where the call made one: empty for the repetition of an idempotency
 * key, which answers the document as it stands and raises nothing.
 *
 * @param document   the document as it stands after the call
 * @param transition the numbers of the schema version it carried before and carries now; empty where the call
 *                   raised nothing
 */
public record DocumentRaised(DocumentView document, Optional<Transition> transition) {

    /**
     * The change of the schema version of a document a raise made.
     *
     * @param from the number of the version the document carried before; empty where it carried none
     * @param to   the number of the version in force it carries now
     */
    public record Transition(Optional<Long> from, long to) {
    }
}
