/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

/**
 * What {@code folder_create} declares (REA-0002 S1): the selector of the
 * folder, its title and its purpose, in their form as the adapter closed it.
 * The title and the purpose take the bounds of a document's
 * ({@link DocumentDraft#TITLE_MAXIMUM}, {@link DocumentDraft#PURPOSE_MAXIMUM}).
 *
 * @param selector the selector, in the selector grammar and none of the reserved ones
 * @param title    the title
 * @param purpose  the purpose
 */
public record FolderDraft(String selector, String title, String purpose) {

    /**
     * The fingerprint of the call, which a repeated idempotency key is held
     * against (C10.4): the name of the call, the scope and the three values,
     * every part written as its length, a colon and the part, as the
     * fingerprint of the create of a document is written.
     */
    String fingerprint(String scope) {
        StringBuilder text = new StringBuilder();
        for (String part : new String[] {"folder_create", scope, selector, title, purpose}) {
            text.append(part.length()).append(':').append(part);
        }
        return text.toString();
    }
}
