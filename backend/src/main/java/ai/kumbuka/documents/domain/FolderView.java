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
 * A folder as the catalogue of a scope shows it (REA-0001 S8): its selector,
 * and its title and purpose where the scope carries a row for it
 * ({@link Folder}); without a row both are absent (C7.2).
 *
 * @param folder  the selector of the folder
 * @param title   its title; empty where the scope carries no row for it
 * @param purpose its purpose; empty where the scope carries no row for it
 */
public record FolderView(String folder, Optional<String> title, Optional<String> purpose) {

    /** The folder {@code selector}, with the title and the purpose of {@code row} where there is one. */
    static FolderView of(String selector, Optional<Folder> row) {
        return new FolderView(selector, row.map(Folder::title), row.map(Folder::purpose));
    }
}
