/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.repository;

/**
 * The text an advisory lock is taken over: the kind of the lock, then each
 * part as its length, a colon and the part, so that two different tuples never
 * write one text, whatever characters a part carries.
 */
final class LockText {

    private LockText() {
    }

    static String of(String kind, String... parts) {
        StringBuilder text = new StringBuilder(kind);
        for (String part : parts) {
            text.append('|').append(part.length()).append(':').append(part);
        }
        return text.toString();
    }
}
