/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import java.util.Optional;

/**
 * What a read of the edges of a document or a section asks for
 * ({@code include=refs}, REA-0001 S8).
 *
 * @param folder  the folder of the document
 * @param slug    the slug of the document
 * @param section the slug of the section; empty where the read is of the document
 * @param address the complete address of the object read, which an incoming edge names as its target
 * @param after   the cursor of the page before, where the call sends one
 */
public record EdgeRequest(String folder, String slug, Optional<String> section, String address,
                          Optional<EdgeCursor> after) {
}
