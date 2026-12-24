/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import java.util.Arrays;
import java.util.Optional;

/**
 * The kind of an object of the attachment store, which the service decides
 * from the declared media type and the first bytes of the object, never from a
 * file name or an argument of the caller (the sections concept, section 21):
 * {@code image} for one of the five raster formats whose first bytes carry its
 * signature ({@link RasterFormat}), {@code file} for every other medium, SVG
 * and PDF among them. The kind is the first segment of the object's key in its
 * bucket and the segment after the scope in its path.
 */
public enum AttachmentKind {

    /** A raster image: PNG, JPEG, GIF, WebP or AVIF, its signature checked. */
    IMAGE("image"),

    /** Every other medium. */
    FILE("file");

    private final String spelled;

    AttachmentKind(String spelled) {
        this.spelled = spelled;
    }

    /** The kind as a key and a path spell it. */
    public String spelled() {
        return spelled;
    }

    /** The kind a path spells as {@code spelled}; empty for every other segment, {@code export} among them. */
    public static Optional<AttachmentKind> parse(String spelled) {
        return Arrays.stream(values()).filter(kind -> kind.spelled.equals(spelled)).findFirst();
    }

    /**
     * The kind of an object of the media type {@code essence}, type and
     * subtype in lower case, whose first bytes are {@code head}: an image
     * where the type is a raster format and {@code head} carries its
     * signature, a file where the type is none; empty where the type is a
     * raster format and {@code head} does not carry its signature.
     */
    public static Optional<AttachmentKind> of(String essence, byte[] head) {
        return RasterFormat.of(essence)
            .map(format -> format.signs(head) ? Optional.of(IMAGE) : Optional.<AttachmentKind>empty())
            .orElse(Optional.of(FILE));
    }
}
