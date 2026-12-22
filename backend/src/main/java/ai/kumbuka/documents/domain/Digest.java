/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * One page of the catalogue of a scope ({@code digest}, REA-0001 S8): what
 * there is in the scope -- on the first page its folders, on every page its
 * live documents -- and how many documents follow the page.
 *
 * @param scope      the name of the scope
 * @param folders    the folders of the scope, by selector; present on the first page alone
 * @param documents  the live documents of the page, by folder and slug
 * @param remaining  how many live documents follow the page; 0 on the last, at least 1 where a cursor follows
 * @param nextCursor the cursor of the next page; present exactly where {@code remaining} is above 0
 */
public record Digest(String scope, Optional<List<FolderView>> folders, List<DocumentView> documents, long remaining,
                     Optional<String> nextCursor) {

    public Digest {
        folders = folders.map(List::copyOf);
        documents = List.copyOf(documents);
        Objects.requireNonNull(nextCursor, "nextCursor");
        if (nextCursor.isPresent() != remaining > 0) {
            throw new IllegalArgumentException("remaining and the cursor of the next page contradict each other");
        }
    }
}
