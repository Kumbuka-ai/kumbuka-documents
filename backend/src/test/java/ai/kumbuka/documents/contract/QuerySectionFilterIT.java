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
import ai.kumbuka.documents.contract.OutlineCalls.Surface;
import ai.kumbuka.documents.contract.QueryCalls.Way;
import ai.kumbuka.documents.platform.CallerPermissions;
import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import io.quarkus.test.security.TestSecurity;
import io.restassured.path.json.JsonPath;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The target {@code section} of query (REA-0001 S8; the concept of the
 * documents, section 6), against the running service and PostgreSQL under the
 * real roles, with the platform's read contract staged (C22.3): every field of
 * a section with at least one operator, and the fields of the document under
 * {@code document/}, the same on {@code GET}, on {@code POST .../$query} and on
 * the tool; the tags of a section and of its document kept apart; the trash
 * view of sections; and the object of a section member by member as a read
 * with {@code include=meta} shows it, but for {@code derived},
 * {@code tokens_estimated} after {@code size}, the state of its machine
 * summary and its document. The documents and their sections are laid
 * down past every policy in a scope of their own, so that the test chooses
 * every value a filter compares; the sections each filter selects are
 * written out here, and the object of a section is compared with the answer
 * of the read, as the order of the step asks.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
class QuerySectionFilterIT {

    private static final String SCOPE = "query-sections";
    private static final String DEFAULT = "default";
    private static final String ROUTER = "component:router";
    private static final String ARCHIVE = "default/handbuch/archive";
    private static final String GUIDE_INTRO = "default/guide/intro";
    private static final String INTRO = "default/handbuch/intro";
    private static final String SETUP = "default/handbuch/setup";
    private static final String OLD_INTRO = "default/old/intro";
    private static final String REMOVED = "default/handbuch/removed";
    private static final String REPORTS_INTRO = "reports/handbuch/intro";

    @BeforeAll
    static void layDownTheSections() {
        String scopeId = DatabaseResource.scope(SCOPE);
        QueryCalls.seeded(scopeId, DEFAULT, "handbuch", Map.of("title", "'Handbook'", "purpose", "'Install'",
            "version", "2"), List.of(ROUTER));
        QueryCalls.seeded(scopeId, DEFAULT, "guide", Map.of("title", "'Guide'", "purpose", "'Operate'"),
            List.of("team:a"));
        QueryCalls.seeded(scopeId, DEFAULT, "old", Map.of("title", "'Old'", "existence", "'trashed'", "trashed_by",
            "'" + DatabaseResource.WRITER + "'", "trashed_at", "'2026-06-02T00:00:00Z'"), List.of());
        QueryCalls.seeded(scopeId, "reports", "handbuch", Map.of("title", "'Handbook of reports'"), List.of());
        QueryCalls.seededSection(scopeId, DEFAULT, "handbuch", "intro", Map.of("title", "'Intro'", "body", "'Hello'",
            "created_at", "'2026-01-01T00:00:00Z'", "updated_at", "'2026-01-02T00:00:00Z'"), List.of("team:a"));
        QueryCalls.seededSection(scopeId, DEFAULT, "handbuch", "setup", Map.ofEntries(
            Map.entry("title", "'Setup guide'"), Map.entry("body", "'\u00dcn\u00efcode'"),
            Map.entry("language_effective", "'de'"), Map.entry("availability", "'inactive'"),
            Map.entry("valid_from", "'2026-01-01T00:00:00Z'"), Map.entry("valid_until", "'2026-02-01T00:00:00Z'"),
            Map.entry("protected", "true"), Map.entry("version", "3"), Map.entry("created_at", "'2026-02-01T00:00:00Z'"),
            Map.entry("updated_at", "'2026-02-05T00:00:00Z'")), List.of("team:b", ROUTER));
        QueryCalls.seededSection(scopeId, DEFAULT, "handbuch", "archive", Map.of("title", "'Archive'", "body", "'Old'",
            "availability", "'archived'", "valid_until", "'2026-02-01T00:00:00Z'", "version", "2", "created_at",
            "'2026-03-01T00:00:00Z'", "updated_at", "'2026-03-02T00:00:00Z'"), List.of());
        QueryCalls.seededSection(scopeId, DEFAULT, "handbuch", "removed", Map.of("title", "'Removed'", "existence",
            "'removed'", "created_at", "'2026-05-01T00:00:00Z'"), List.of());
        QueryCalls.seededSection(scopeId, DEFAULT, "guide", "intro", Map.of("title", "'Guide intro'", "body",
            "'Welcome'", "valid_until", "'2099-01-01T00:00:00Z'", "version", "5", "created_at",
            "'2026-04-01T00:00:00Z'", "updated_at", "'2026-04-02T00:00:00Z'"), List.of());
        QueryCalls.seededSection(scopeId, DEFAULT, "old", "intro", Map.of("title", "'Old intro'"), List.of());
        QueryCalls.seededSection(scopeId, "reports", "handbuch", "intro", Map.of("title", "'Intro of reports'"),
            List.of(ROUTER));
    }

