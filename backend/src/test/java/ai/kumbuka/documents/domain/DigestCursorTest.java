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
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The cursor of the catalogue (REA-0001 S8; ADR-0049 C12, C16): opaque and
 * versioned, read back as written, bound to the tenant and the scope alone,
 * and a form of its own, which reads no cursor of a query, a view or the
 * edges and is read by none of theirs.
 */
class DigestCursorTest {

    private static final UUID TENANT = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final UUID OTHER_TENANT = UUID.fromString("00000000-0000-4000-8000-000000000002");
    private static final DigestCursor CURSOR = new DigestCursor(TENANT, "probe-documents", "default", "guide_2-b");

    @Test
    void a_written_cursor_reads_back_as_itself_and_shows_no_part_in_clear() {
        String text = CURSOR.write();

        assertThat(DigestCursor.read(text)).isEqualTo(CURSOR);
        assertThat(text).doesNotContain("probe-documents").doesNotContain("guide").matches("[A-Za-z0-9_-]+");
    }

    @Test
    void a_cursor_belongs_to_the_catalogue_of_its_tenant_and_scope_alone() {
        assertThat(CURSOR.belongsTo(TENANT, "probe-documents")).isTrue();
        assertThat(CURSOR.belongsTo(OTHER_TENANT, "probe-documents")).as("another tenant").isFalse();
        assertThat(CURSOR.belongsTo(TENANT, "locked-documents")).as("another scope").isFalse();
    }

    @Test
    void every_text_the_catalogue_did_not_write_is_unreadable() {
        String written = new String(Base64.getUrlDecoder().decode(CURSOR.write()), StandardCharsets.UTF_8);
        for (String text : new String[] {
            "not base64 at all!",
            "",
            encode(written.replace("g1|", "g2|")),
            encode(written + "|more"),
            encode(written.replace(TENANT.toString(), "no-uuid")),
            encode(written.replace("|default|", "||")),
            encode(written.replace("|guide_2-b", "|"))}) {
            assertThatThrownBy(() -> DigestCursor.read(text)).as(text).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void no_cursor_of_another_call_reads_as_one_of_the_catalogue_nor_the_other_way() {
        Instant token = Instant.parse("2026-12-22T06:00:00Z");
        UUID document = UUID.randomUUID();
        for (String other : new String[] {
            new PageCursor(TENANT, "probe-documents", "default", "document", SortKey.SLUG, false,
                PageCursor.UNFILTERED, token, "default", "guide")
                .write(),
            new OutlineCursor(TENANT, "probe-documents", "default", "guide", document, Projection.OUTLINE, token, 1,
                "intro").write(),
            new EdgeCursor(TENANT, "probe-documents", "default", "guide", document, Optional.empty(),
                new EdgeKey("outgoing", "default/guide", "default/other", "prose")).write()}) {
            assertThatThrownBy(() -> DigestCursor.read(other)).isInstanceOf(IllegalArgumentException.class);
        }
        String own = CURSOR.write();
        assertThatThrownBy(() -> PageCursor.read(own)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> OutlineCursor.read(own)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> EdgeCursor.read(own)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void a_text_whose_part_holds_u0000_is_unreadable() {
        String[] parts = new String(Base64.getUrlDecoder().decode(CURSOR.write()), StandardCharsets.UTF_8)
            .split("\\|", -1);
        for (int text : new int[] {2, 3, 4}) {
            for (String nul : new String[] {"\u0000" + parts[text], parts[text].charAt(0) + "\u0000"
                    + parts[text].substring(1), parts[text] + "\u0000"}) {
                String[] changed = parts.clone();
                changed[text] = nul;
                String spelled = encode(String.join("|", changed));
                assertThatThrownBy(() -> DigestCursor.read(spelled)).as("part " + text)
                    .isInstanceOf(IllegalArgumentException.class);
            }
        }
    }

    @Test
    void a_cursor_valid_before_the_check_of_u0000_reads_as_before_byte_for_byte() {
        String today = encode("g1|00000000-0000-4000-8000-000000000001|probe-documents|default|guide_2-b");

        assertThat(DigestCursor.read(today)).isEqualTo(new DigestCursor(TENANT, "probe-documents", "default",
            "guide_2-b"));
        assertThat(DigestCursor.read(today).write()).isEqualTo(today);
    }

    private static String encode(String text) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(text.getBytes(StandardCharsets.UTF_8));
    }
}
