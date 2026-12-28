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
import java.util.UUID;

/**
 * The read filter of the values of the declared fields (DEC-0060 C11): a part
 * replaceable at build time, which every read of the values of a document
 * that carries a schema version passes them through -- {@code read}, the
 * answers of {@code create}, {@code edit} and {@code derive}, the document a
 * stale token is answered with, and the export; a document without a schema
 * version holds no value, and nothing is read or filtered for it. The community default,
 * {@link CommunityReadFilter}, passes every value; another edition may replace
 * it.
 */
public interface ReadFilter {

    /**
     * The values a reader is shown of the document {@code document} of the
     * scope {@code scopeId}, from {@code values}, its values by field name in
     * their answer form, in the order of {@code members}.
     *
     * @param scopeId  the scope of the document
     * @param document the identity of the document
     * @param members  the fields of the schema version the document carries
     * @param values   its values as read, by field name
     */
    Map<String, Object> filter(UUID scopeId, UUID document, List<Membership> members, Map<String, Object> values);
}
