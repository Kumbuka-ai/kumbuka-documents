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
 * back as written where its last time lies in the range of the service
 * (the years 1 to 9999 in UTC), bound to the tenant, the scope, the folder or {@code *},
 * the target, the sort, the direction and the fingerprint of the filter, and
 * refused as unreadable for every text it did not write; a cursor of the
 * former form {@code d1} reads as a listing of its folder without a filter.
 */
class PageCursorTest {

    private static final UUID TENANT = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final UUID OTHER_TENANT = UUID.fromString("00000000-0000-4000-8000-000000000002");
    private static final Instant LAST = Instant.parse("2026-12-14T06:00:00.123456Z");
    private static final String FILTER = fingerprint("title eq 'Guide'");
    private static final PageCursor CURSOR = new PageCursor(TENANT, "probe-documents", "default", "document",
        SortKey.CREATED_AT, true, FILTER, LAST, "default", "guide_2-b");

    @Test
    void a_written_cursor_reads_back_as_itself_and_shows_no_part_in_clear() {
        String text = CURSOR.write();

        assertThat(PageCursor.read(text)).isEqualTo(CURSOR);
        assertThat(text).doesNotContain("probe-documents").doesNotContain("guide").matches("[A-Za-z0-9_-]+");
        PageCursor every = new PageCursor(TENANT, "probe-documents", "*", "document", SortKey.SLUG, false,
            PageCursor.UNFILTERED, LAST, "reports", "guide");
        assertThat(PageCursor.read(every.write())).as("a cursor of every folder carries the last folder")
            .isEqualTo(every);
    }

    @Test
    void a_cursor_belongs_only_to_the_listing_that_handed_it_out() {
        assertThat(CURSOR.belongsTo(TENANT, "probe-documents", "default", "document", SortKey.CREATED_AT, true,
            FILTER)).isTrue();
        assertThat(CURSOR.belongsTo(OTHER_TENANT, "probe-documents", "default", "document", SortKey.CREATED_AT,
            true, FILTER)).as("another tenant").isFalse();
        assertThat(CURSOR.belongsTo(TENANT, "locked-documents", "default", "document", SortKey.CREATED_AT, true,
            FILTER)).as("another scope").isFalse();
        assertThat(CURSOR.belongsTo(TENANT, "probe-documents", "reports", "document", SortKey.CREATED_AT, true,
            FILTER)).as("another folder").isFalse();
        assertThat(CURSOR.belongsTo(TENANT, "probe-documents", "*", "document", SortKey.CREATED_AT, true,
            FILTER)).as("every folder").isFalse();
        assertThat(CURSOR.belongsTo(TENANT, "probe-documents", "default", "section", SortKey.CREATED_AT, true,
            FILTER)).as("another target").isFalse();
        assertThat(CURSOR.belongsTo(TENANT, "probe-documents", "default", "document", SortKey.SLUG, true,
            FILTER)).as("another sort").isFalse();
        assertThat(CURSOR.belongsTo(TENANT, "probe-documents", "default", "document", SortKey.CREATED_AT, false,
            FILTER)).as("another direction").isFalse();
        assertThat(CURSOR.belongsTo(TENANT, "probe-documents", "default", "document", SortKey.CREATED_AT, true,
            fingerprint("title eq 'Other'"))).as("another filter").isFalse();
        assertThat(CURSOR.belongsTo(TENANT, "probe-documents", "default", "document", SortKey.CREATED_AT, true,
            PageCursor.UNFILTERED)).as("no filter").isFalse();
    }

    @Test
    void the_fingerprint_is_of_the_form_the_parser_delivered_and_not_of_the_text() {
        assertThat(fingerprint("title   eq\t'Guide'")).as("other whitespace").isEqualTo(FILTER);
        assertThat(fingerprint("(title eq 'Guide')")).as("brackets the parser drops").isEqualTo(FILTER);
        assertThat(fingerprint("title eq 'guide'")).as("another value").isNotEqualTo(FILTER);
        assertThat(fingerprint("title ne 'Guide'")).as("another operator").isNotEqualTo(FILTER);
        assertThat(FILTER).matches("[0-9a-f]{64}");
    }

    @Test
    void a_cursor_of_the_former_form_reads_as_a_listing_of_its_folder_without_a_filter() {
        String former = encode(String.join("|", "d1", TENANT.toString(), "probe-documents", "default", "document",
            "created_at", "desc", LAST.toString(), "guide_2-b"));

        PageCursor read = PageCursor.read(former);

        assertThat(read).isEqualTo(new PageCursor(TENANT, "probe-documents", "default", "document",
            SortKey.CREATED_AT, true, PageCursor.UNFILTERED, LAST, "default", "guide_2-b"));
        assertThat(read.belongsTo(TENANT, "probe-documents", "default", "document", SortKey.CREATED_AT, true,
            PageCursor.UNFILTERED)).isTrue();
        assertThat(read.belongsTo(TENANT, "probe-documents", "default", "document", SortKey.CREATED_AT, true,
            FILTER)).as("a former cursor belongs to no filtered listing").isFalse();
    }

