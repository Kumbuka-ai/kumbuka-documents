/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

/**
 * What {@code folder_declare} answers (REA-0002 S2): the folder as it then
 * stands, with its schema version in force, and whether the declaration
 * changed anything -- a new schema version, the title, the purpose or the
 * selector. A declaration that changes nothing writes nothing.
 *
 * @param folder  the folder as it stands after the declaration
 * @param changed whether the declaration wrote anything
 */
public record FolderDeclared(FolderView folder, boolean changed) {
}
