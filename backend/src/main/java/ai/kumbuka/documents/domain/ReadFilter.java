/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * The read filter of the values of the declared fields (DEC-0060 C11): a part
 * replaceable at build time, which every read of the values of a document
 * that carries a schema version, and of the values of each of its sections,
 * passes them through -- every answer that shows them ({@link DocumentView},
 * {@link SectionView}, the rows of an outline and of a full document) and the
 * export; a document without a schema version holds no value, nor do its
 * sections, and nothing is read or filtered for them. It is asked too, before
 * the statement of a page of {@code query} is read, whether the caller may
 * filter by each declared field the filter names ({@link #filterable}). The
 * community default, {@link CommunityReadFilter}, passes every value and
 * admits every field; another edition may replace it.
 */
public interface ReadFilter {

    /**
     * The values a reader is shown of the document {@code document} of the
     * scope {@code scopeId}, or of its section {@code section} where one is
     * given, from {@code values}, the values of that owner by field name in
     * their answer form, in the order of {@code members}.
     *
     * @param scopeId  the scope of the document
     * @param document the identity of the document, which owns the values or whose section does
     * @param section  the identity of the section that owns the values; empty where the document does
     * @param members  the fields of the schema version the document carries
     * @param values   the values as read, by field name
     */
    Map<String, Object> filter(UUID scopeId, UUID document, Optional<UUID> section, List<Membership> members,
                               Map<String, Object> values);

    /**
     * Whether the caller may filter the query of the scope {@code scopeId} by
     * the declared field {@code field}, which the filter names under
     * {@code path} -- {@code filter.values.<field>} or
     * {@code filter.document.values.<field>} --: asked once for each field and
     * path the filter names, after its fields are resolved and before any statement
     * of the page or the count is read. An implementation that does not
     * admit the field refuses here with a refusal of the service
     * ({@link DocumentsException}) that names {@code path} and no value -- a
     * duty of the implementation, which the service does not check; it hands
     * the method the field and the path alone, no value of the filter. The
     * default admits every field, as the community edition does; a default
     * method, so that every implementation written before it stays one.
     *
     * @param scopeId the scope the query reads
     * @param field   the declared field, as the filter resolved it against the folder
     * @param path    the path a refusal names the field by
     */
    default void filterable(UUID scopeId, QueryField field, String path) {
        // The community edition admits every declared field to the filter.
    }
}
