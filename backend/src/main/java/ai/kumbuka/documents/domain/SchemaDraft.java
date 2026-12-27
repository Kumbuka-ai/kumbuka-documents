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
 * What {@code folder_declare} declares (REA-0002 S1, S2): the whole intended
 * declaration of a folder, in its form as the adapter closed it -- its title,
 * its purpose, a new selector where the call renames the folder, and every
 * field in the order the declaration names them. A field the folder declared
 * before and the declaration leaves out is withdrawn in the schema version it
 * lays down. The title and the purpose take the bounds of a document's
 * ({@link DocumentDraft#TITLE_MAXIMUM}, {@link DocumentDraft#PURPOSE_MAXIMUM}).
 *
 * @param title    the title of the folder
 * @param purpose  the purpose of the folder
 * @param selector the new selector, where the call sends one, in the selector grammar and none of the reserved ones
 * @param fields   the fields, at most {@link #FIELDS_MAXIMUM}, each name once
 */
public record SchemaDraft(String title, String purpose, Optional<String> selector, List<FieldDeclaration> fields) {

    /** The most fields a declaration takes. */
    public static final int FIELDS_MAXIMUM = 200;

    public SchemaDraft {
        fields = List.copyOf(fields);
    }
}
