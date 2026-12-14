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
 * The cursor of a listing (ADR-0049 C12, C13, C16): opaque and versioned, read
 * back as written, bound to the tenant, the scope, the folder, the target, the
 * sort and the direction, and refused as unreadable for every text it did not
 * write.
 */
class PageCursorTest {

    private static final UUID TENANT = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final UUID OTHER_TENANT = UUID.fromString("00000000-0000-4000-8000-000000000002");
    private static final Instant LAST = Instant.parse("2026-12-14T06:00:00.123456Z");
    private static final PageCursor CURSOR = new PageCursor(TENANT, "probe-documents", "default", "document",
        SortKey.CREATED_AT, true, LAST, "guide_2-b");

    @Test
    void a_written_cursor_reads_back_as_itself_and_shows_no_part_in_clear() {
        String text = CURSOR.write();

        assertThat(PageCursor.read(text)).isEqualTo(CURSOR);
        assertThat(text).doesNotContain("probe-documents").doesNotContain("guide").matches("[A-Za-z0-9_-]+");
    }

    @Test
    void a_cursor_belongs_only_to_the_listing_that_handed_it_out() {
        assertThat(CURSOR.belongsTo(TENANT, "probe-documents", "default", "document", SortKey.CREATED_AT, true))
            .isTrue();
        assertThat(CURSOR.belongsTo(OTHER_TENANT, "probe-documents", "default", "document", SortKey.CREATED_AT,
            true)).as("another tenant").isFalse();
        assertThat(CURSOR.belongsTo(TENANT, "locked-documents", "default", "document", SortKey.CREATED_AT, true))
            .as("another scope").isFalse();
        assertThat(CURSOR.belongsTo(TENANT, "probe-documents", "reports", "document", SortKey.CREATED_AT, true))
            .as("another folder").isFalse();
        assertThat(CURSOR.belongsTo(TENANT, "probe-documents", "default", "section", SortKey.CREATED_AT, true))
            .as("another target").isFalse();
        assertThat(CURSOR.belongsTo(TENANT, "probe-documents", "default", "document", SortKey.SLUG, true))
            .as("another sort").isFalse();
        assertThat(CURSOR.belongsTo(TENANT, "probe-documents", "default", "document", SortKey.CREATED_AT, false))
            .as("another direction").isFalse();
    }

    @Test
    void every_text_the_service_did_not_write_is_unreadable() {
        String written = new String(Base64.getUrlDecoder().decode(CURSOR.write()), StandardCharsets.UTF_8);
        for (String text : new String[] {
            "not base64 at all!",
            "",
            encode(written.replace("d1|", "c1|")),
            encode(written + "|more"),
            encode(written.replace(TENANT.toString(), "no-uuid")),
            encode(written.replace("created_at", "title")),
            encode(written.replace("|desc|", "|down|")),
            encode(written.replace(LAST.toString(), "yesterday")),
            encode(written.replace("|guide_2-b", "|"))}) {
            assertThatThrownBy(() -> PageCursor.read(text)).as(text).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void the_sort_keys_are_spelled_as_the_members_they_name() {
        assertThat(SortKey.spellings()).containsExactly("slug", "created_at");
        assertThat(SortKey.spelled("created_at")).contains(SortKey.CREATED_AT);
        assertThat(SortKey.spelled("createdAt")).isEmpty();
    }

    private static String encode(String text) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(text.getBytes(StandardCharsets.UTF_8));
    }
}
