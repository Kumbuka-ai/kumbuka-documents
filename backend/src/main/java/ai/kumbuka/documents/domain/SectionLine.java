/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The row of one section in the outline of its document (the concept of
 * sections, section 6), read without its body: its slug, its title, the size
 * of its body in bytes of UTF-8 as the store counts it, its stored
 * availability and its version. The ordinal is its place in the outline; the
 * row does not show it, the order of the rows does.
 *
 * @param slug         the slug of the section
 * @param title        its title
 * @param ordinal      its place in the outline
 * @param size         the size of its body, in bytes of UTF-8
 * @param availability its availability as stored
 * @param version      its version
 */
public record SectionLine(String slug, String title, long ordinal, long size, String availability, long version) {

    /** The members of the row, in their order, without the body. */
    Map<String, Object> fields() {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("slug", slug);
        fields.put("title", title);
        fields.put("size", size);
        fields.put("availability", availability);
        fields.put("version", version);
        return fields;
    }
}
