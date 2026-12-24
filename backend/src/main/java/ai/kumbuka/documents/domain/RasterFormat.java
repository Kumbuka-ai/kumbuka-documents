/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Optional;

/**
 * The five raster formats an object of the attachment store may be stored as
 * an image (the sections concept, section 21), each by its media type and the
 * signature its first bytes carry. An object declared as one of them is an
 * image only where its first bytes carry that signature; every other medium,
 * SVG and PDF among them, is a file ({@link AttachmentKind}).
 */
public enum RasterFormat {

    /** PNG: the eight bytes {@code 89 50 4E 47 0D 0A 1A 0A}. */
    PNG("image/png"),

    /** JPEG: the start-of-image marker {@code FF D8} and the {@code FF} of the next marker. */
    JPEG("image/jpeg"),

    /** GIF: {@code GIF87a} or {@code GIF89a}. */
    GIF("image/gif"),

    /** WebP: a RIFF container, {@code RIFF} at byte 0 and {@code WEBP} at byte 8. */
    WEBP("image/webp"),

    /**
     * AVIF: an ISO base media file whose first box is {@code ftyp} and names
     * the brand {@code avif} or {@code avis}, as its major brand or as one of
     * its compatible brands.
     */
    AVIF("image/avif");

    /** How many of the first bytes of an object the signatures are read from. */
    public static final int HEAD = 256;

    private static final byte[] PNG_SIGNATURE = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A};
    private static final byte[] JPEG_SIGNATURE = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF};
    private static final int BOX_HEADER = 8;
    private static final int FIRST_COMPATIBLE_BRAND = 16;
    private static final int BRAND = 4;

    private final String mediaType;

    RasterFormat(String mediaType) {
        this.mediaType = mediaType;
    }

    /** Its media type, in lower case. */
    public String mediaType() {
        return mediaType;
    }

    /** The raster format of the media type {@code essence}, type and subtype in lower case; empty for any other. */
    public static Optional<RasterFormat> of(String essence) {
        return Arrays.stream(values()).filter(format -> format.mediaType.equals(essence)).findFirst();
    }

    /** Whether {@code head}, the first bytes of an object, carries the signature of this format. */
    public boolean signs(byte[] head) {
        return switch (this) {
            case PNG -> startsWith(head, 0, PNG_SIGNATURE);
            case JPEG -> startsWith(head, 0, JPEG_SIGNATURE);
            case GIF -> startsWith(head, 0, ascii("GIF87a")) || startsWith(head, 0, ascii("GIF89a"));
            case WEBP -> startsWith(head, 0, ascii("RIFF")) && startsWith(head, BOX_HEADER, ascii("WEBP"));
            case AVIF -> avif(head);
        };
    }

    /**
     * Whether the first box of {@code head} is {@code ftyp} and names
     * {@code avif} or {@code avis} among its brands, read within the box and
     * within {@code head}.
     */
    private static boolean avif(byte[] head) {
        if (head.length < FIRST_COMPATIBLE_BRAND || !startsWith(head, BRAND, ascii("ftyp"))) {
            return false;
        }
        long size = ((head[0] & 0xFFL) << 24) | ((head[1] & 0xFFL) << 16) | ((head[2] & 0xFFL) << 8) | (head[3] & 0xFFL);
        if (size < FIRST_COMPATIBLE_BRAND) {
            return false;
        }
        if (brand(head, BOX_HEADER)) {
            return true;
        }
        long end = Math.min(size, head.length);
        for (int at = FIRST_COMPATIBLE_BRAND; at + BRAND <= end; at += BRAND) {
            if (brand(head, at)) {
                return true;
            }
        }
        return false;
    }

    private static boolean brand(byte[] head, int at) {
        return startsWith(head, at, ascii("avif")) || startsWith(head, at, ascii("avis"));
    }

    private static boolean startsWith(byte[] head, int at, byte[] signature) {
        if (head.length < at + signature.length) {
            return false;
        }
        return Arrays.equals(head, at, at + signature.length, signature, 0, signature.length);
    }

    private static byte[] ascii(String text) {
        return text.getBytes(StandardCharsets.US_ASCII);
    }
}
