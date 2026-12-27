/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import java.util.UUID;

/**
 * A folder of a scope as a declaration resolves a target folder by it, and
 * an answer names a target folder by it: its identity, the selector it
 * carries and whether it is withdrawn, read as values by one statement at the
 * moment of the read, never from an entity a persistence context may hold
 * from earlier in the transaction.
 *
 * @param id        the identity of the folder row
 * @param selector  its selector at the moment of the read
 * @param withdrawn whether it is withdrawn at the moment of the read
 */
public record FolderKey(UUID id, String selector, boolean withdrawn) {
}
