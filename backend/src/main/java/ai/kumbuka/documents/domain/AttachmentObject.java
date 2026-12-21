/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

/**
 * An object of the attachment store a section body names by its path,
 * {@code /attachments/<scope>/<kind>/<sha256>[/<file-name>]} (the sections
 * concept, section 21): its kind and its SHA-256 digest.
 *
 * @param kind   {@code image} or {@code file}
 * @param sha256 the digest, 64 lower-case hexadecimal digits
 */
public record AttachmentObject(String kind, String sha256) {
}
