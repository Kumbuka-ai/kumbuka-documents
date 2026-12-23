/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.adapter.payload;

import ai.kumbuka.documents.surface.Listing;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;
import java.util.Optional;

/**
 * A page: exactly {@code {objects, next_cursor}} (C9.2, ADR-0049 C7 to C9),
 * each object in the form of an answer about one document or one section
 * (C6.1); beside them, on a page of a query, {@code omitted}, the names of
 * the members its selection left out of every object of the page, once for
 * the page and absent where it left out none (the concept of the documents,
 * section 6: "Any selection states what it omitted"), and {@code count} on
 * every page of a query that asks for it (REA-0001 S8).
 *
 * @param objects    the answers about the documents or the sections of the page
 * @param omitted    the names of the members the selection left out, in the order of the complete object; absent
 *                   where it left out none
 * @param nextCursor the cursor of the next page; absent on the last page, which is how a caller learns it is the last
 * @param count      how many objects the query selects over all pages; absent where the call does not ask
 */
public record PagePayload(@JsonProperty("objects") List<DocumentPayload> objects,
                          @JsonProperty("omitted") Optional<List<String>> omitted,
                          @JsonProperty("next_cursor") Optional<String> nextCursor,
                          @JsonProperty("count") Optional<Long> count) {

    /** The payload of a listing. */
    public static PagePayload of(Listing listing) {
        return new PagePayload(listing.objects().stream().map(DocumentPayload::of).toList(),
            listing.omitted().isEmpty() ? Optional.empty() : Optional.of(listing.omitted()), listing.nextCursor(),
            listing.count());
    }
}
