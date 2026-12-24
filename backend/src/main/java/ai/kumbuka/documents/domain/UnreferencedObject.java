/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import java.time.Instant;

/**
 * An object of the attachment store that no section of its scope names, as a
 * listing of the store names it (REA-0001 S11): no metadata request is made
 * for it, so its media type and its original file name are not known here.
 *
 * @param kind         its kind
 * @param sha256       its SHA-256, 64 lower-case hexadecimal digits
 * @param size         its number of bytes, as the listing names it
 * @param lastModified when the store last wrote it, as the listing names it
 */
public record UnreferencedObject(AttachmentKind kind, String sha256, long size, Instant lastModified) {
}
