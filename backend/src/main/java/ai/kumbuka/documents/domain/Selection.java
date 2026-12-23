/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import java.util.Objects;
import java.util.Optional;

/**
 * What a query answers (REA-0001 S8): one page of the objects of its target --
 * documents or sections -- its folder and its filter select, and, where the
 * call asks for it, how many they are over all pages.
 *
 * @param page  the page, and where the listing goes on
 * @param count the number of objects the folder and the filter select over all pages; empty where the
 *              call does not ask
 * @param <T>   what the query lists
 */
public record Selection<T>(Page<T> page, Optional<Long> count) {

    public Selection {
        Objects.requireNonNull(page, "page");
        Objects.requireNonNull(count, "count");
    }
}
