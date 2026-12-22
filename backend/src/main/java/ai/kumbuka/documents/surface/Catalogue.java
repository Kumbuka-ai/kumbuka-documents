/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.surface;

import ai.kumbuka.documents.domain.FolderView;

import java.util.List;
import java.util.Optional;

/**
 * One page of the catalogue of a scope ({@code digest}, REA-0001 S8): the
 * name of the scope, its folders on the first page, the answers about its
 * live documents in the form of a listing entry (C6.1), how many documents
 * follow, and the cursor of the next page where any follow.
 *
 * @param scope      the name of the scope; no address, since a read takes none of a scope (C6.4)
 * @param folders    the folders of the scope, by selector; present on the first page alone
 * @param documents  the answers about the documents of the page, by folder and slug
 * @param remaining  how many documents follow the page
 * @param nextCursor the cursor of the next page; present exactly where {@code remaining} is above 0
 */
public record Catalogue(String scope, Optional<List<FolderView>> folders, List<Answer> documents, long remaining,
                        Optional<String> nextCursor) {

    public Catalogue {
        folders = folders.map(List::copyOf);
        documents = List.copyOf(documents);
    }
}
