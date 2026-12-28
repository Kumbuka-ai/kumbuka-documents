/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents;

import ai.kumbuka.documents.domain.Membership;
import ai.kumbuka.documents.domain.ReadFilter;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Alternative;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * A test double of the read filter (DEC-0060 C11), enabled by
 * {@link WithTestParts} alone: it counts its calls and hides the fields a
 * test names from every reader, and passes every other value. It holds no
 * test.
 */
@Alternative
@ApplicationScoped
public class RecordingReadFilter implements ReadFilter {

    private static final Set<String> HIDDEN = ConcurrentHashMap.newKeySet();
    private static final AtomicInteger CALLS = new AtomicInteger();

    /** Hides the field {@code name} from every reader until {@link #reset}. */
    public static void hide(String name) {
        HIDDEN.add(name);
    }

    /** Hides no field again. */
    public static void reset() {
        HIDDEN.clear();
    }

    /** How many times the service passed values through the filter. */
    public static int calls() {
        return CALLS.get();
    }

    @Override
    public Map<String, Object> filter(UUID scopeId, UUID document, Optional<UUID> section, List<Membership> members,
                                      Map<String, Object> values) {
        CALLS.incrementAndGet();
        Map<String, Object> shown = new LinkedHashMap<>(values);
        shown.keySet().removeAll(HIDDEN);
        return shown;
    }
}
