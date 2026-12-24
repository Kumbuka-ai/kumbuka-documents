/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import java.nio.file.Path;
import java.util.Optional;

/**
 * An object a caller uploads into the attachment store of a scope, once its
 * bytes are spooled into a file of the service and its form is held
 * (REA-0001 S11, A4): the kind the service decided, the digest and the size
 * of the spooled bytes, the declared media type, and the original file name
 * where the caller named one.
 *
 * @param kind        the kind the service decided from the media type and the first bytes
 * @param sha256      the SHA-256 of the bytes, 64 lower-case hexadecimal digits
 * @param size        the number of bytes, from 1 to {@link #MAXIMUM}
 * @param contentType the declared media type, as the object's metadata keeps it
 * @param fileName    the original file name, where the caller named one
 * @param bytes       the file the bytes are spooled into; the caller of the upload deletes it
 */
public record AttachmentUpload(AttachmentKind kind, String sha256, long size, String contentType,
                               Optional<String> fileName, Path bytes) {

    /** The most bytes an object of the attachment store holds: 25 MiB (REA-0001 A4). */
    public static final int MAXIMUM = 25 * 1024 * 1024;
}
