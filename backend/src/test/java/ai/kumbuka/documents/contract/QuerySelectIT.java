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

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The selection of query (REA-0001 S8; the concept of the documents, section
 * 6, "The query surface", and section 7, "The hit and the answer"), against
 * the running service and PostgreSQL under the real roles (C22.3), on every
 * way in: the standard selection of each target member by member; the
 * complete object with {@code select=*}, member by member the read with
 * {@code include=meta} but for the known differences and the new members; a
 * list in another order and with a name twice, in the fixed order;
 * {@code totals} of a document equal to {@code totals} of its outline, and
 * {@code tokens_estimated} of a section at 0, 1, 4 and 5 bytes; the three ways
 * in alike; a walk over pages with a selection that changes from page to page;
 * every object naming under {@code omitted} beside its {@code fields} the
 * members its selection left out, and no read naming any; and every page,
 * empty ones among them, exactly {@code {objects, next_cursor}} whatever the
 * selection (C9.2). Every expectation is a literal
 * of the order or of the test, or the answer of read or of the outline,
 * never a constant of the service.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
class QuerySelectIT {

    private static final String SCOPE = "query-select";
    private static final String DEFAULT = "default";

    @BeforeAll
    static void layDownTheDocuments() {
        String scopeId = DatabaseResource.scope(SCOPE);
        QueryCalls.seeded(scopeId, DEFAULT, "alpha", Map.of("summary", "'A summary a person wrote.'"),
            List.of("select:a", "select:b"));
        QueryCalls.seededSection(scopeId, DEFAULT, "alpha", "intro", Map.of("body", "'abcde'"), List.of("select:s"));
        QueryCalls.seededSection(scopeId, DEFAULT, "alpha", "archived", Map.of("body", "'abc'", "availability",
            "'archived'"), List.of());
        QueryCalls.seededSection(scopeId, DEFAULT, "alpha", "expired", Map.of("body", "'ab'", "valid_until",
            "'2026-01-01T00:00:00Z'"), List.of());
        QueryCalls.seededSection(scopeId, DEFAULT, "alpha", "removed", Map.of("body", "'a'", "existence",
            "'removed'"), List.of());
        QueryCalls.derived(scopeId, DEFAULT, "alpha", Optional.empty(), "summary", 1);
        QueryCalls.derived(scopeId, DEFAULT, "alpha", Optional.of("intro"), "summary", 1);
        QueryCalls.seeded(scopeId, DEFAULT, "bravo", Map.of(), List.of());
        QueryCalls.seeded(scopeId, DEFAULT, "sizes", Map.of(), List.of());
        for (String[] sized : new String[][] {{"s0", ""}, {"s1", "a"}, {"s4", "abcd"}, {"s5", "abcde"}}) {
            QueryCalls.seededSection(scopeId, DEFAULT, "sizes", sized[0], Map.of("body", "'" + sized[1] + "'"),
                List.of());
        }
        for (String slug : new String[] {"charlie", "delta", "echo", "foxtrot"}) {
            QueryCalls.seeded(scopeId, DEFAULT, slug, Map.of(), List.of("select:a"));
            QueryCalls.seededSection(scopeId, DEFAULT, slug, "part", Map.of(), List.of());
        }
    }

    @Test
    void the_standard_selection_of_a_document_carries_its_cheap_members_on_a_page_of_the_contract_shape() {
        JsonPath read = MoveCalls.readIn(Surface.REST, SCOPE, "alpha", "meta", Optional.empty()).body();
        JsonPath outline = OutlineCalls.readIn(Surface.REST, SCOPE, DEFAULT, "alpha", "outline", Optional.empty())
            .body();
        for (Way way : Way.values()) {
            JsonPath page = QueryCalls.page(way, SCOPE, DEFAULT, Map.of("filter", "slug eq 'alpha'"));
            assertThat(page.getMap("objects[0].fields").keySet()).as(way + ": the cheap members, in their order")
                .containsExactly("title", "purpose", "summary", "version", "derived_summary_state", "totals");
            assertThat(page.getMap("$").keySet()).as(way + ": the page is objects alone (C9.2)")
                .containsExactly("objects");
            for (String member : new String[] {"title", "purpose", "summary", "version"}) {
                assertThat(page.getString("objects[0].fields." + member)).as(way + ": " + member + " as read shows it")
                    .isEqualTo(read.getString("fields." + member));
            }
            assertThat(page.getString("objects[0].fields.derived_summary_state")).isEqualTo("present");
            assertThat(page.getMap("objects[0].fields.totals")).as(way + ": the totals of the outline")
                .isEqualTo(outline.getMap("fields.totals"));

            JsonPath bravo = QueryCalls.page(way, SCOPE, DEFAULT, Map.of("filter", "slug eq 'bravo'"));
            assertThat(bravo.getMap("objects[0].fields").keySet()).as(way + ": a member without a value stays "
                + "absent").containsExactly("title", "purpose", "version", "derived_summary_state", "totals");
        }
    }

