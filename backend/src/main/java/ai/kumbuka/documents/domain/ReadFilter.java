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
 * sections, and nothing is read or filtered for them. The community default,
 * {@link CommunityReadFilter}, passes every value; another edition may replace
 * it.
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
}
