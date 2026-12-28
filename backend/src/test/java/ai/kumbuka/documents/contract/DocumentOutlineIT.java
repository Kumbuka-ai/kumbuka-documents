/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.contract;

import ai.kumbuka.documents.DatabaseResource;
import ai.kumbuka.documents.WithoutRealm;
import ai.kumbuka.documents.platform.CallerPermissions;
import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import io.quarkus.test.security.TestSecurity;
import io.restassured.path.json.JsonPath;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import static ai.kumbuka.documents.contract.OutlineCalls.Surface;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The outline and the full document of a document on REST and on MCP (REA-0001
 * S8, the concept of sections, sections 2 and 6), against the running service
 * and PostgreSQL under the real roles, with the platform's read contract
 * staged (C22.3): the fields of the document, the rows of a page in the order
 * of the outline, the sums over every section, the rest and the cursor of the
 * next page; a walk of 250 sections over three pages of the outline without
 * gap and without repeat; the full document cut at four sections of 65536
 * bytes, a section never split, a section alone on its page where the next
 * would pass the bound; a document without sections; and the reader, who
 * holds documents.content.read alone. The sections are laid down by the write
 * of the service, so that the outline is the one the calls made.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
class DocumentOutlineIT {

    private static final String WALKED = "outline-walk";
    private static final int WALKED_SECTIONS = 250;
    private static final int HARD_BOUND = 65_536;
    private static final List<String> ROW = List.of("slug", "title", "size", "availability", "version", "tags",
        "values");
    private static final String READ_BY_THE_READER = "00000000-0000-4000-8000-0000000000e1";

    /**
     * Lays down the document the reader reads, with one section, past the
     * calls, since the reader writes nothing.
     */
    @BeforeAll
    static void layDownTheDocumentOfTheReader() {
        DatabaseResource.execute("INSERT INTO documents.document (id, tenant_id, scope_id, folder, slug, title, "
            + "purpose, language, existence, version, conflict_token, created_at, updated_at) SELECT '"
            + READ_BY_THE_READER + "', '" + DatabaseResource.TENANT + "', '" + DatabaseResource.VISIBLE_ID
            + "', 'default', 'outline-reader', 't', 'p', 'en', 'live', 1, '2026-12-14T06:00:00Z', "
            + "'2026-12-14T06:00:00Z', '2026-12-14T06:00:00Z' WHERE NOT EXISTS (SELECT 1 FROM documents.document "
            + "WHERE id = '" + READ_BY_THE_READER + "')",
            "INSERT INTO documents.section (id, tenant_id, scope_id, document_id, slug, ordinal, title, body, "
            + "language_effective, availability, protected, existence, version, conflict_token, created_at, "
            + "updated_at) SELECT gen_random_uuid(), '" + DatabaseResource.TENANT + "', '"
            + DatabaseResource.VISIBLE_ID + "', '" + READ_BY_THE_READER + "', 'intro', 1, 'Intro', 'Body', 'en', "
            + "'active', false, 'live', 1, '2026-12-14T06:00:00Z', '2026-12-14T06:00:00Z', "
            + "'2026-12-14T06:00:00Z' WHERE NOT EXISTS (SELECT 1 FROM documents.section WHERE document_id = '"
            + READ_BY_THE_READER + "')");
    }

    @Test
    void an_outline_of_250_sections_is_read_over_three_pages_without_gap_and_without_repeat_on_rest() {
        walkOf250(Surface.REST);
    }

    @Test
    void an_outline_of_250_sections_is_read_over_three_pages_without_gap_and_without_repeat_on_mcp() {
        walkOf250(Surface.MCP);
    }

