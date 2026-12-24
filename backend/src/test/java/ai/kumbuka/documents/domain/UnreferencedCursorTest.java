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
import java.util.Base64;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The cursor of the query of the unreferenced objects of the attachment store
 * (REA-0001 S11; ADR-0049 C12, C16): opaque and versioned, read back as
 * written, bound to the tenant and the scope alone, carrying any key under
 * {@code file/} or {@code image/} of at most 1024 bytes in UTF-8 and without
 * U+0000, and no other, and a form of its own, which reads no
 * cursor of the catalogue and is read by none of its. The texts are written
 * here by hand, as a caller could send them.
 */
class UnreferencedCursorTest {

    private static final UUID TENANT = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final UUID OTHER_TENANT = UUID.fromString("00000000-0000-4000-8000-000000000002");
    private static final String DIGEST = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";
    private static final String HEAD = "a2|00000000-0000-4000-8000-000000000001|probe-documents|";

    @Test
    void a_written_cursor_reads_back_as_itself_and_shows_no_part_in_clear() {
        UnreferencedCursor cursor = new UnreferencedCursor(TENANT, "probe-documents", "image/" + DIGEST);

        String text = cursor.write();

        assertThat(UnreferencedCursor.read(text)).isEqualTo(cursor);
        assertThat(UnreferencedCursor.read(encode(HEAD + "file/" + DIGEST)).lastKey()).isEqualTo("file/" + DIGEST);
        assertThat(text).doesNotContain("probe-documents").doesNotContain(DIGEST).matches("[A-Za-z0-9_-]+");
    }

    @Test
    void a_cursor_belongs_to_the_query_of_its_tenant_and_scope_alone() {
        UnreferencedCursor cursor = UnreferencedCursor.read(encode(HEAD + "file/" + DIGEST));

        assertThat(cursor.belongsTo(TENANT, "probe-documents")).isTrue();
        assertThat(cursor.belongsTo(OTHER_TENANT, "probe-documents")).as("another tenant").isFalse();
        assertThat(cursor.belongsTo(TENANT, "locked-documents")).as("another scope").isFalse();
    }

    @Test
    void a_text_of_another_version_or_with_a_part_missing_or_a_nul_is_no_cursor() {
        for (String text : new String[] {
            "not base64 at all!",
            "",
            encode("a1|00000000-0000-4000-8000-000000000001|probe-documents|file/" + DIGEST),
            encode("a3|00000000-0000-4000-8000-000000000001|probe-documents|file/" + DIGEST),
            encode("g1|00000000-0000-4000-8000-000000000001|probe-documents|file/" + DIGEST),
            encode("a2|no-uuid|probe-documents|file/" + DIGEST),
            encode("a2|00000000-0000-4000-8000-000000000001||file/" + DIGEST),
            encode("a2|00000000-0000-4000-8000-000000000001|probe-documents"),
            encode(HEAD),
            encode("a2|00000000-0000-4000-8000-000000000001|probe\u0000documents|file/" + DIGEST),
            encode(HEAD + "file/" + DIGEST.substring(0, 63) + "\u0000"),
            encode(HEAD + "file/z\u0000")}) {
            assertThatThrownBy(() -> UnreferencedCursor.read(text)).as(text)
                .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void a_cursor_carries_any_key_under_the_two_kinds_up_to_1024_bytes_a_bar_among_its_characters() {
        for (String key : new String[] {
            "file/" + DIGEST.toUpperCase(java.util.Locale.ROOT),
            "file/" + DIGEST.substring(1),
            "file/" + DIGEST + "0",
            "file/" + DIGEST + "/name.txt",
            "file/z9999",
            "file/!0000",
            "file/" + DIGEST + "|more|parts",
            "image/" + "\u00e9".repeat(509),
            "file/" + "a".repeat(1019)}) {
            UnreferencedCursor cursor = new UnreferencedCursor(TENANT, "probe-documents", key);
            assertThat(UnreferencedCursor.read(cursor.write()).lastKey()).as(key).isEqualTo(key);
            assertThat(UnreferencedCursor.read(encode(HEAD + key)).lastKey()).as(key).isEqualTo(key);
        }
    }

    @Test
    void a_cursor_whose_key_lies_outside_the_two_kinds_or_beyond_1024_bytes_is_no_cursor() {
        for (String key : new String[] {
            "export/x",
            "export/" + DIGEST,
            "exports/" + DIGEST,
            "files/" + DIGEST,
            "image",
            "file",
            "",
            "other/" + DIGEST,
            DIGEST,
            "image/" + "\u00e9".repeat(510),
            "file/" + "a".repeat(1020)}) {
            assertThatThrownBy(() -> UnreferencedCursor.read(encode(HEAD + key))).as(key)
                .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> new UnreferencedCursor(TENANT, "probe-documents", key)).as(key)
                .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void no_cursor_of_the_catalogue_reads_as_one_of_this_query_nor_the_other_way() {
        String catalogue = new DigestCursor(TENANT, "probe-documents", "file", DIGEST).write();
        String own = encode(HEAD + "file/" + DIGEST);

        assertThatThrownBy(() -> UnreferencedCursor.read(catalogue)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> DigestCursor.read(own)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PageCursor.read(own)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> OutlineCursor.read(own)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> EdgeCursor.read(own)).isInstanceOf(IllegalArgumentException.class);
    }

    private static String encode(String text) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(text.getBytes(StandardCharsets.UTF_8));
    }
}
