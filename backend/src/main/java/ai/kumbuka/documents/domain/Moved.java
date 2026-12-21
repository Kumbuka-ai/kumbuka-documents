/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * A former address of the scope and the current address its redirect leads to
 * (REA-0001 A1; the concept of sections, declarations and edges, section 13).
 *
 * <p>The rule of resolution, one for the read, the calls that change and the
 * edges: an object goes before a redirect. A document address names the
 * document that stands there, live or in the trash, else the redirect whose
 * former address it is. A section address under a document that stands names
 * the live section of that slug, else the redirect whose former address it is.
 * A section address under no document names the redirect whose former address
 * it is, else the redirect of its document, whose current address followed by
 * the slug of the section is the current address. One hop: a current address
 * is never looked up again as a former one, since a move collapses a chain.
 *
 * @param scope   the slug of the scope
 * @param former  the former address, as the call or the edge named it
 * @param current the current address
 */
public record Moved(String scope, DocumentPath former, DocumentPath current) {

    /**
     * The former addresses the rule looks up for {@code path}, the first the
     * one that goes first; none where an object stands at it.
     *
     * @param path the address
     * @param held what stands at it; empty where no document stands there
     */
    static List<String> candidates(DocumentPath path, Optional<Occupancy> held) {
        if (held.isPresent()) {
            return held.get() == Occupancy.DOCUMENT_ONLY ? List.of(path.text()) : List.of();
        }
        return path.section().isEmpty() ? List.of(path.text()) : List.of(path.text(), path.document().text());
    }

    /**
     * The current address of {@code path} by the rule, from the redirects
     * found for its candidates; empty where none leads anywhere.
     *
     * @param path      the address
     * @param held      what stands at it; empty where no document stands there
     * @param redirects the current address of every former address found, both within the scope
     */
    static Optional<DocumentPath> current(DocumentPath path, Optional<Occupancy> held,
                                          Map<String, String> redirects) {
        for (String former : candidates(path, held)) {
            String current = redirects.get(former);
            if (current == null) {
                continue;
            }
            return Optional.of(DocumentPath.within(former.equals(path.text()) ? current
                : current + "/" + path.section().orElseThrow()));
        }
        return Optional.empty();
    }
}