    @Test
    void every_field_of_a_section_and_of_its_document_selects_the_same_sections_on_every_way_in() {
        Map<String, List<String>> expected = new LinkedHashMap<>();
        expected.put("slug eq 'intro'", List.of(GUIDE_INTRO, INTRO));
        expected.put("title ne 'Intro'", List.of(ARCHIVE, GUIDE_INTRO, SETUP));
        expected.put("contains(title, 'intro')", List.of(GUIDE_INTRO));
        expected.put("startswith(title, 'Setup')", List.of(SETUP));
        expected.put("endswith(title, 'guide')", List.of(SETUP));
        expected.put("title gt 'B' and title lt 'I'", List.of(GUIDE_INTRO));
        expected.put("language_effective eq 'de'", List.of(SETUP));
        expected.put("language_effective in ('en', 'fr')", List.of(ARCHIVE, GUIDE_INTRO, INTRO));
        expected.put("ordinal eq 1", List.of(GUIDE_INTRO, INTRO));
        expected.put("ordinal gt 1", List.of(ARCHIVE, SETUP));
        expected.put("ordinal ge 2 and ordinal lt 3", List.of(SETUP));
        expected.put("ordinal le 1 and ordinal ne 3", List.of(GUIDE_INTRO, INTRO));
        expected.put("ordinal in (2, 3)", List.of(ARCHIVE, SETUP));
        expected.put("size eq 5", List.of(INTRO));
        expected.put("size eq 9", List.of(SETUP));
        expected.put("size gt 5", List.of(GUIDE_INTRO, SETUP));
        expected.put("size lt 5", List.of(ARCHIVE));
        expected.put("availability eq 'expired'", List.of(SETUP));
        expected.put("availability eq 'active'", List.of(GUIDE_INTRO, INTRO));
        expected.put("availability eq 'archived'", List.of(ARCHIVE));
        expected.put("availability eq 'inactive'", List.of());
        expected.put("availability in ('expired', 'archived')", List.of(ARCHIVE, SETUP));
        expected.put("availability ne 'active'", List.of(ARCHIVE, SETUP));
        expected.put("startswith(availability, 'exp')", List.of(SETUP));
        expected.put("valid_until eq null", List.of(INTRO));
        expected.put("valid_until ne null", List.of(ARCHIVE, GUIDE_INTRO, SETUP));
        expected.put("valid_until gt 2026-06-01T00:00:00Z", List.of(GUIDE_INTRO));
        expected.put("valid_from eq null", List.of(ARCHIVE, GUIDE_INTRO, INTRO));
        expected.put("valid_from lt 2026-06-01T00:00:00+01:00", List.of(SETUP));
        expected.put("valid_from ne 2026-01-01T00:00:00Z", List.of(ARCHIVE, GUIDE_INTRO, INTRO));
        expected.put("protected eq true", List.of(SETUP));
        expected.put("protected eq false", List.of(ARCHIVE, GUIDE_INTRO, INTRO));
        expected.put("true ne protected", List.of(ARCHIVE, GUIDE_INTRO, INTRO));
        expected.put("protected ne false", List.of(SETUP));
        expected.put("version eq 3", List.of(SETUP));
        expected.put("version gt 1", List.of(ARCHIVE, GUIDE_INTRO, SETUP));
        expected.put("version le 2", List.of(ARCHIVE, INTRO));
        expected.put("created_at gt 2026-02-15T00:00:00Z", List.of(ARCHIVE, GUIDE_INTRO));
        expected.put("created_at le 2026-02-01T00:00:00Z", List.of(INTRO, SETUP));
        expected.put("updated_at ge 2026-02-05T00:00:00Z", List.of(ARCHIVE, GUIDE_INTRO, SETUP));
        expected.put("updated_at lt 2026-01-03T00:00:00Z", List.of(INTRO));
        expected.put("tags/any(t: t eq 'team:a')", List.of(INTRO));
        expected.put("tags/any(t: t eq '" + ROUTER + "')", List.of(SETUP));
        expected.put("tags/all(t: t eq 'team:a')", List.of(ARCHIVE, GUIDE_INTRO, INTRO));
        expected.put("tags/any(t: t in ('team:a', 'team:b'))", List.of(INTRO, SETUP));
        expected.put("tags/any(t: t eq 'never:declared')", List.of());
        expected.put("derived_summary_state eq 'absent'", List.of(ARCHIVE, GUIDE_INTRO, INTRO, SETUP));
        expected.put("derived_summary_state in ('present', 'stale')", List.of());
        expected.put("document/slug eq 'handbuch'", List.of(ARCHIVE, INTRO, SETUP));
        expected.put("document/title eq 'Guide'", List.of(GUIDE_INTRO));
        expected.put("document/purpose ne 'Install'", List.of(GUIDE_INTRO));
        expected.put("document/version eq 2", List.of(ARCHIVE, INTRO, SETUP));
        expected.put("document/language eq 'en'", List.of(ARCHIVE, GUIDE_INTRO, INTRO, SETUP));
        expected.put("document/summary eq null", List.of(ARCHIVE, GUIDE_INTRO, INTRO, SETUP));
        expected.put("document/folder eq 'default'", List.of(ARCHIVE, GUIDE_INTRO, INTRO, SETUP));
        expected.put("document/trashed_by eq null", List.of(ARCHIVE, GUIDE_INTRO, INTRO, SETUP));
        expected.put("document/created_at eq 2026-12-14T06:00:00Z", List.of(ARCHIVE, GUIDE_INTRO, INTRO, SETUP));
        expected.put("startswith(document/title, 'Hand')", List.of(ARCHIVE, INTRO, SETUP));
        expected.put("document/tags/any(t: t eq '" + ROUTER + "')", List.of(ARCHIVE, INTRO, SETUP));
        expected.put("document/tags/all(t: t eq 'team:a')", List.of(GUIDE_INTRO));
        expected.put("document/derived_summary_state ne 'present'", List.of(ARCHIVE, GUIDE_INTRO, INTRO, SETUP));
        expected.put("document/slug eq 'handbuch' and tags/any(t: t eq 'team:a') and not (protected eq true)",
            List.of(INTRO));
        expected.forEach((filter, paths) -> {
            for (Way way : Way.values()) {
                assertThat(QueryCalls.sectionPaths(QueryCalls.page(way, SCOPE, DEFAULT, sections(filter))))
                    .as(way + ": " + filter).containsExactlyElementsOf(paths);
            }
        });
    }

