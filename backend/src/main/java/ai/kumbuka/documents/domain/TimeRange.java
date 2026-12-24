/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import java.time.Instant;

/**
 * The range of the times a caller binds to a statement: the years 1 to 9999
 * in UTC, from {@link #EARLIEST}, included, to before {@link #END}. It is a
 * bound of the service, narrower than the range of the database, and the one
 * place it is written. These times a caller sends are held against it before
 * they are bound: a time of the filter of a query, the last time of the
 * cursor of a query ({@link PageCursor}), the conflict token of the cursor of
 * an outline ({@link OutlineCursor}) and a limit of the window of a curate.
 * The conflict token a changing call sends is not among them, since it is
 * compared as text with the token that stands and bound as no time; nor is
 * the time of the service clock a statement compares at, which is not a
 * caller's.
 */
public final class TimeRange {

    /** The first time of the range, included: the beginning of the year 1 in UTC. */
    public static final Instant EARLIEST = Instant.parse("0001-01-01T00:00:00Z");

    /** The first time after the range, excluded: the beginning of the year 10000 in UTC. */
    public static final Instant END = Instant.parse("+10000-01-01T00:00:00Z");

    private TimeRange() {
    }

    /** Whether {@code time} lies in the range: not before {@link #EARLIEST} and before {@link #END}. */
    public static boolean holds(Instant time) {
        return !time.isBefore(EARLIEST) && time.isBefore(END);
    }
}
