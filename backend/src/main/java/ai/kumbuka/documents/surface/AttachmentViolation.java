/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.surface;

/**
 * What is wrong with an upload into the attachment store, each refused with
 * the code of the contract and a message of its own that states it, beside
 * the first message of the code (C8.7, C12.2).
 */
public enum AttachmentViolation {

    /** {@code Content-Type} absent, or no media type in its form. */
    CONTENT_TYPE(RefusalCode.HEADER_INVALID),

    /** {@code Content-Disposition} not {@code attachment} with one file name in its form. */
    FILE_NAME(RefusalCode.HEADER_INVALID),

    /** No byte in the body. */
    EMPTY(RefusalCode.ARGUMENT_INVALID),

    /** A raster format declared, and the first bytes without its signature. */
    SIGNATURE(RefusalCode.ARGUMENT_INVALID),

    /** More bytes than an object of the store holds (REA-0001 A4). */
    OVERSIZE(RefusalCode.BODY_OVERSIZE);

    private final RefusalCode code;

    AttachmentViolation(RefusalCode code) {
        this.code = code;
    }

    /** The code the violation is refused with. */
    public RefusalCode code() {
        return code;
    }
}
