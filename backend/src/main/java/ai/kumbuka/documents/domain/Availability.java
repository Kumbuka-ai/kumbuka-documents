/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * The availability of a section as a caller reads it (REA-0001 S10, A5; the
 * sections concept, section 13, "Validity and expiry"): the stored value, or
 * {@code expired}, computed on the read from the validity window and the time
 * of the service clock, and never stored. This class is the one place in Java
 * the computation is made; the read of a section, the rows of the outline and
 * of the full document and the objects of a query of sections take their
 * availability from it. A filter of a query on {@code availability} compares
 * the same value in its statement, written once more in JPQL by
 * {@code repository.FilterClause} against the same time; a test of the
 * service holds the two equal over every stored value and the bounds of the
 * window.
 */
public final class Availability {

    /** A section that is current. */
    public static final String ACTIVE = "active";

    /** A section that is set aside and not current. */
    public static final String INACTIVE = "inactive";

    /** A section that has left what is current, read directly and written by no write and no remove. */
    public static final String ARCHIVED = "archived";

    /** The availability of a section whose validity window has ended; computed, never stored. */
    public static final String EXPIRED = "expired";

    /** The values a curate stores, in the order the declaration names them. */
    public static final List<String> STORED = List.of(ACTIVE, INACTIVE, ARCHIVED);

    private Availability() {
    }

    /**
     * The availability a read reports at {@code now}: {@code expired} where
     * the stored availability is {@code active} or {@code inactive}, the
     * section has a {@code valid_until} and {@code now} is equal to it or
     * after it, since the window is half open; else the stored availability.
     * An archived section stays archived, and before {@code valid_from} the
     * stored availability is reported.
     *
     * @param stored     the availability as stored
     * @param validUntil the end of the validity window; empty where it has none
     * @param now        the time of the service clock at the read
     */
    public static String at(String stored, Optional<Instant> validUntil, Instant now) {
        boolean current = ACTIVE.equals(stored) || INACTIVE.equals(stored);
        if (current && validUntil.isPresent() && !now.isBefore(validUntil.get())) {
            return EXPIRED;
        }
        return stored;
    }
}
