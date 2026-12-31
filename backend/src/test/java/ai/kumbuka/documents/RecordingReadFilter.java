/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents;

import ai.kumbuka.documents.domain.DocumentsException;
import ai.kumbuka.documents.domain.Membership;
import ai.kumbuka.documents.domain.QueryField;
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
 * test names from every reader, and passes every other value; and it refuses
 * the filter of query by the fields a test names, as an edition that keeps a
 * field out of the filter does, with {@code ARGUMENT_INVALID} naming the path
 * of the field and no value. It holds no test.
 */
@Alternative
@ApplicationScoped
public class RecordingReadFilter implements ReadFilter {

    private static final Set<String> HIDDEN = ConcurrentHashMap.newKeySet();
    private static final Set<String> UNFILTERABLE = ConcurrentHashMap.newKeySet();
    private static final AtomicInteger CALLS = new AtomicInteger();

    /** Hides the field {@code name} from every reader until {@link #reset}. */
    public static void hide(String name) {
        HIDDEN.add(name);
    }

    /** Refuses the filter of query by the field {@code name} until {@link #reset}. */
    public static void unfilterable(String name) {
        UNFILTERABLE.add(name);
    }

    /** Hides no field again and refuses no filter. */
    public static void reset() {
        HIDDEN.clear();
        UNFILTERABLE.clear();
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

    @Override
    public void filterable(UUID scopeId, QueryField field, String path) {
        if (UNFILTERABLE.contains(field.name())) {
            throw DocumentsException.offenders(DocumentsException.Reason.ARGUMENT_INVALID, List.of(path));
        }
    }
}
