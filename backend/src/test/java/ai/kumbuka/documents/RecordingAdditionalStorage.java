/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents;

import ai.kumbuka.documents.domain.AdditionalStorage;
import ai.kumbuka.documents.domain.Membership;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Alternative;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * A test double of the additional storage (DEC-0060 C11), enabled by
 * {@link WithTestParts} alone: it keeps what each write handed it, by the
 * document, the section where a section owns the values, and the names of the
 * fields written. It holds no test.
 */
@Alternative
@ApplicationScoped
public class RecordingAdditionalStorage implements AdditionalStorage {

    /** One write as the storage took it: the document, the section if any, and the fields written, by name. */
    public record Taken(UUID document, Optional<UUID> section, Map<String, Optional<List<String>>> written) {
    }

    private static final List<Taken> TAKEN = new CopyOnWriteArrayList<>();

    /** What the writes handed the storage, in their order. */
    public static List<Taken> taken() {
        return List.copyOf(TAKEN);
    }

    @Override
    public void written(UUID scopeId, UUID document, Optional<UUID> section, List<Membership> members,
                        Map<String, Optional<List<String>>> written) {
        TAKEN.add(new Taken(document, section, Map.copyOf(written)));
    }
}
