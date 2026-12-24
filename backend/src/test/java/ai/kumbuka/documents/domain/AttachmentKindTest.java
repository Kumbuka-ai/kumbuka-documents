/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The kind of an object of the attachment store, decided by the service from
 * the declared media type and the first bytes (the sections concept, section
 * 21): an image for each of the five raster formats whose signature the bytes
 * carry, none where they do not carry it, a file for every other type, SVG,
 * PDF and HTML among them. The signatures are written here from the
 * specifications of the formats: PNG (ISO/IEC 15948, 5.2), JPEG (ITU T.81,
 * the SOI marker), GIF (GIF89a, the header), WebP (the RIFF container of
 * RFC 9649) and AVIF (the ftyp box of ISO/IEC 14496-12 with the brand
 * {@code avif} of the AV1 image file format).
 */
class AttachmentKindTest {

    private static final byte[] PNG = {(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 0x0D};
    private static final byte[] JPEG = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0, 0x10, 'J', 'F'};
    private static final byte[] GIF = "GIF89a\u0001\u0000".getBytes(StandardCharsets.ISO_8859_1);
    private static final byte[] GIF87 = "GIF87a\u0001\u0000".getBytes(StandardCharsets.ISO_8859_1);
    private static final byte[] WEBP = "RIFF$\u0000\u0000\u0000WEBPVP8 ".getBytes(StandardCharsets.ISO_8859_1);
    private static final byte[] AVIF = {0, 0, 0, 0x1C, 'f', 't', 'y', 'p', 'a', 'v', 'i', 'f', 0, 0, 0, 0,
        'a', 'v', 'i', 'f', 'm', 'i', 'f', '1', 'm', 'i', 'a', 'f'};
    private static final byte[] AVIF_COMPATIBLE = {0, 0, 0, 0x18, 'f', 't', 'y', 'p', 'm', 'i', 'f', '1', 0, 0, 0, 0,
        'm', 'i', 'a', 'f', 'a', 'v', 'i', 'f'};
    private static final byte[] HEIC = {0, 0, 0, 0x18, 'f', 't', 'y', 'p', 'h', 'e', 'i', 'c', 0, 0, 0, 0,
        'm', 'i', 'f', '1', 'h', 'e', 'i', 'c'};
    private static final byte[] TEXT = "<svg xmlns=\"http://www.w3.org/2000/svg\"/>".getBytes(StandardCharsets.UTF_8);

    @Test
    void each_raster_format_is_an_image_where_its_first_bytes_carry_its_signature() {
        assertThat(AttachmentKind.of("image/png", PNG)).contains(AttachmentKind.IMAGE);
        assertThat(AttachmentKind.of("image/jpeg", JPEG)).contains(AttachmentKind.IMAGE);
        assertThat(AttachmentKind.of("image/gif", GIF)).contains(AttachmentKind.IMAGE);
        assertThat(AttachmentKind.of("image/gif", GIF87)).contains(AttachmentKind.IMAGE);
        assertThat(AttachmentKind.of("image/webp", WEBP)).contains(AttachmentKind.IMAGE);
        assertThat(AttachmentKind.of("image/avif", AVIF)).contains(AttachmentKind.IMAGE);
        assertThat(AttachmentKind.of("image/avif", AVIF_COMPATIBLE)).as("avif as a compatible brand")
            .contains(AttachmentKind.IMAGE);
    }

    @Test
    void each_raster_format_is_refused_where_its_first_bytes_do_not_carry_its_signature() {
        assertThat(AttachmentKind.of("image/png", JPEG)).isEmpty();
        assertThat(AttachmentKind.of("image/jpeg", PNG)).isEmpty();
        assertThat(AttachmentKind.of("image/gif", WEBP)).isEmpty();
        assertThat(AttachmentKind.of("image/webp", GIF)).isEmpty();
        assertThat(AttachmentKind.of("image/avif", HEIC)).as("an ftyp box without the brand avif").isEmpty();
        assertThat(AttachmentKind.of("image/png", TEXT)).isEmpty();
        assertThat(AttachmentKind.of("image/png", new byte[] {(byte) 0x89, 0x50})).as("fewer bytes than the signature")
            .isEmpty();
        assertThat(AttachmentKind.of("image/webp", "RIFF$\u0000\u0000\u0000WAVE".getBytes(
            StandardCharsets.ISO_8859_1))).as("a RIFF container of another format").isEmpty();
    }

    @Test
    void every_other_type_is_a_file_whatever_its_bytes() {
        assertThat(AttachmentKind.of("image/svg+xml", TEXT)).contains(AttachmentKind.FILE);
        assertThat(AttachmentKind.of("application/pdf", "%PDF-1.7".getBytes(StandardCharsets.US_ASCII)))
            .contains(AttachmentKind.FILE);
        assertThat(AttachmentKind.of("text/html", PNG)).as("bytes of a PNG declared as HTML")
            .contains(AttachmentKind.FILE);
    }

    @Test
    void a_path_spells_two_kinds_and_export_is_none_of_them() {
        assertThat(AttachmentKind.parse("image")).contains(AttachmentKind.IMAGE);
        assertThat(AttachmentKind.parse("file")).contains(AttachmentKind.FILE);
        assertThat(AttachmentKind.parse("export")).isEqualTo(Optional.empty());
        assertThat(AttachmentKind.parse("Image")).isEmpty();
    }
}
