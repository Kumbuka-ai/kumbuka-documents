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
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The cursor of the listing of the export jobs of a scope (REA-0001 S13;
 * ADR-0049 C12, C16): opaque and versioned, read back as written, bound to the
 * tenant and the scope alone, carrying the time of creation to the
 * microsecond and the identity of the last job handed out, and a form of its
 * own, which reads no cursor of another call of the service and is read by
 * none of theirs. The texts are written here by hand, as a caller could send
 * them.
 */
class ExportCursorTest {

    private static final UUID TENANT = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final UUID OTHER_TENANT = UUID.fromString("00000000-0000-4000-8000-000000000002");
    private static final UUID JOB = UUID.fromString("0b1c2d3e-4f50-4617-8899-aabbccddeeff");
    private static final Instant CREATED = Instant.parse("2026-12-24T10:00:00.123456Z");
    private static final String TEXT = "x1|00000000-0000-4000-8000-000000000001|probe-documents|"
        + "2026-12-24T10:00:00.123456Z|0b1c2d3e-4f50-4617-8899-aabbccddeeff";

    @Test
    void a_written_cursor_reads_back_as_itself_and_shows_no_part_in_clear() {
        ExportCursor cursor = new ExportCursor(TENANT, "probe-documents", CREATED, JOB);

        String text = cursor.write();

        assertThat(ExportCursor.read(text)).isEqualTo(cursor);
        assertThat(ExportCursor.read(encode(TEXT))).isEqualTo(cursor);
        assertThat(text).doesNotContain("probe-documents").doesNotContain(JOB.toString()).matches("[A-Za-z0-9_-]+");
    }

    @Test
    void a_cursor_belongs_to_the_listing_of_its_tenant_and_scope_alone() {
        ExportCursor cursor = ExportCursor.read(encode(TEXT));

        assertThat(cursor.belongsTo(TENANT, "probe-documents")).isTrue();
        assertThat(cursor.belongsTo(OTHER_TENANT, "probe-documents")).as("another tenant").isFalse();
        assertThat(cursor.belongsTo(TENANT, "locked-documents")).as("another scope").isFalse();
    }

    @Test
    void a_cursor_of_another_call_is_no_cursor_of_the_listing_and_the_listing_s_is_none_of_theirs() {
        String unreferenced = encode("a2|00000000-0000-4000-8000-000000000001|probe-documents|file/"
            + "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
        String catalogue = encode("g1|00000000-0000-4000-8000-000000000001|probe-documents|default|guide");

        for (String other : new String[] {unreferenced, catalogue}) {
            assertThatThrownBy(() -> ExportCursor.read(other)).as(other).isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> UnreferencedCursor.read(encode(TEXT))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> DigestCursor.read(encode(TEXT))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PageCursor.read(encode(TEXT))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> OutlineCursor.read(encode(TEXT))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> EdgeCursor.read(encode(TEXT))).isInstanceOf(IllegalArgumentException.class);
        for (String version : new String[] {"d1", "d2", "d3", "o1", "e1"}) {
            String other = encode(TEXT.replace("x1|", version + "|"));
            assertThatThrownBy(() -> ExportCursor.read(other)).as(version).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void a_forged_text_of_another_version_with_a_part_missing_or_out_of_its_syntax_or_a_nul_is_no_cursor() {
        for (String text : new String[] {
            "not base64 at all!",
            "",
            encode(TEXT.replace("x1|", "x2|")),
            encode(TEXT.replace("x1|", "a2|")),
            encode(TEXT.replace("00000000-0000-4000-8000-000000000001", "no-uuid")),
            encode(TEXT.replace("|probe-documents|", "||")),
            encode(TEXT.replace("2026-12-24T10:00:00.123456Z", "yesterday")),
            encode(TEXT.replace("2026-12-24T10:00:00.123456Z", "")),
            encode(TEXT.replace("0b1c2d3e-4f50-4617-8899-aabbccddeeff", "job")),
            encode(TEXT + "|more"),
            encode("x1|00000000-0000-4000-8000-000000000001|probe-documents|2026-12-24T10:00:00.123456Z"),
            encode(TEXT.replace("probe-documents", "probe\u0000documents"))}) {
            assertThatThrownBy(() -> ExportCursor.read(text)).as(text).isInstanceOf(IllegalArgumentException.class);
        }
    }

    private static String encode(String text) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(text.getBytes(StandardCharsets.UTF_8));
    }
}