    @Test
    void the_standard_selection_of_a_section_carries_its_cheap_members_on_a_page_of_the_contract_shape() {
        JsonPath read = MoveCalls.readIn(Surface.REST, SCOPE, "alpha/intro", "meta", Optional.empty()).body();
        for (Way way : Way.values()) {
            JsonPath page = QueryCalls.page(way, SCOPE, DEFAULT, sections("document/slug eq 'alpha' and slug eq "
                + "'intro'", null));
            assertThat(page.getMap("objects[0].fields").keySet()).as(way + ": the cheap members, in their order")
                .containsExactly("title", "size", "tokens_estimated", "availability", "version",
                    "derived_summary_state", "document");
            assertThat(page.getMap("$").keySet()).as(way + ": the page is objects alone (C9.2)")
                .containsExactly("objects");
            for (String member : new String[] {"title", "size", "availability", "version"}) {
                assertThat(page.getString("objects[0].fields." + member)).as(way + ": " + member + " as read shows it")
                    .isEqualTo(read.getString("fields." + member));
            }
            assertThat(page.getLong("objects[0].fields.tokens_estimated")).as("five bytes").isEqualTo(2L);
            assertThat(page.getString("objects[0].fields.derived_summary_state")).isEqualTo("present");
            assertThat(page.getMap("objects[0].fields.document")).isEqualTo(Map.of("title", "Title of alpha",
                "purpose", "What alpha is for."));
        }
    }

    @Test
    void every_member_of_a_document_is_the_read_with_meta_but_for_derived_values_its_summary_state_and_totals() {
        JsonPath read = MoveCalls.readIn(Surface.REST, SCOPE, "alpha", "meta", Optional.empty()).body();
        assertThat(read.getMap("fields")).as("the read shows the derived summary").containsKey("derived");
        for (Surface surface : Surface.values()) {
            assertThat(MoveCalls.readIn(surface, SCOPE, "alpha", "meta", Optional.empty()).body().getMap("$"))
                .as(surface + ": a read names nothing omitted").doesNotContainKey("omitted");
            assertThat(MoveCalls.readIn(surface, SCOPE, "alpha/intro", "meta", Optional.empty()).body().getMap("$"))
                .as(surface + ": nor does the read of a section").doesNotContainKey("omitted");
        }
        for (Way way : Way.values()) {
            JsonPath page = QueryCalls.page(way, SCOPE, DEFAULT, Map.of("filter", "slug eq 'alpha'", "select", "*"));
            assertThat(page.getMap("$").keySet()).as(way + ": the page is objects alone").containsExactly("objects");
            Map<String, Object> fields = new LinkedHashMap<>(page.getMap("objects[0].fields"));
            assertThat(fields.keySet()).as(way + ": the complete object in its fixed order").containsExactly("title",
                "purpose", "language", "summary", "existence", "version", "created_at", "updated_at", "tags",
                "derived_summary_state", "totals");
            assertThat(fields.remove("derived_summary_state")).isEqualTo("present");
            assertThat(fields.remove("totals")).isNotNull();
            Map<String, Object> meta = new LinkedHashMap<>(read.getMap("fields"));
            meta.remove("derived");
            assertThat(meta.remove("values")).as("a document of default holds no value").isEqualTo(Map.of());
            assertThat(fields).as(way + ": member by member the read with meta, without derived and values")
                .isEqualTo(meta);
            assertThat(page.getString("objects[0].address")).isEqualTo(read.getString("address"));
            assertThat(page.getString("objects[0].conflict_token")).isEqualTo(read.getString("conflict_token"));
        }
    }

