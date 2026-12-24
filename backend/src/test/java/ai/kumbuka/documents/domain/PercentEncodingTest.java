/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Percent-encoding in UTF-8 (RFC 3986 section 2.1), as the metadata of an
 * object and {@code filename*} carry a name: the unreserved characters stay,
 * every other byte is {@code %XX}; a text that is no such encoding decodes to
 * nothing.
 */
class PercentEncodingTest {

    @Test
    void every_byte_outside_the_unreserved_characters_is_encoded_and_decoded_back() {
        assertThat(PercentEncoding.encode("résumé 1.pdf")).isEqualTo("r%C3%A9sum%C3%A9%201.pdf");
        assertThat(PercentEncoding.encode("A-z_0.9~")).isEqualTo("A-z_0.9~");
        assertThat(PercentEncoding.decode("r%C3%A9sum%C3%A9%201.pdf")).contains("résumé 1.pdf");
        assertThat(PercentEncoding.decode("r%c3%a9")).as("lower-case hexadecimal digits").contains("ré");
    }

    @Test
    void a_text_that_is_no_percent_encoding_of_utf8_decodes_to_nothing() {
        assertThat(PercentEncoding.decode("a b")).as("a raw space").isEmpty();
        assertThat(PercentEncoding.decode("%2")).as("a cut escape").isEmpty();
        assertThat(PercentEncoding.decode("%ZZ")).as("no hexadecimal digits").isEmpty();
        assertThat(PercentEncoding.decode("%C3")).as("half a character of UTF-8").isEmpty();
        assertThat(PercentEncoding.decode("ä")).as("a character beyond ASCII").isEmpty();
    }
}