    private static void walkOf250(Surface surface) {
        List<String> laid = walked();

        List<JsonPath> pages = OutlineCalls.walk(surface, WALKED, "outline");

        assertThat(pages).as("three pages").hasSize(3);
        assertThat(pages).extracting(page -> page.getList("fields.sections").size()).containsExactly(100, 100, 50);
        assertThat(pages).extracting(page -> page.getLong("fields.remaining")).containsExactly(150L, 50L, 0L);
        assertThat(pages.get(0).getString("fields.next_cursor")).isNotBlank();
        assertThat(pages.get(1).getString("fields.next_cursor")).isNotBlank();
        assertThat(pages.get(2).getMap("fields")).as("no cursor on the last page (C7.2)")
            .doesNotContainKey("next_cursor");
        List<String> slugs = new ArrayList<>();
        pages.forEach(page -> slugs.addAll(page.getList("fields.sections.slug")));
        assertThat(slugs).as("every slug once, in the order of the outline").isEqualTo(laid);
        assertThat(new HashSet<>(slugs)).hasSize(WALKED_SECTIONS);
        long size = 0;
        for (int i = 0; i < WALKED_SECTIONS; i++) {
            size += OutlineCalls.bytes(body(i));
        }
        for (JsonPath page : pages) {
            assertThat(page.getLong("fields.totals.section_count")).as("every section, not the page")
                .isEqualTo(WALKED_SECTIONS);
            assertThat(page.getLong("fields.totals.size")).as("the bytes of every body in UTF-8").isEqualTo(size);
            assertThat(page.getLong("fields.totals.tokens_estimated")).as("the size divided by 4, rounded up")
                .isEqualTo((size + 3) / 4);
        }
        JsonPath first = pages.get(0);
        assertThat(first.getMap("fields.sections[0]").keySet()).containsExactlyInAnyOrderElementsOf(ROW);
        assertThat(first.getLong("fields.sections[0].size")).isEqualTo(OutlineCalls.bytes(body(0)));
        assertThat(first.getString("fields.sections[0].title")).isEqualTo("Part 0");
        assertThat(first.getString("fields.sections[0].availability")).isEqualTo("active");
        assertThat(first.getLong("fields.sections[0].version")).isEqualTo(1);
    }

    @Test
    void the_outline_carries_the_fields_of_the_document_as_a_read_with_meta_answers_them_on_rest() {
        fieldsOfTheDocument(Surface.REST);
    }

    @Test
    void the_outline_carries_the_fields_of_the_document_as_a_read_with_meta_answers_them_on_mcp() {
        fieldsOfTheDocument(Surface.MCP);
    }

    private static void fieldsOfTheDocument(Surface surface) {
        walked();
        JsonPath meta = SectionCalls.head(WALKED);

        JsonPath outline = OutlineCalls.page(surface, WALKED, "outline", Optional.empty());

        assertThat(outline.getString("address")).isEqualTo(meta.getString("address"));
        assertThat(outline.getString("conflict_token")).isEqualTo(meta.getString("conflict_token"));
        Map<String, Object> fields = outline.getMap("fields");
        Map<String, Object> head = meta.getMap("fields");
        assertThat(fields).as("every field of the document, unchanged").containsAllEntriesOf(head);
        assertThat(fields).containsKeys("title", "purpose", "sections", "totals", "remaining");
        assertThat(outline.getList("next.call")).hasSize(1);
    }

    @Test
    void the_full_document_holds_four_sections_of_65536_bytes_a_page_each_body_whole_on_rest() {
        fourAtTheHardBound(Surface.REST);
    }

    @Test
    void the_full_document_holds_four_sections_of_65536_bytes_a_page_each_body_whole_on_mcp() {
        fourAtTheHardBound(Surface.MCP);
    }

    private static void fourAtTheHardBound(Surface surface) {
        String document = "outline-full-" + surface.name().toLowerCase(Locale.ROOT);
        SectionCalls.document(document);
        List<String> bodies = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            String body = String.valueOf((char) ('a' + i)).repeat(HARD_BOUND);
            SectionCalls.laid(document, "big-" + i, "Big " + i, body);
            bodies.add(body);
        }

        List<JsonPath> pages = OutlineCalls.walk(surface, document, "fulldocument");