    @Test
    void every_member_of_a_section_is_the_read_with_meta_but_for_derived_and_values_its_estimate_state_and_document() {
        for (String section : new String[] {"intro", "expired"}) {
            JsonPath read = MoveCalls.readIn(Surface.REST, SCOPE, "alpha/" + section, "meta", Optional.empty())
                .body();
            for (Way way : Way.values()) {
                JsonPath page = QueryCalls.page(way, SCOPE, DEFAULT, sections("document/slug eq 'alpha' and slug eq '"
                    + section + "'", "*"));
                assertThat(page.getMap("$").keySet()).as(way + ": the page is objects alone")
                    .containsExactly("objects");
                Map<String, Object> fields = new LinkedHashMap<>(page.getMap("objects[0].fields"));
                List<String> order = new ArrayList<>(List.of("slug", "title", "ordinal", "size", "tokens_estimated",
                    "language_effective", "availability", "protected", "existence", "version", "created_at",
                    "updated_at", "tags", "derived_summary_state", "document"));
                if (section.equals("expired")) {
                    order.add(order.indexOf("protected"), "valid_until");
                }
                assertThat(fields.keySet()).as(way + " " + section + ": the complete object in its fixed order")
                    .containsExactlyElementsOf(order);
                assertThat(((Number) fields.remove("tokens_estimated")).longValue())
                    .as("the size divided by four, rounded up").isEqualTo((read.getLong("fields.size") + 3) / 4);
                assertThat(fields.remove("derived_summary_state")).isEqualTo(section.equals("intro") ? "present"
                    : "absent");
                assertThat(fields.remove("document")).isEqualTo(Map.of("title", "Title of alpha", "purpose",
                    "What alpha is for."));
                Map<String, Object> meta = new LinkedHashMap<>(read.getMap("fields"));
                meta.remove("derived");
                assertThat(meta.remove("values")).as("the read with meta shows the values of the section, which no "
                    + "object of a query carries").isEqualTo(Map.of());
                assertThat(fields).as(way + " " + section + ": member by member the read with meta").isEqualTo(meta);
            }
        }
    }

    @Test
    void each_object_names_the_members_its_selection_left_out() {
        List<String> everyDocumentMember = List.of("title", "purpose", "language", "summary", "existence",
            "trashed_by", "trashed_at", "version", "created_at", "updated_at", "creator", "contributor", "tags",
            "derived_summary_state", "totals");
        List<String> everySectionMember = List.of("slug", "title", "ordinal", "size", "tokens_estimated",
            "language_effective", "availability", "valid_from", "valid_until", "protected", "existence", "version",
            "created_at", "updated_at", "creator", "contributor", "tags", "derived_summary_state", "document");
        Map<String, List<String>> documents = new LinkedHashMap<>();
        documents.put("", List.of("language", "existence", "trashed_by", "trashed_at", "created_at", "updated_at",
            "creator", "contributor", "tags"));
        documents.put("title", List.of("purpose", "language", "summary", "existence", "trashed_by", "trashed_at",
            "version", "created_at", "updated_at", "creator", "contributor", "tags", "derived_summary_state",
            "totals"));
        documents.put("version, title, title", List.of("purpose", "language", "summary", "existence", "trashed_by",
            "trashed_at", "created_at", "updated_at", "creator", "contributor", "tags", "derived_summary_state",
            "totals"));
        documents.put("*", List.of());
        documents.put(String.join(",", everyDocumentMember), List.of());
        Map<String, List<String>> sections = new LinkedHashMap<>();
        sections.put("", List.of("slug", "ordinal", "language_effective", "valid_from", "valid_until", "protected",
            "existence", "created_at", "updated_at", "creator", "contributor", "tags"));
        sections.put("title", List.of("slug", "ordinal", "size", "tokens_estimated", "language_effective",
            "availability", "valid_from", "valid_until", "protected", "existence", "version", "created_at",
            "updated_at", "creator", "contributor", "tags", "derived_summary_state", "document"));
        sections.put("version, title, title", List.of("slug", "ordinal", "size", "tokens_estimated",
            "language_effective", "availability", "valid_from", "valid_until", "protected", "existence",
            "created_at", "updated_at", "creator", "contributor", "tags", "derived_summary_state", "document"));
        sections.put("*", List.of());
        sections.put(String.join(",", everySectionMember), List.of());
        for (Way way : Way.values()) {
            documents.forEach((select, omitted) -> namesOmitted(way, documentsOf("slug in ('alpha', 'bravo')",
                select), omitted, 2));
            sections.forEach((select, omitted) -> namesOmitted(way, sections("document/slug eq 'alpha'",
                select.isEmpty() ? null : select), omitted, 3));
            JsonPath summary = namesOmitted(way, documentsOf("slug eq 'bravo'", "summary"), List.of("title",
                "purpose", "language", "existence", "trashed_by", "trashed_at", "version", "created_at", "updated_at",
                "creator", "contributor", "tags", "derived_summary_state", "totals"), 1);
            assertThat(summary.getMap("objects[0].fields")).as(way + ": a document without an authored summary "
                + "carries none, and summary, chosen, is not named as omitted").isEmpty();
        }
    }

