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
 * What an edit call changes on the head of a document, in its declared form:
 * the arguments have passed the form checks of the adapters (C1.2). A field the
 * call leaves out stays as it is; {@code null} is a field left out (C7.4), so
 * an edit removes nothing. The slug is frozen and the language is no field an
 * edit changes (REA-0001 S4, S6).
 *
 * @param title   the new title, where the call sends one
 * @param purpose the new purpose, where the call sends one
 * @param summary the new summary, where the call sends one
 */
public record DocumentEdit(Optional<String> title, Optional<String> purpose, Optional<String> summary) {

    /** The most characters a summary holds (the sections concept, provisional until measured). */
    public static final int SUMMARY_MAXIMUM = 1500;

    /**
     * The fingerprint of the call, which a repeated idempotency key is held
     * against (C10.4): every part written as its length, a colon and the part,
     * a field left out as {@code -} and a field sent as {@code =} and its text,
     * so that two calls that differ never share a fingerprint, and a create
     * never shares one with an edit.
     */
    String fingerprint(String scope, String folder, String slug, String conflictToken) {
        StringBuilder text = new StringBuilder();
        for (String part : new String[] {"edit", scope, folder, slug, conflictToken, sent(title), sent(purpose),
                sent(summary)}) {
            text.append(part.length()).append(':').append(part);
        }
        return text.toString();
    }

    private static String sent(Optional<String> field) {
        return field.map(text -> "=" + text).orElse("-");
    }
}