    @Test
    void the_folder_of_a_section_is_the_folder_of_its_document_and_the_folder_star_reads_every_folder() {
        for (Way way : Way.values()) {
            assertThat(QueryCalls.sectionPaths(QueryCalls.page(way, SCOPE, "*", sections(
                "document/folder in ('reports')")))).as(way.toString()).containsExactly(REPORTS_INTRO);
            assertThat(QueryCalls.sectionPaths(QueryCalls.page(way, SCOPE, "*", sections(
                "document/slug eq 'handbuch' and slug eq 'intro'")))).as(way.toString())
                .containsExactly(INTRO, REPORTS_INTRO);
            assertThat(QueryCalls.sectionPaths(QueryCalls.page(way, SCOPE, "*", sections(
                "tags/any(t: t eq '" + ROUTER + "')")))).as(way + ": the tags of the sections")
                .containsExactly(REPORTS_INTRO, SETUP);
            assertThat(QueryCalls.sectionPaths(QueryCalls.page(way, SCOPE, "*", sections(
                "document/tags/any(t: t eq '" + ROUTER + "')")))).as(way + ": the tags of the documents")
                .containsExactly(ARCHIVE, INTRO, SETUP);
        }
    }

    @Test
    void the_tags_of_a_section_find_no_tag_of_its_document_and_those_of_the_document_none_of_the_section() {
        for (Way way : Way.values()) {
            assertThat(QueryCalls.sectionPaths(QueryCalls.page(way, SCOPE, DEFAULT, sections(
                "tags/any(t: t eq 'team:a')")))).as(way + ": team:a is on the section intro and the document guide")
                .containsExactly(INTRO).doesNotContain(GUIDE_INTRO);
            assertThat(QueryCalls.sectionPaths(QueryCalls.page(way, SCOPE, DEFAULT, sections(
                "document/tags/any(t: t eq 'team:a')")))).as(way.toString()).containsExactly(GUIDE_INTRO);
            assertThat(QueryCalls.sectionPaths(QueryCalls.page(way, SCOPE, DEFAULT, sections(
                "document/tags/any(t: t eq 'team:b')")))).as(way + ": team:b is on a section alone").isEmpty();
            assertThat(QueryCalls.sectionPaths(QueryCalls.page(way, SCOPE, DEFAULT, sections(
                "tags/any(t: t eq '" + ROUTER + "')")))).as(way + ": the router is on the document handbuch and on "
                + "its section setup alone").containsExactly(SETUP);
        }
    }

