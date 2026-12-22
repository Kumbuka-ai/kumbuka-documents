/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * The row of one section in the outline of its document (the concept of
 * sections, section 6), read without its body: its slug, its title, the size
 * of its body in bytes of UTF-8 as the store counts it, its availability and
 * its version, and the tags attached to the section itself, which the
 * outline reads for the whole page at once. The availability is read as
 * stored with the end of the validity window, and the row shows it as
 * {@link Availability} computes it at the time of the read. The ordinal is its place in the outline; the row
 * does not show it, the order of the rows does.
 *
 * @param id           the internal identity of the section, which the tags of the page are read by
 * @param slug         the slug of the section
 * @param title        its title
 * @param ordinal      its place in the outline
 * @param size         the size of its body, in bytes of UTF-8
 * @param availability its availability as stored
 * @param validUntil   the end of its validity window; empty where it has none
 * @param version      its version
 */
public record SectionLine(UUID id, String slug, String title, long ordinal, long size, String availability,
                          Optional<Instant> validUntil, long version) {

    /**
     * The members of the row at {@code now}, the time of the read, in their
     * order, without the body, with the tokens attached to the section,
     * {@code tags}, in any order.
     */
    Map<String, Object> fields(Instant now, List<String> tags) {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("slug", slug);
        fields.put("title", title);
        fields.put("size", size);
        fields.put("availability", Availability.at(availability, validUntil, now));
        fields.put("version", version);
        fields.put("tags", TagAttachment.inByteOrder(tags));
        return fields;
    }
}