    /**
     * That every object of the page of {@code arguments} on {@code way}, of
     * which there are {@code objects}, carries {@code omitted} beside its
     * {@code fields} as {@code expected}, in this order, and none where
     * {@code expected} is empty; that no {@code fields} holds it; and that the
     * page is exactly {@code objects} and, where one follows, {@code next_cursor}.
     */
    private static JsonPath namesOmitted(Way way, Map<String, Object> arguments, List<String> expected,
                                         int objects) {
        JsonPath page = QueryCalls.page(way, SCOPE, DEFAULT, arguments);
        String what = way + " " + arguments;
        assertThat(page.getMap("$").keySet()).as(what + ": the page is objects alone (C9.2)")
            .containsExactly("objects");
        assertThat(page.getList("objects")).as(what).hasSize(objects);
        for (int at = 0; at < objects; at++) {
            Map<String, Object> object = page.getMap("objects[" + at + "]");
            assertThat(page.getMap("objects[" + at + "].fields")).as(what + ": fields names nothing omitted")
                .doesNotContainKey("omitted");
            if (expected.isEmpty()) {
                assertThat(object.keySet()).as(what + ": nothing left out, no omitted")
                    .containsExactlyInAnyOrder("address", "fields", "conflict_token", "next");
            } else {
                assertThat(object.keySet()).as(what).containsExactlyInAnyOrder("address", "fields", "conflict_token",
                    "next", "omitted");
                assertThat(page.getList("objects[" + at + "].omitted", String.class)).as(what + ": in the order of the "
                    + "complete object").containsExactlyElementsOf(expected);
            }
        }
        return page;
    }

    /** The arguments of a query of documents with {@code filter} and {@code select}, none where it is empty. */
    private static Map<String, Object> documentsOf(String filter, String select) {
        Map<String, Object> arguments = new LinkedHashMap<>();
        arguments.put("filter", filter);
        if (!select.isEmpty()) {
            arguments.put("select", select);
        }
        return arguments;
    }

    @Test
    void a_list_in_another_order_and_with_a_name_twice_gives_the_fixed_order() {
        for (Way way : Way.values()) {
            JsonPath document = QueryCalls.page(way, SCOPE, DEFAULT, Map.of("filter", "slug eq 'alpha'", "select",
                "totals, tags,title ,tags"));
            assertThat(document.getMap("objects[0].fields").keySet()).as(way.toString())
                .containsExactly("title", "tags", "totals");
            assertThat(document.getList("objects[0].fields.tags")).containsExactly("select:a", "select:b");
            assertThat(document.getMap("$").keySet()).containsExactly("objects");

            JsonPath section = QueryCalls.page(way, SCOPE, DEFAULT, sections("document/slug eq 'alpha' and slug eq "
                + "'intro'", "document,tags,slug,size,slug"));
            assertThat(section.getMap("objects[0].fields").keySet()).as(way.toString())
                .containsExactly("slug", "size", "tags", "document");
            assertThat(section.getList("objects[0].fields.tags")).containsExactly("select:s");
            assertThat(section.getMap("$").keySet()).containsExactly("objects");

            JsonPath named = QueryCalls.page(way, SCOPE, DEFAULT, Map.of("filter", "slug eq 'bravo'", "select",
                "totals,derived_summary_state,tags,contributor,creator,updated_at,created_at,version,trashed_at,"
                    + "trashed_by,existence,summary,language,purpose,title"));
            assertThat(named.getMap("objects[0].fields").keySet()).as(way + ": a list of every member is the "
                + "complete object, the members without a value absent").containsExactly("title", "purpose",
                "language", "existence", "version", "created_at", "updated_at", "tags", "derived_summary_state",
                "totals");
        }
    }