    @Test
    void without_a_predicate_on_an_existence_only_live_sections_of_live_documents_come_and_with_one_the_filter() {
        for (Way way : Way.values()) {
            assertThat(QueryCalls.sectionPaths(QueryCalls.page(way, SCOPE, DEFAULT, sections(null))))
                .as(way + ": no section of the trash, no removed section")
                .containsExactly(ARCHIVE, GUIDE_INTRO, INTRO, SETUP);
            assertThat(QueryCalls.sectionPaths(QueryCalls.page(way, SCOPE, DEFAULT, sections("slug eq 'intro'"))))
                .as(way.toString()).containsExactly(GUIDE_INTRO, INTRO);
            assertThat(QueryCalls.sectionPaths(QueryCalls.page(way, SCOPE, DEFAULT, sections(
                "existence ne 'gone'")))).as(way + ": a predicate on the existence decides alone")
                .containsExactly(ARCHIVE, GUIDE_INTRO, INTRO, OLD_INTRO, REMOVED, SETUP);
            Map<String, Object> trashed = sections("existence eq 'trashed'");
            trashed.put("select", "existence");
            JsonPath trash = QueryCalls.page(way, SCOPE, DEFAULT, trashed);
            assertThat(QueryCalls.sectionPaths(trash)).as(way + ": a section reports the trash of its document")
                .containsExactly(OLD_INTRO);
            assertThat(trash.getList("objects.fields.existence")).containsExactly("trashed");
            assertThat(QueryCalls.sectionPaths(QueryCalls.page(way, SCOPE, DEFAULT, sections(
                "document/existence eq 'trashed'")))).as(way.toString()).containsExactly(OLD_INTRO);
            assertThat(QueryCalls.sectionPaths(QueryCalls.page(way, SCOPE, DEFAULT, sections(
                "document/existence eq 'live'")))).as(way + ": a predicate on the existence of the document decides "
                + "alone, the removed section of a live document among them")
                .containsExactly(ARCHIVE, GUIDE_INTRO, INTRO, REMOVED, SETUP);
            assertThat(QueryCalls.sectionPaths(QueryCalls.page(way, SCOPE, DEFAULT, sections(
                "existence eq 'removed'")))).as(way.toString()).containsExactly(REMOVED);
        }
    }

    @Test
    void the_whole_object_of_a_section_is_the_read_with_meta_but_for_derived_values_estimate_state_and_document() {
        for (String path : new String[] {"handbuch/setup", "handbuch/intro", "guide/intro"}) {
            JsonPath read = MoveCalls.readIn(Surface.REST, SCOPE, path, "meta", Optional.empty()).body();
            for (Way way : Way.values()) {
                Map<String, Object> whole = sections("document/slug eq '" + path.substring(0, path.indexOf('/'))
                    + "' and slug eq '" + path.substring(path.indexOf('/') + 1) + "'");
                whole.put("select", "*");
                JsonPath page = QueryCalls.page(way, SCOPE, DEFAULT, whole);
                assertThat(page.getList("objects")).as(way + " " + path).hasSize(1);
                Map<String, Object> fields = new LinkedHashMap<>(page.getMap("objects[0].fields"));
                assertThat(fields.remove("derived_summary_state")).as(way + " " + path).isEqualTo("absent");
                assertThat(((Number) fields.remove("tokens_estimated")).longValue()).as(way + " " + path
                    + ": the size divided by four, rounded up").isEqualTo((read.getLong("fields.size") + 3) / 4);
                assertThat(fields.remove("document")).as(way + " " + path).isEqualTo(path.startsWith("guide")
                    ? Map.of("title", "Guide", "purpose", "Operate") : Map.of("title", "Handbook", "purpose", "Install"));
                Map<String, Object> meta = new LinkedHashMap<>(read.getMap("fields"));
                assertThat(meta.remove("values")).as("the read with meta shows the values of the section, which no "
                    + "object of a query carries").isEqualTo(Map.of());
                assertThat(fields).as(way + " " + path + ": member by member the read with meta, without body")
                    .isEqualTo(meta).doesNotContainKey("body").doesNotContainKey("derived").doesNotContainKey("values");
                assertThat(page.getString("objects[0].address")).isEqualTo(read.getString("address"));
                assertThat(page.getString("objects[0].conflict_token")).isEqualTo(read.getString("conflict_token"));
                assertThat(page.getList("objects[0].next.call")).containsExactly(way == Way.MCP ? "documents_read"
                    : "read");
            }
        }
        JsonPath setup = QueryCalls.page(Way.GET, SCOPE, DEFAULT, sections("size eq 9"));
        assertThat(setup.getLong("objects[0].fields.size")).as("seven characters, nine bytes of UTF-8").isEqualTo(9L);
        assertThat(setup.getString("objects[0].fields.availability")).isEqualTo("expired");
    }

    /** The arguments of a query of sections with {@code filter}, where one is given. */
    private static Map<String, Object> sections(String filter) {
        Map<String, Object> arguments = new LinkedHashMap<>();
        arguments.put("target", "section");
        if (filter != null) {
            arguments.put("filter", filter);
        }
        return arguments;
    }
}
