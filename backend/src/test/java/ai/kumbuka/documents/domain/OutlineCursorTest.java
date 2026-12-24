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
 * The cursor of the outline and the full document of a document (REA-0001 S8,
 * ADR-0049): opaque and versioned, read back as written, a form of its own
 * that no cursor of a listing reads as, bound to the tenant, the scope, the
 * folder, the document's address and the view, and refused as unreadable for
 * every text that is not of its form, version o1 with every part in its
 * syntax. It is not signed: a text of that form reads as a cursor whoever
 * wrote it, and whether it belongs to the read is decided by its bindings
 * ({@code CURSOR_FOREIGN}) and its token ({@code CONFLICT_TOKEN_STALE}).
 */
class OutlineCursorTest {

    private static final UUID TENANT = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final UUID OTHER_TENANT = UUID.fromString("00000000-0000-4000-8000-000000000002");
    private static final UUID DOCUMENT = UUID.fromString("00000000-0000-4000-8000-0000000000d1");
    private static final Instant TOKEN = Instant.parse("2026-12-14T06:00:00.123456Z");
    private static final OutlineCursor CURSOR = new OutlineCursor(TENANT, "probe-documents", "default", "guide",
        DOCUMENT, Projection.FULLDOCUMENT, TOKEN, 100, "part_2-b");

    @Test
    void a_written_cursor_reads_back_as_itself_and_shows_no_part_in_clear() {
        String text = CURSOR.write();

        assertThat(OutlineCursor.read(text)).isEqualTo(CURSOR);
        assertThat(text).doesNotContain("probe-documents").doesNotContain("guide").doesNotContain("part")
            .matches("[A-Za-z0-9_-]+");
    }

    @Test
    void a_cursor_belongs_only_to_the_read_of_the_view_of_the_document_that_handed_it_out() {
        assertThat(CURSOR.belongsTo(TENANT, "probe-documents", "default", "guide", Projection.FULLDOCUMENT)).isTrue();
        assertThat(CURSOR.belongsTo(OTHER_TENANT, "probe-documents", "default", "guide", Projection.FULLDOCUMENT))
            .as("another tenant").isFalse();
        assertThat(CURSOR.belongsTo(TENANT, "locked-documents", "default", "guide", Projection.FULLDOCUMENT))
            .as("another scope").isFalse();
        assertThat(CURSOR.belongsTo(TENANT, "probe-documents", "reports", "guide", Projection.FULLDOCUMENT))
            .as("another folder").isFalse();
        assertThat(CURSOR.belongsTo(TENANT, "probe-documents", "default", "manual", Projection.FULLDOCUMENT))
            .as("another document").isFalse();
        assertThat(CURSOR.belongsTo(TENANT, "probe-documents", "default", "guide", Projection.OUTLINE))
            .as("another view").isFalse();
    }

    @Test
    void the_cursor_of_a_listing_and_the_cursor_of_a_view_do_not_read_as_each_other() {
        String listing = new PageCursor(TENANT, "probe-documents", "default", "document", SortKey.SLUG, false,
            PageCursor.UNFILTERED, TOKEN, "default", "guide").write();

        assertThatThrownBy(() -> OutlineCursor.read(listing)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PageCursor.read(CURSOR.write())).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void every_text_not_of_the_form_o1_is_unreadable_and_one_of_the_form_reads_whoever_wrote_it() {
        String written = new String(Base64.getUrlDecoder().decode(CURSOR.write()), StandardCharsets.UTF_8);
        for (String text : new String[] {
            "not base64 at all!",
            "",
            encode(written.replace("o1|", "o2|")),
            encode(written + "|more"),
            encode(written.replace(TENANT.toString(), "no-uuid")),
            encode(written.replace(DOCUMENT.toString(), "no-uuid")),
            encode(written.replace("|fulldocument|", "|meta|")),
            encode(written.replace(TOKEN.toString(), "yesterday")),
            encode(written.replace("|100|", "|hundred|")),
            encode(written.replace("|100|", "|0|")),
            encode(written.replace("|part_2-b", "|")),
            encode(written.replace("|guide|", "||"))}) {
            assertThatThrownBy(() -> OutlineCursor.read(text)).as(text).isInstanceOf(IllegalArgumentException.class);
        }
        String foreign = encode(written.replace(TENANT.toString(), OTHER_TENANT.toString()));
        assertThat(OutlineCursor.read(foreign).tenant()).as("a text of the form, never handed out, reads; its "
            + "binding refuses it").isEqualTo(OTHER_TENANT);
    }

    @Test
    void a_text_whose_part_holds_u0000_is_unreadable() {
        String[] parts = new String(Base64.getUrlDecoder().decode(CURSOR.write()), StandardCharsets.UTF_8)
            .split("\\|", -1);
        for (int text : new int[] {2, 3, 4, 9}) {
            for (String nul : new String[] {"\u0000" + parts[text], parts[text].charAt(0) + "\u0000"
                    + parts[text].substring(1), parts[text] + "\u0000"}) {
                String[] changed = parts.clone();
                changed[text] = nul;
                String spelled = encode(String.join("|", changed));
                assertThatThrownBy(() -> OutlineCursor.read(spelled)).as("part " + text)
                    .isInstanceOf(IllegalArgumentException.class);
            }
        }
    }

    @Test
    void a_token_outside_the_years_1_to_9999_in_utc_is_unreadable_and_one_at_either_end_reads() {
        String written = new String(Base64.getUrlDecoder().decode(CURSOR.write()), StandardCharsets.UTF_8);
        for (String token : new String[] {"-9999-01-01T00:00:00Z", "0000-12-31T23:59:59Z",
                "+10000-01-01T00:00:00Z"}) {
            String spelled = encode(written.replace(TOKEN.toString(), token));
            assertThatThrownBy(() -> OutlineCursor.read(spelled)).as(token)
                .isInstanceOf(IllegalArgumentException.class);
        }
        for (String token : new String[] {"0001-01-01T00:00:00Z", "9999-12-31T23:59:59.999999Z"}) {
            assertThat(OutlineCursor.read(encode(written.replace(TOKEN.toString(), token))).token()).as(token)
                .isEqualTo(Instant.parse(token));
        }
    }

    @Test
    void a_cursor_valid_before_the_checks_reads_as_before_byte_for_byte() {
        String today = encode("o1|00000000-0000-4000-8000-000000000001|probe-documents|default|guide|"
            + "00000000-0000-4000-8000-0000000000d1|fulldocument|2026-12-14T06:00:00.123456Z|100|part_2-b");

        assertThat(OutlineCursor.read(today)).isEqualTo(new OutlineCursor(TENANT, "probe-documents", "default",
            "guide", DOCUMENT, Projection.FULLDOCUMENT, Instant.parse("2026-12-14T06:00:00.123456Z"), 100,
            "part_2-b"));
        assertThat(OutlineCursor.read(today).write()).isEqualTo(today);
    }

    private static String encode(String text) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(text.getBytes(StandardCharsets.UTF_8));
    }
}