    @Test
    void every_text_the_service_did_not_write_is_unreadable() {
        String written = new String(Base64.getUrlDecoder().decode(CURSOR.write()), StandardCharsets.UTF_8);
        for (String text : new String[] {
            "not base64 at all!",
            "",
            encode(written.replace("d2|", "c1|")),
            encode(written.replace("d2|", "d1|")),
            encode(written + "|more"),
            encode(written.replace(TENANT.toString(), "no-uuid")),
            encode(written.replace("created_at", "title")),
            encode(written.replace("|desc|", "|down|")),
            encode(written.replace(LAST.toString(), "yesterday")),
            encode(written.replace("|" + FILTER + "|", "||")),
            encode(written.replace("|default|guide_2-b", "||guide_2-b")),
            encode(written.replace("|guide_2-b", "|"))}) {
            assertThatThrownBy(() -> PageCursor.read(text)).as(text).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void a_cursor_of_sections_is_of_the_form_d3_and_carries_the_slug_of_the_last_document() {
        PageCursor sections = new PageCursor(TENANT, "probe-documents", "*", "section", SortKey.CREATED_AT, true,
            FILTER, LAST, "reports", "handbuch", "intro");

        String text = sections.write();

        assertThat(new String(Base64.getUrlDecoder().decode(text), StandardCharsets.UTF_8)).startsWith("d3|")
            .endsWith("|reports|handbuch|intro");
        assertThat(PageCursor.read(text)).isEqualTo(sections);
        assertThat(new String(Base64.getUrlDecoder().decode(CURSOR.write()), StandardCharsets.UTF_8))
            .as("a cursor of documents keeps its form").startsWith("d2|").endsWith("|default|guide_2-b");
        assertThat(sections.belongsTo(TENANT, "probe-documents", "*", "document", SortKey.CREATED_AT, true, FILTER))
            .as("a listing of documents").isFalse();
    }

    @Test
    void a_form_that_names_the_other_target_is_unreadable() {
        String section = String.join("|", "d3", TENANT.toString(), "probe-documents", "default", "section",
            "slug", "asc", FILTER, LAST.toString(), "default", "handbuch", "intro");
        assertThat(PageCursor.read(encode(section)).target()).isEqualTo("section");
        String document = new String(Base64.getUrlDecoder().decode(CURSOR.write()), StandardCharsets.UTF_8);
        for (String text : new String[] {
            encode(section.replace("|section|", "|document|")),
            encode(section.replace("|handbuch|", "||")),
            encode(section.replace("|intro", "|")),
            encode(section.replace("d3|", "d2|")),
            encode(document.replace("d2|", "d3|")),
            encode(document.replace("|document|", "|section|")),
            encode(String.join("|", "d1", TENANT.toString(), "probe-documents", "default", "section", "slug", "asc",
                LAST.toString(), "intro"))}) {
            assertThatThrownBy(() -> PageCursor.read(text)).as(text).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void a_part_with_u0000_or_a_time_after_the_year_9999_is_unreadable_in_every_form() {
        String nul = "\u0000";
        String d1 = String.join("|", "d1", TENANT.toString(), "probe-documents", "default", "document", "slug",
            "asc", LAST.toString(), "guide");
        String d2 = new String(Base64.getUrlDecoder().decode(CURSOR.write()), StandardCharsets.UTF_8);
        String d3 = String.join("|", "d3", TENANT.toString(), "probe-documents", "default", "section", "slug",
            "asc", FILTER, LAST.toString(), "default", "handbuch", "intro");
        for (String form : new String[] {d1, d2, d3}) {
            assertThat(PageCursor.read(encode(form))).as("the form itself is readable").isNotNull();
            for (String text : new String[] {
                form.replace("probe-documents", "probe" + nul + "documents"),
                form.replace("|default|", "|default" + nul + "|"),
                form + nul,
                form.replace(LAST.toString(), "+294277-01-01T00:00:00Z"),
                form.replace(LAST.toString(), "+10000-01-01T00:00:00Z")}) {
                assertThatThrownBy(() -> PageCursor.read(encode(text))).as(text.replace(nul, "<NUL>"))
                    .isInstanceOf(IllegalArgumentException.class);
            }
            assertThat(PageCursor.read(encode(form.replace(LAST.toString(), "9999-12-31T23:59:59.999999Z")))
                .lastCreated()).as("the last time a cursor names").isEqualTo(Instant.parse(
                    "9999-12-31T23:59:59.999999Z"));
        }
    }

    @Test
    void a_last_time_is_read_on_both_bounds_of_the_range_and_refused_beyond_them_in_every_form() {
        String d1 = String.join("|", "d1", TENANT.toString(), "probe-documents", "default", "document", "slug",
            "asc", LAST.toString(), "guide");
        String d2 = new String(Base64.getUrlDecoder().decode(CURSOR.write()), StandardCharsets.UTF_8);
        String d3 = String.join("|", "d3", TENANT.toString(), "probe-documents", "default", "section", "slug",
            "asc", FILTER, LAST.toString(), "default", "handbuch", "intro");
        for (String form : new String[] {d1, d2, d3}) {
            for (String inside : new String[] {"0001-01-01T00:00:00Z", "9999-12-31T23:59:59.999999Z"}) {
                assertThat(PageCursor.read(encode(form.replace(LAST.toString(), inside))).lastCreated())
                    .as(form.substring(0, 2) + " " + inside).isEqualTo(Instant.parse(inside));
            }
            for (String outside : new String[] {"0000-12-31T23:59:59.999999Z", "-9999-01-01T00:00:00Z",
                "+10000-01-01T00:00:00Z"}) {
                assertThatThrownBy(() -> PageCursor.read(encode(form.replace(LAST.toString(), outside))))
                    .as(form.substring(0, 2) + " " + outside).isInstanceOf(IllegalArgumentException.class);
            }
        }
    }

    @Test
    void the_sort_keys_are_spelled_as_the_members_they_name() {
        assertThat(SortKey.spellings()).containsExactly("slug", "created_at");
        assertThat(SortKey.spelled("created_at")).contains(SortKey.CREATED_AT);
        assertThat(SortKey.spelled("createdAt")).isEmpty();
    }

    private static String fingerprint(String filter) {
        return ((Filter) QueryModel.parse(filter)).fingerprint();
    }

    private static String encode(String text) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(text.getBytes(StandardCharsets.UTF_8));
    }
}