    @Test
    void the_totals_of_a_document_are_those_of_its_outline_with_archived_expired_and_no_sections() {
        for (String slug : new String[] {"alpha", "bravo", "sizes"}) {
            JsonPath outline = OutlineCalls.readIn(Surface.REST, SCOPE, DEFAULT, slug, "outline", Optional.empty())
                .body();
            for (Way way : Way.values()) {
                JsonPath page = QueryCalls.page(way, SCOPE, DEFAULT, Map.of("filter", "slug eq '" + slug + "'",
                    "select", "totals"));
                assertThat(page.getMap("objects[0].fields.totals")).as(way + " " + slug)
                    .isEqualTo(outline.getMap("fields.totals"));
            }
        }
        JsonPath alpha = QueryCalls.page(Way.GET, SCOPE, DEFAULT, Map.of("filter", "slug eq 'alpha'"));
        assertThat(alpha.getLong("objects[0].fields.totals.section_count")).as("intro, archived, expired, removed")
            .isEqualTo(4L);
        assertThat(alpha.getLong("objects[0].fields.totals.size")).as("5 + 3 + 2 + 1 bytes").isEqualTo(11L);
        assertThat(alpha.getLong("objects[0].fields.totals.tokens_estimated")).isEqualTo(3L);
        JsonPath bravo = QueryCalls.page(Way.GET, SCOPE, DEFAULT, Map.of("filter", "slug eq 'bravo'"));
        assertThat(bravo.getMap("objects[0].fields.totals")).as("a document without a section")
            .isEqualTo(Map.of("section_count", 0, "size", 0, "tokens_estimated", 0));
    }

    @Test
    void the_estimate_of_a_section_is_its_size_divided_by_four_rounded_up_at_0_1_4_and_5_bytes() {
        for (Way way : Way.values()) {
            JsonPath page = QueryCalls.page(way, SCOPE, DEFAULT, sections("document/slug eq 'sizes'",
                "slug,size,tokens_estimated"));
            assertThat(page.getList("objects.fields.slug")).containsExactly("s0", "s1", "s4", "s5");
            assertThat(page.getList("objects.fields.size", Long.class)).containsExactly(0L, 1L, 4L, 5L);
            assertThat(page.getList("objects.fields.tokens_estimated", Long.class)).as(way.toString())
                .containsExactly(0L, 1L, 1L, 2L);
        }
    }

    @Test
    void the_three_ways_in_answer_the_same_selection_alike() {
        List<Map<String, Object>> asked = new ArrayList<>();
        asked.add(Map.of("filter", "slug ne 'none'"));
        asked.add(Map.of("filter", "slug ne 'none'", "select", "*"));
        asked.add(Map.of("filter", "slug ne 'none'", "select", "tags,title"));
        asked.add(sections("document/slug ne 'none'", null));
        asked.add(sections("document/slug ne 'none'", "*"));
        asked.add(sections("document/slug ne 'none'", "document,tags"));
        for (Map<String, Object> arguments : asked) {
            JsonPath get = QueryCalls.page(Way.GET, SCOPE, DEFAULT, arguments);
            for (Way way : new Way[] {Way.BODY, Way.MCP}) {
                JsonPath other = QueryCalls.page(way, SCOPE, DEFAULT, arguments);
                assertThat(other.getList("objects.address")).as(way + " " + arguments)
                    .isEqualTo(get.getList("objects.address"));
                assertThat(other.getList("objects.fields")).as(way + " " + arguments)
                    .isEqualTo(get.getList("objects.fields"));
                assertThat(other.getMap("$").keySet()).as(way + " " + arguments).isEqualTo(get.getMap("$").keySet());
            }
        }
    }

