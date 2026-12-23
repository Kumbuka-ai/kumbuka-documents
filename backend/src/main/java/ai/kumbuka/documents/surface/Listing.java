/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.surface;

import java.util.List;
import java.util.Optional;

/**
 * One page of a listing (C9.2): the answers about its documents or its
 * sections, the cursor of the next page, empty on the last, and the count of
 * every page where the call asks for it.
 *
 * @param objects    the answers, in the order asked for
 * @param nextCursor the cursor of the next page; empty on the last page, which is how a caller learns it is the last
 * @param count      how many objects the listing selects over all pages; empty where the call does not ask
 */
public record Listing(List<Answer> objects, Optional<String> nextCursor, Optional<Long> count) {

    public Listing {
        objects = List.copyOf(objects);
    }
}
