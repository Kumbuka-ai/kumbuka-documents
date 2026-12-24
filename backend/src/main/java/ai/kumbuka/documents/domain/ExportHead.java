/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import java.time.Instant;
import java.util.UUID;

/**
 * The head of a document a page of the selection of an export found: what the
 * run needs to read its unit and to read the next page after it.
 *
 * @param id        the document
 * @param folder    its folder
 * @param slug      its slug
 * @param createdAt when it was laid down
 */
public record ExportHead(UUID id, String folder, String slug, Instant createdAt) {
}