    @Test
    void a_walk_whose_selection_changes_from_page_to_page_hands_out_every_object_once_without_gap() {
        String scopeId = DatabaseResource.scope(SCOPE);
        for (Way way : Way.values()) {
            assertThat(walk(way, Map.of(), 1).stream().flatMap(page -> QueryCalls.paths(page).stream()).toList())
                .as(way + ": every live document once, in the order of the store")
                .isEqualTo(QueryCalls.stored(scopeId, "existence = 'live'", "ORDER BY slug ASC"));
            assertThat(QueryCalls.sectionPaths(walk(way, Map.of("target", "section"), 2)))
                .as(way + ": every live section of a live document once, in the order of the store")
                .isEqualTo(QueryCalls.storedSections(scopeId, "s.existence = 'live' AND d.existence = 'live'",
                    "ORDER BY s.slug ASC, d.slug ASC"));
        }
    }

    /**
     * Every page of the query with {@code arguments} and {@code size} per
     * page, the selection of each page the next of {@code title}, {@code *},
     * none and {@code tags,version}, walked by the cursor the page before
     * handed out; each page of a list carries the members named, and the
     * walk ends within 50 pages.
     */
    private static List<JsonPath> walk(Way way, Map<String, Object> arguments, int size) {
        String[] selections = {"title", "*", null, "tags,version"};
        List<JsonPath> pages = new ArrayList<>();
        Optional<String> after = Optional.empty();
        do {
            String select = selections[pages.size() % selections.length];
            Map<String, Object> sent = new LinkedHashMap<>(arguments);
            sent.put("page_size", size);
            Optional.ofNullable(select).ifPresent(value -> sent.put("select", value));
            after.ifPresent(cursor -> sent.put("after", cursor));
            JsonPath page = QueryCalls.page(way, SCOPE, DEFAULT, sent);
            if ("title".equals(select) || "tags,version".equals(select)) {
                List<String> named = "title".equals(select) ? List.of("title") : List.of("version", "tags");
                assertThat(page.getList("objects.fields")).as(way + " page " + pages.size() + ": " + select)
                    .isNotEmpty().allSatisfy(fields -> assertThat(new ArrayList<Object>(((Map<?, ?>) fields)
                        .keySet())).containsExactlyElementsOf(named));
            }
            pages.add(page);
            after = Optional.ofNullable(page.getString("next_cursor"));
        } while (after.isPresent() && pages.size() < 50);
        assertThat(after).as(way + ": the walk ends").isEmpty();
        assertThat(pages.size()).as(way + ": several pages, so that the selection changed").isGreaterThan(4);
        return pages;
    }

    @Test
    void an_empty_page_is_objects_alone_whatever_the_selection() {
        for (Way way : Way.values()) {
            for (String select : new String[] {null, "*", "title,tags"}) {
                Map<String, Object> documents = new LinkedHashMap<>();
                documents.put("filter", "slug eq 'none'");
                Optional.ofNullable(select).ifPresent(value -> documents.put("select", value));
                JsonPath page = QueryCalls.page(way, SCOPE, DEFAULT, documents);
                assertThat(page.getList("objects")).as(way + " " + select).isEmpty();
                assertThat(page.getMap("$").keySet()).as(way + " " + select).containsExactly("objects");
                JsonPath section = QueryCalls.page(way, SCOPE, DEFAULT, sections("slug eq 'none'", select));
                assertThat(section.getMap("$").keySet()).as(way + " " + select).containsExactly("objects");
            }
        }
    }

    /** The arguments of a query of sections with {@code filter} and {@code select}, where given. */
    private static Map<String, Object> sections(String filter, String select) {
        Map<String, Object> arguments = new LinkedHashMap<>();
        arguments.put("target", "section");
        Optional.ofNullable(filter).ifPresent(value -> arguments.put("filter", value));
        Optional.ofNullable(select).ifPresent(value -> arguments.put("select", value));
        return arguments;
    }
}
