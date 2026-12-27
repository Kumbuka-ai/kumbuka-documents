/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.surface;

import java.util.Optional;

/**
 * The arguments of {@code folder_read}, {@code folder_withdraw} and
 * {@code folder_restore}, in their form (REA-0002 S1): the scope and the
 * folder of the path, and for a withdrawal and a restore the conflict token of
 * the header {@code If-Match} (C10.3), which a read takes none of.
 *
 * @param scope         the name of the scope, in its grammar
 * @param folder        the selector of the folder, in its grammar
 * @param conflictToken the conflict token, where the call sends one
 */
public record FolderAddressing(String scope, String folder, Optional<String> conflictToken) {
}
