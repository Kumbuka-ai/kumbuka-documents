/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.surface;

/**
 * A bound the declaration states -- the least and the largest page, the page
 * size where the caller names none -- as a text may name it (C12.3). Built from
 * the declaration alone: the constructor is private, and the one factory is
 * reachable from this package only.
 */
public final class Bound {

    private final int value;

    private Bound(int value) {
        this.value = value;
    }

    /** A bound the declaration states; called by the declaration alone. */
    static Bound of(int declared) {
        return new Bound(declared);
    }

    @Override
    public String toString() {
        return Integer.toString(value);
    }
}
