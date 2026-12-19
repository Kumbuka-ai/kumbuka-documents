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
 * What an edit call changes on a document, in its declared form: the
 * arguments have passed the form checks of the adapters (C1.2). A field the
 * call leaves out stays as it is; {@code null} is a field left out (C7.4), so
 * an edit removes nothing. The slug is frozen and the language is no field an
 * edit changes (REA-0001 S4, S6). The order names the slugs of all sections of
 * the document in their new order; that it names each of them once is an
 * object rule, decided against the sections that stand.
 *
 * @param title   the new title, where the call sends one
 * @param purpose the new purpose, where the call sends one
 * @param summary the new summary, where the call sends one
 * @param order   the new order of the sections, where the call sends one
 */
public record DocumentEdit(Optional<String> title, Optional<String> purpose, Optional<String> summary,
                           Optional<List<String>> order) {

    /** An edit of the head alone, without an order. */
    public DocumentEdit(Optional<String> title, Optional<String> purpose, Optional<String> summary) {
        this(title, purpose, summary, Optional.empty());
    }

    /** The most characters a summary holds (the sections concept, provisional until measured). */
    public static final int SUMMARY_MAXIMUM = 1500;

    /**
     * The fingerprint of the call, which a repeated idempotency key is held
     * against (C10.4): every part written as its length, a colon and the part,
     * a field left out as {@code -} and a field sent as {@code =} and its text,
     * so that two calls that differ never share a fingerprint, and a create
     * never shares one with an edit. An order is a last part, written only
     * where the call sends one, so that an edit without an order keeps the
     * fingerprint it had before the order was a field.
     */
    String fingerprint(String scope, String folder, String slug, String conflictToken) {
        StringBuilder text = new StringBuilder();
        for (String part : new String[] {"edit", scope, folder, slug, conflictToken, sent(title), sent(purpose),
                sent(summary)}) {
            text.append(part.length()).append(':').append(part);
        }
        order.map(slugs -> "=" + listed(slugs)).ifPresent(part -> text.append(part.length()).append(':').append(part));
        return text.toString();
    }

    /** The slugs of an order, each as its length, a colon and the slug. */
    private static String listed(List<String> slugs) {
        StringBuilder text = new StringBuilder();
        slugs.forEach(slug -> text.append(slug.length()).append(':').append(slug));
        return text.toString();
    }

    private static String sent(Optional<String> field) {
        return field.map(text -> "=" + text).orElse("-");
    }
}
