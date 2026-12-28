/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import org.jspecify.annotations.Nullable;

import java.util.Optional;
import java.util.UUID;

/**
 * A field definition as a check of a folder declaration reads it beside
 * another folder (REA-0002 S2, stage (e)): its identity, its folder, its
 * name, the name of its paired inverse, the schema version it arose with, and
 * the selector its folder carries at the moment of the read -- read as values
 * by one statement, never as an entity a persistence context may hold from
 * earlier.
 *
 * @param id        the identity of the definition
 * @param folderId  the folder it is a field of
 * @param name      its name
 * @param inverse   the name of its paired inverse; null for no pairing
 * @param createdIn the number of the schema version it arose with
 * @param selector  the selector of its folder at the moment of the read
 */
public record DefinedField(UUID id, UUID folderId, String name, @Nullable String inverse, long createdIn,
                           String selector) {

    /** The name of its paired inverse; empty for no pairing. */
    public Optional<String> paired() {
        return Optional.ofNullable(inverse);
    }
}
