/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import java.net.URI;
import java.util.Optional;

/**
 * An object of the attachment store as it stands, read from the store with
 * one metadata request (the sections concept, section 21): the store keeps
 * its metadata on the object alone, and the service keeps no table of them.
 *
 * @param kind        its kind
 * @param sha256      its SHA-256, 64 lower-case hexadecimal digits
 * @param size        its number of bytes
 * @param contentType its media type, as the upload that laid it down declared it
 * @param fileName    the original file name the upload that laid it down named, where it named one
 * @param target      where the read access of the store serves its bytes, which the service hands to the
 *                    proxy and never to a caller's answer body
 */
public record AttachmentView(AttachmentKind kind, String sha256, long size, String contentType,
                             Optional<String> fileName, URI target) {
}
