/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.surface;

import ai.kumbuka.documents.domain.SchemaDraft;

import java.util.Optional;

/**
 * The arguments of {@code folder_declare}, in their form (REA-0002 S1, S2):
 * the scope and the folder of the path, the declaration of the body, and the
 * conflict token of the header {@code If-Match} (C10.3).
 *
 * @param scope         the name of the scope, in its grammar
 * @param folder        the selector of the folder, in its grammar
 * @param draft         the declaration: title, purpose, a new selector where sent, and the fields
 * @param conflictToken the conflict token, where the call sends one
 */
public record FolderDeclaring(String scope, String folder, SchemaDraft draft, Optional<String> conflictToken) {
}