        assertThat(pages).extracting(page -> page.getList("fields.sections").size()).containsExactly(4, 1);
        assertThat(pages).extracting(page -> page.getLong("fields.remaining")).containsExactly(1L, 0L);
        List<String> read = new ArrayList<>();
        pages.forEach(page -> read.addAll(page.getList("fields.sections.body")));
        assertThat(read).as("each body whole and in order").isEqualTo(bodies);
        assertThat(pages.get(0).getMap("fields.sections[0]").keySet()).containsExactlyInAnyOrder("slug", "title",
            "size", "availability", "version", "tags", "values", "body");
        assertThat(pages.get(0).getLong("fields.totals.size")).isEqualTo(5L * HARD_BOUND);
        assertThat(pages.get(0).getLong("fields.totals.tokens_estimated")).isEqualTo(5L * HARD_BOUND / 4);
    }

    @Test
    void a_section_of_65536_bytes_stands_alone_on_its_page_where_it_would_pass_the_bound_on_rest() {
        aloneOnItsPage(Surface.REST);
    }

    @Test
    void a_section_of_65536_bytes_stands_alone_on_its_page_where_it_would_pass_the_bound_on_mcp() {
        aloneOnItsPage(Surface.MCP);
    }

    private static void aloneOnItsPage(Surface surface) {
        String document = "outline-alone-" + surface.name().toLowerCase(Locale.ROOT);
        SectionCalls.document(document);
        SectionCalls.laid(document, "small", "Small", "x");
        for (int i = 0; i < 4; i++) {
            SectionCalls.laid(document, "big-" + i, "Big " + i, "y".repeat(HARD_BOUND));
        }

        List<JsonPath> pages = OutlineCalls.walk(surface, document, "fulldocument");

        assertThat(pages).extracting(page -> page.getList("fields.sections.slug")).containsExactly(
            List.of("small", "big-0", "big-1", "big-2"), List.of("big-3"));
        assertThat(pages.get(1).getString("fields.sections[0].body")).hasSize(HARD_BOUND);
        assertThat(pages.get(1).getLong("fields.remaining")).isZero();
        assertThat(OutlineCalls.page(surface, document, "outline", Optional.empty())
            .getList("fields.sections")).as("the outline holds all five on one page").hasSize(5);
    }

    @Test
    void a_document_without_sections_answers_an_empty_page_with_totals_of_zero_on_rest() {
        withoutSections(Surface.REST);
    }

    @Test
    void a_document_without_sections_answers_an_empty_page_with_totals_of_zero_on_mcp() {
        withoutSections(Surface.MCP);
    }

    private static void withoutSections(Surface surface) {
        String document = "outline-empty-" + surface.name().toLowerCase(Locale.ROOT);
        SectionCalls.document(document);

        for (String include : List.of("outline", "fulldocument")) {
            JsonPath page = OutlineCalls.page(surface, document, include, Optional.empty());
            assertThat(page.getList("fields.sections")).as(include).isEmpty();
            assertThat(page.getMap("fields.totals")).as(include).isEqualTo(Map.of("section_count", 0,
                "size", 0, "tokens_estimated", 0));
            assertThat(page.getLong("fields.remaining")).as(include).isZero();
            assertThat(page.getMap("fields")).as(include).doesNotContainKey("next_cursor");
        }
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.READER,
        augmentors = CallerPermissions.class)
    void the_reader_reads_the_outline_and_the_full_document_on_rest() {
        readByTheReader(Surface.REST);
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.READER,
        augmentors = CallerPermissions.class)
    void the_reader_reads_the_outline_and_the_full_document_on_mcp() {
        readByTheReader(Surface.MCP);
    }

    private static void readByTheReader(Surface surface) {
        for (String include : List.of("outline", "fulldocument")) {
            OutlineCalls.Answer answer = OutlineCalls.read(surface, "outline-reader-absent", include,
                Optional.empty());
            assertThat(answer.reason()).as("an absent document: " + answer.raw()).isEqualTo("NOT_FOUND");
            OutlineCalls.Answer read = OutlineCalls.read(surface, "outline-reader", include, Optional.empty());
            assertThat(read.refused()).as(read.raw()).isFalse();
            assertThat(read.body().getList("fields.sections.slug")).containsExactly("intro");
        }
    }

    @Test
    void a_scope_the_caller_does_not_see_answers_not_found_on_rest() {
        invisibleScope(Surface.REST);
    }

    @Test
    void a_scope_the_caller_does_not_see_answers_not_found_on_mcp() {
        invisibleScope(Surface.MCP);
    }

    private static void invisibleScope(Surface surface) {
        for (String scope : new String[] {DatabaseResource.PRIVATE, DatabaseResource.OTHER, "no-such-scope"}) {
            for (String include : List.of("outline", "fulldocument")) {
                OutlineCalls.Answer answer = OutlineCalls.readIn(surface, scope, "default", WALKED, include,
                    Optional.empty());
                assertThat(answer.reason()).as(scope + ": " + answer.raw()).isEqualTo("NOT_FOUND");
                if (surface == Surface.REST) {
                    assertThat(answer.status()).isEqualTo(404);
                }
            }
        }
    }

    /** The document of the walk, laid down once: its slugs in the order they were laid down. */
    private static synchronized List<String> walked() {
        List<String> slugs = new ArrayList<>();
        for (int i = 0; i < WALKED_SECTIONS; i++) {
            slugs.add(slug(i));
        }
        if (SectionCalls.count("SELECT count(*) FROM document WHERE slug = '" + WALKED + "'") == 0) {
            SectionCalls.document(WALKED);
            for (int i = 0; i < WALKED_SECTIONS; i++) {
                SectionCalls.laid(WALKED, slug(i), "Part " + i, body(i));
            }
        }
        return slugs;
    }

    /** The slugs run against the alphabet, so that the order of the outline is not the order of the slugs. */
    private static String slug(int i) {
        return String.format("s%03d", WALKED_SECTIONS - i);
    }

    /** Bodies of varying size, with characters of two and three bytes in UTF-8. */
    private static String body(int i) {
        return "Teil " + i + " – ä".repeat(1 + i % 7);
    }
}
