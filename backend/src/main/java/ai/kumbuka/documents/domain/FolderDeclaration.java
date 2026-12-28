/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

/**
 * What {@code folder_create} answers (REA-0002 S1): the folder as it stands,
 * and whether this call created it or a repeated idempotency key answered the
 * folder its first call created (C10.4), which writes nothing. The
 * declaration of the schema of a folder is {@code folder_declare}
 * ({@link FolderDeclared}).
 *
 * @param folder  the folder as it stands
 * @param created whether this call laid its row down
 */
public record FolderDeclaration(FolderView folder, boolean created) {
}
