/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.adapter.rest;

import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The headers of a delivery from the attachment store (the sections concept,
 * section 21): {@code Repr-Digest} (RFC 9530) and the entity tag against the
 * known digests of the empty text and of {@code abc} (FIPS 180-2, appendix
 * B.1; their Base64 written here, not computed), {@code If-None-Match}
 * (RFC 9110 section 13.1.2), and {@code Content-Disposition} per type
 * (RFC 6266, RFC 8187): inline for the five raster formats and PDF alone.
 */
class AttachmentHeadersTest {

    private static final String EMPTY = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855";
    private static final String ABC = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";

    @Test
    void repr_digest_and_the_entity_tag_name_the_digest_of_the_object() {
        assertThat(AttachmentHeaders.reprDigest(EMPTY)).isEqualTo("sha-256=:47DEQpj8HBSa+/TImW+5JCeuQeRkm5NMpJWZG3hSuFU=:");
        assertThat(AttachmentHeaders.reprDigest(ABC)).isEqualTo("sha-256=:ungWv48Bz+pBQUDeXa4iI7ADYaOWF3qctBD/YfIAFa0=:");
        assertThat(AttachmentHeaders.etag(ABC)).isEqualTo("\"" + ABC + "\"");
    }

    @Test
    void if_none_match_matches_the_entity_tag_weak_or_strong_in_a_list_or_as_a_star() {
        String etag = "\"" + ABC + "\"";

        assertThat(AttachmentHeaders.matches(etag, etag)).isTrue();
        assertThat(AttachmentHeaders.matches("W/" + etag, etag)).isTrue();
        assertThat(AttachmentHeaders.matches("\"other\", " + etag, etag)).isTrue();
        assertThat(AttachmentHeaders.matches("*", etag)).isTrue();
        assertThat(AttachmentHeaders.matches("\"" + EMPTY + "\"", etag)).isFalse();
        assertThat(AttachmentHeaders.matches(ABC, etag)).as("the digest without quotes").isFalse();
        assertThat(AttachmentHeaders.matches(null, etag)).isFalse();
    }

    @Test
    void the_raster_formats_and_pdf_are_inline_and_every_other_type_an_attachment() {
        for (String inline : new String[] {"image/png", "image/jpeg", "image/gif", "image/webp", "image/avif",
                "application/pdf", "Image/PNG"}) {
            assertThat(AttachmentHeaders.disposition(inline, Optional.empty())).as(inline).isEqualTo("inline");
        }
        for (String attachment : new String[] {"image/svg+xml", "text/html", "text/plain; charset=utf-8",
                "application/octet-stream", "image/bmp", "application/xhtml+xml"}) {
            assertThat(AttachmentHeaders.disposition(attachment, Optional.empty())).as(attachment)
                .isEqualTo("attachment");
        }
    }

    @Test
    void the_file_name_is_given_in_ascii_and_in_percent_encoded_utf8() {
        assertThat(AttachmentHeaders.disposition("image/png", Optional.of("plan.png")))
            .isEqualTo("inline; filename=\"plan.png\"; filename*=UTF-8''plan.png");
        assertThat(AttachmentHeaders.disposition("image/svg+xml", Optional.of("Ä \"b\".svg")))
            .isEqualTo("attachment; filename=\"_ _b_.svg\"; filename*=UTF-8''%C3%84%20%22b%22.svg");
        assertThat(AttachmentHeaders.disposition("text/plain", Optional.of("x\"; filename=\"evil.html")))
            .as("a quote in the name ends neither filename nor the header")
            .isEqualTo("attachment; filename=\"x_; filename=_evil.html\"; filename*=UTF-8''x%22%3B%20filename%3D%22evil.html");
    }
}
