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
 * The request of one page of the outline or of the full document of a
 * document (REA-0001 S8). The bounds of the page are the view's own; the
 * caller chooses no page size.
 *
 * @param projection the view asked for
 * @param after      the cursor the page before handed out; empty for the first page
 */
public record OutlineRequest(Projection projection, Optional<OutlineCursor> after) {
}
