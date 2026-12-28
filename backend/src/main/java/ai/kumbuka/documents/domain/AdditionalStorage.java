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
 * The additional storage of the values of the declared fields (DEC-0060
 * C11): a part replaceable at build time, which every create, edit, raise or
 * write that changes a value hands what it changed, in the transaction of the write,
 * once the rows of V10 are written; a call whose values change nothing hands
 * it nothing. The community default, {@link CommunityAdditionalStorage}, stores
 * nothing; another edition may replace it.
 */
public interface AdditionalStorage {

    /**
     * Takes the fields a create, an edit or a raise wrote on the document
     * {@code document} of the scope {@code scopeId}, or a write on its section
     * {@code section}: by field name, the elements as stored, or empty for a
     * field whose value the call removed. Called only where the call changed
     * a value.
     *
     * @param scopeId  the scope of the document
     * @param document the identity of the document, which owns the values or whose section does
     * @param section  the identity of the section that owns the values; empty where the document does
     * @param members  the fields of the schema version the document carries after the call
     * @param written  the fields written, by name: their stored elements, or empty for a removed value
     */
    void written(UUID scopeId, UUID document, Optional<UUID> section, List<Membership> members,
                 Map<String, Optional<List<String>>> written);
}
