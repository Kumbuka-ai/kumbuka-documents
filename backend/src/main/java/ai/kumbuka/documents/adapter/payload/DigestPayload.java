/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.adapter.payload;

import ai.kumbuka.documents.domain.FolderView;
import ai.kumbuka.documents.surface.Catalogue;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;
import java.util.Optional;

/**
 * The catalogue of a scope, the answer of {@code digest} on both surfaces
 * (REA-0001 S8): exactly {@code scope}, {@code folders}, {@code documents},
 * {@code remaining} and {@code next_cursor}, a form of its own and no page of
 * a listing (ADR-0049 C1), since it carries the folders and the rest beside
 * the documents. A member without a value is absent (C7.2): {@code folders}
 * on every page after the first, {@code next_cursor} on the last.
 *
 * @param scope      the name of the scope
 * @param folders    the folders of the scope, by selector ascending, withdrawn ones among them; on the
 *                   first page alone
 * @param documents  the documents of the page, each in the form of a listing entry (C6.1)
 * @param remaining  how many documents follow the page; 0 on the last
 * @param nextCursor the cursor of the next page; present exactly where {@code remaining} is above 0
 */
public record DigestPayload(@JsonProperty("scope") String scope,
                            @JsonProperty("folders") Optional<List<FolderPayload>> folders,
                            @JsonProperty("documents") List<DocumentPayload> documents,
                            @JsonProperty("remaining") long remaining,
                            @JsonProperty("next_cursor") Optional<String> nextCursor) {

    /** The payload of a page of the catalogue. */
    public static DigestPayload of(Catalogue catalogue) {
        return new DigestPayload(catalogue.scope(),
            catalogue.folders().map(folders -> folders.stream().map(FolderPayload::of).toList()),
            catalogue.documents().stream().map(DocumentPayload::of).toList(), catalogue.remaining(),
            catalogue.nextCursor());
    }

    /**
     * A folder of the scope: its selector, its title and purpose where the
     * scope carries a row for it, without one both absent (C7.2), and whether
     * it is withdrawn, false for {@code default}. No conflict token, no time
     * and no count: those are the administration surface's.
     *
     * @param folder    the selector of the folder
     * @param title     its title
     * @param purpose   its purpose
     * @param withdrawn whether it is withdrawn
     */
    public record FolderPayload(@JsonProperty("folder") String folder,
                                @JsonProperty("title") Optional<String> title,
                                @JsonProperty("purpose") Optional<String> purpose,
                                @JsonProperty("withdrawn") boolean withdrawn) {

        static FolderPayload of(FolderView folder) {
            return new FolderPayload(folder.folder(), folder.title(), folder.purpose(), folder.withdrawn());
        }
    }
}
