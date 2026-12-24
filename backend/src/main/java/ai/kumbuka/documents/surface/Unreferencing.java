/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.surface;

import ai.kumbuka.documents.domain.UnreferencedCursor;

import java.util.Optional;

/**
 * The arguments of a query of the unreferenced objects of the attachment store
 * of a scope, in their form (REA-0001 S11): the scope of the path, the page
 * size and the cursor, its own form read, its bindings not yet held.
 *
 * @param scope the name of the scope, in its grammar
 * @param size  the page size, 1 to 200
 * @param after the cursor of the page before; empty for the first page
 */
public record Unreferencing(String scope, int size, Optional<UnreferencedCursor> after) {
}
