/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import io.quarkus.arc.DefaultBean;
import jakarta.enterprise.context.ApplicationScoped;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * The additional storage of the community edition (DEC-0060 C11): it stores
 * nothing, since the rows of V10 hold every value. A default bean: an edition
 * that keeps more brings its own {@link AdditionalStorage} and this one stands
 * down.
 */
@DefaultBean
@ApplicationScoped
public class CommunityAdditionalStorage implements AdditionalStorage {

    @Override
    public void written(UUID scopeId, UUID document, Optional<UUID> section, List<Membership> members,
                        Map<String, Optional<List<String>>> written) {
        // the community edition keeps no value beside the rows of V10
    }
}
