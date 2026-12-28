/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import java.util.List;
import java.util.Optional;

/**
 * The schema version in force of a folder as an answer shows it (REA-0002
 * S2): its number, the version of the meta-schema it was checked against, and
 * its fields in the order of the declaration, each in the form of the body of
 * {@code folder_declare}, its target folders by the selectors their folders
 * carry at the time of the read, and with the version from which
 * {@code acyclic} holds where it holds.
 *
 * @param number            the number of the version in force
 * @param metaSchemaVersion the version of the meta-schema it was checked against
 * @param fields            its fields, in their order
 */
public record FolderSchemaView(long number, int metaSchemaVersion, List<Field> fields) {

    public FolderSchemaView {
        fields = List.copyOf(fields);
    }

    /**
     * A field of the version in force.
     *
     * @param declaration the field as a declaration names it, its target folders by their selectors
     * @param acyclicFrom the number of the schema version from which {@code acyclic} holds; empty where it does not
     */
    public record Field(FieldDeclaration declaration, Optional<Long> acyclicFrom) {
    }
}
