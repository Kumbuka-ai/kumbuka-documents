/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.adapter.payload;

import ai.kumbuka.documents.domain.FolderView;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;
import java.util.Optional;

/**
 * A folder of a scope as the calls of the administration surface answer it
 * ({@code folder_create}, {@code folder_read}, {@code folder_withdraw},
 * {@code folder_restore}; REA-0002 S1): exactly {@code folder}, {@code title},
 * {@code purpose}, {@code withdrawn}, {@code created_at} and
 * {@code updated_at}. A member without a value is absent (C7.2): the folder
 * {@code default}, which has no row, answers {@code folder} and
 * {@code withdrawn} alone. Its conflict token travels in the header
 * {@code ETag} (C10.3), never in the body.
 *
 * @param folder    the selector of the folder
 * @param title     its title
 * @param purpose   its purpose
 * @param withdrawn whether it is withdrawn
 * @param createdAt when it was declared
 * @param updatedAt when it last changed
 */
public record FolderStatePayload(@JsonProperty("folder") String folder,
                                 @JsonProperty("title") Optional<String> title,
                                 @JsonProperty("purpose") Optional<String> purpose,
                                 @JsonProperty("withdrawn") boolean withdrawn,
                                 @JsonProperty("created_at") Optional<Instant> createdAt,
                                 @JsonProperty("updated_at") Optional<Instant> updatedAt) {

    /** The payload of {@code folder}. */
    public static FolderStatePayload of(FolderView folder) {
        return new FolderStatePayload(folder.folder(), folder.title(), folder.purpose(), folder.withdrawn(),
            folder.stored().map(FolderView.Stored::createdAt), folder.stored().map(FolderView.Stored::updatedAt));
    }
}
