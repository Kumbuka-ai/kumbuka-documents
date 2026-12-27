/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * A folder of a scope as an answer shows it, never its entity (C1.5): its
 * selector, its title and its purpose where the scope carries a row for it
 * ({@link Folder}), whether it is withdrawn, and, for a folder of a row, what
 * the row stores beside them ({@link Stored}). {@code default} without a row
 * has neither title nor purpose nor a stored part, and is never withdrawn
 * (C7.2). The catalogue of a scope ({@code digest}, REA-0001 S8) shows the
 * selector, the title, the purpose and {@code withdrawn}; {@code folder_read}
 * and the other calls of the administration surface show the stored part as
 * well.
 *
 * @param folder    the selector of the folder
 * @param title     its title; empty where the scope carries no row for it
 * @param purpose   its purpose; empty where the scope carries no row for it
 * @param withdrawn whether it is withdrawn; false for {@code default}
 * @param stored    what its row stores beside; empty where the folder is shown without its row
 */
public record FolderView(String folder, Optional<String> title, Optional<String> purpose, boolean withdrawn,
                         Optional<Stored> stored) {

    /**
     * What the row of a folder stores beside its selector, its title and its
     * purpose, as the administration surface shows it.
     *
     * @param id            its technical identity, which a log line names
     * @param createdAt     when it was declared
     * @param updatedAt     when it last changed
     * @param conflictToken the moment its conflict token names (C10.1)
     */
    public record Stored(UUID id, Instant createdAt, Instant updatedAt, Instant conflictToken) {

        /** The conflict token, as the answer carries it. */
        public String token() {
            return conflictToken.toString();
        }
    }

    /**
     * Its members beside its selector, in their order, as a refusal of a
     * stale conflict token carries them under {@code fields} (DEC-0041): the
     * title, the purpose, {@code withdrawn}, and the times of its row; a
     * member without a value is absent (C7.2).
     */
    public Map<String, Object> fields() {
        Map<String, Object> fields = new LinkedHashMap<>();
        title.ifPresent(text -> fields.put("title", text));
        purpose.ifPresent(text -> fields.put("purpose", text));
        fields.put("withdrawn", withdrawn);
        stored.ifPresent(row -> {
            fields.put("created_at", row.createdAt());
            fields.put("updated_at", row.updatedAt());
        });
        return fields;
    }

    /** The folder {@code default} as a scope has it without a row: open, no title, purpose or stored part. */
    static FolderView ofDefault() {
        return new FolderView(Folders.DEFAULT, Optional.empty(), Optional.empty(), false, Optional.empty());
    }

    /** The folder of {@code row}, with what its row stores. */
    static FolderView of(Folder row) {
        return new FolderView(row.selector(), Optional.of(row.title()), Optional.of(row.purpose()), row.withdrawn(),
            Optional.of(new Stored(row.id(), micros(row.createdAt()), micros(row.updatedAt()),
                micros(row.conflictToken()))));
    }

    /**
     * The folder {@code default} as the catalogue shows it: the title and the
     * purpose of {@code row} where the scope carries one, never withdrawn,
     * whatever the row says (a row of {@code default} can carry its settings
     * and makes it no second folder), no stored part.
     */
    static FolderView catalogued(Optional<Folder> row) {
        return new FolderView(Folders.DEFAULT, row.map(Folder::title), row.map(Folder::purpose), false,
            Optional.empty());
    }

    private static Instant micros(Instant instant) {
        return instant.truncatedTo(ChronoUnit.MICROS);
    }
}
