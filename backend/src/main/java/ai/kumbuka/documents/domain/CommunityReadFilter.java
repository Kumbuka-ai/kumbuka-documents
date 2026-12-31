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
 * The read filter of the community edition (DEC-0060 C11): it passes every
 * value as read, and admits every declared field to the filter of
 * {@code query} by the default of {@link ReadFilter#filterable}. A default bean: an edition that filters brings its own
 * {@link ReadFilter} and this one stands down.
 */
@DefaultBean
@ApplicationScoped
public class CommunityReadFilter implements ReadFilter {

    @Override
    public Map<String, Object> filter(UUID scopeId, UUID document, Optional<UUID> section, List<Membership> members,
                                      Map<String, Object> values) {
        return values;
    }
}
