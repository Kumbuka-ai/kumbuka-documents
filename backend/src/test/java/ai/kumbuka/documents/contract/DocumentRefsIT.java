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
import ai.kumbuka.documents.platform.CallerPermissions;
import ai.kumbuka.documents.surface.AddressProduction;
import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import io.quarkus.test.security.TestSecurity;
import io.restassured.path.json.JsonPath;
import io.restassured.response.Response;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static ai.kumbuka.documents.contract.EdgeCalls.OWN;
import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The read of the edges of a document and of a section ({@code include=refs},
 * REA-0001 S8), on REST and on MCP, against the running service and PostgreSQL
 * under the real roles, with the platform's read contract staged (C22.3): both
 * directions, equal lines once, outgoing before incoming and each by source,
 * target and origin; a document with the edges of its sections, and the
 * neighbour whose slug begins with its slug, or matches it where an underscore
 * stood for any character, outside; no incoming edge from another scope, and an
 * edge into another scope cross-service-unchecked; the state computed on the
 * read, an edge on a removed section unresolved and one on a document in the
 * trash trashed, the trash marker (the other markers are {@code MarkerIT}'s);
 * pages of 200 by a keyset cursor, which a write between two pages neither
 * doubles nor gaps; every refusal of a cursor, of an invisible scope and of an
 * absent object. No call of this step moves a document to the trash, so the
 * test sets that state as the migrator bound to the tenant.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
class DocumentRefsIT {

    private static final int PAGE = 200;

    @Test
    void a_section_reads_its_edges_in_both_directions_each_once_and_in_order_on_rest() {
        sectionEdges(Surface.REST);
    }

    @Test
    void a_section_reads_its_edges_in_both_directions_each_once_and_in_order_on_mcp() {
        sectionEdges(Surface.MCP);
    }

    private static void sectionEdges(Surface surface) {
        String document = "refs-section-" + name(surface);
        String at = OWN + document;
        String memory = AddressProduction.MEMORY + "://example/thing/1";
        SectionCalls.document(document);
        String token = SectionCalls.laid(document, "intro", "Intro", "Body").getString("conflict_token");
        SectionCalls.laid(document, "usage", "Usage", "See " + at + "/intro and again " + at + "/intro, and " + at
            + ".");
        SectionCalls.laid(document, "notes", "Notes", "Back to `" + at + "/intro`.");
        EdgeCalls.written(Surface.REST, document, "intro", token, Map.of("body", "Out to " + memory + " and "
            + at + "/usage, twice: " + at + "/usage."));

        JsonPath page = EdgeCalls.page(surface, document, Optional.of("intro"), Optional.empty());

        assertThat(EdgeCalls.lines(page)).containsExactly(
            "outgoing " + at + "/intro " + at + "/usage prose resolved",
            "outgoing " + at + "/intro " + memory + " prose cross-service-unchecked",
            "incoming " + at + "/notes " + at + "/intro prose resolved",
            "incoming " + at + "/usage " + at + "/intro prose resolved");
        assertThat(page.getString("address")).isEqualTo(at + "/intro");
        assertThat(page.getString("conflict_token")).isEqualTo(SectionCalls.section(document, "intro")
            .getString("conflict_token"));
        assertThat(page.getLong("fields.remaining")).isZero();
        assertThat(page.getMap("fields")).doesNotContainKey("next_cursor");
        if (surface == Surface.REST) {
            assertThat(page.getList("next.call")).containsExactly("read");
        }
    }

    @Test
    void a_document_reads_the_edges_of_its_sections_and_no_neighbour_whose_slug_begins_like_its_own_on_rest() {
        documentEdges(Surface.REST);
    }

    @Test
    void a_document_reads_the_edges_of_its_sections_and_no_neighbour_whose_slug_begins_like_its_own_on_mcp() {
        documentEdges(Surface.MCP);
    }

    private static void documentEdges(Surface surface) {
        String a = "refs-p-" + name(surface);
        String ab = a + "b";
        String underscore = "refs_u" + name(surface);
        String neighbour = "refsku" + name(surface);
        String source = "refs-src-" + name(surface);
        for (String slug : List.of(a, ab, underscore, neighbour, source)) {
            SectionCalls.document(slug);
        }
        SectionCalls.laid(a, "one", "One", "Itself: " + OWN + a + "/one.");
        SectionCalls.laid(source, "s", "S", OWN + a + " " + OWN + a + "/one " + OWN + ab + " " + OWN + ab + "/x "
            + OWN + underscore + "/y " + OWN + neighbour + "/y");

        assertThat(EdgeCalls.walk(surface, a, Optional.empty())).containsExactly(
            "outgoing " + OWN + a + "/one " + OWN + a + "/one prose resolved",
            "incoming " + OWN + a + "/one " + OWN + a + "/one prose resolved",
            "incoming " + OWN + source + "/s " + OWN + a + " prose resolved",
            "incoming " + OWN + source + "/s " + OWN + a + "/one prose resolved");
        assertThat(EdgeCalls.walk(surface, underscore, Optional.empty())).as("an underscore is no wildcard")
            .containsExactly("incoming " + OWN + source + "/s " + OWN + underscore + "/y prose unresolved");
    }

    @Test
    @TestSecurity(user = DatabaseResource.SECOND, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    void no_edge_comes_in_from_another_scope_and_an_edge_into_another_scope_is_cross_service_unchecked_on_rest() {
        scopeBoundary(Surface.REST);
    }

    @Test
    @TestSecurity(user = DatabaseResource.SECOND, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    void no_edge_comes_in_from_another_scope_and_an_edge_into_another_scope_is_cross_service_unchecked_on_mcp() {
        scopeBoundary(Surface.MCP);
    }

    /** As the second member, who sees the shared scope and the private one and writes in both. */
    private static void scopeBoundary(Surface surface) {
        String target = "refs-scope-" + name(surface);
        String inside = "refs-scope-inside-" + name(surface);
        String outside = "refs-scope-outside-" + name(surface);
        SectionCalls.document(target);
        SectionCalls.document(inside);
        SectionCalls.laid(inside, "s", "S", "To " + OWN + target + ".");
        Response created = SectionCalls.json().body(SectionCalls.text(Map.of("slug", outside, "fields",
            Map.of("title", "Outside", "purpose", "Another scope.", "language", "en"))))
            .post("/api/" + DatabaseResource.PRIVATE + "/default");
        assertThat(created.statusCode()).as(created.asString()).isEqualTo(201);
        Response written = SectionCalls.json().body(SectionCalls.text(Map.of("fields", Map.of("title", "S", "body",
            "To " + OWN + target + "."))))
            .put("/api/" + DatabaseResource.PRIVATE + "/default/" + outside + "/s");
        assertThat(written.statusCode()).as(written.asString()).isEqualTo(201);

        assertThat(EdgeCalls.walk(surface, target, Optional.empty())).as("the caller sees both scopes")
            .containsExactly("incoming " + OWN + inside + "/s " + OWN + target + " prose resolved");
        OutlineCalls.Answer foreign = OutlineCalls.readIn(surface, DatabaseResource.PRIVATE, "default", outside,
            "refs", Optional.empty());
        assertThat(foreign.refused()).as(foreign.raw()).isFalse();
        assertThat(EdgeCalls.lines(foreign.body())).containsExactly("outgoing documents://" + DatabaseResource.PRIVATE
            + "/default/" + outside + "/s " + OWN + target + " prose cross-service-unchecked");
    }

    @Test
    void an_edge_on_a_removed_section_reads_unresolved_and_one_on_a_document_in_the_trash_trashed_on_rest() {
        gone(Surface.REST);
    }

    @Test
    void an_edge_on_a_removed_section_reads_unresolved_and_one_on_a_document_in_the_trash_trashed_on_mcp() {
        gone(Surface.MCP);
    }

    private static void gone(Surface surface) {
        String document = "refs-gone-" + name(surface);
        String trashed = "refs-trashed-" + name(surface);
        SectionCalls.document(document);
        SectionCalls.document(trashed);
        String token = SectionCalls.laid(document, "target", "Target", "Body").getString("conflict_token");
        SectionCalls.laid(document, "source", "Source", "To " + OWN + document + "/target and " + OWN + trashed + ".");
        String edge = "outgoing " + OWN + document + "/source ";
        assertThat(EdgeCalls.walk(surface, document, Optional.of("source"))).containsExactly(
            edge + OWN + document + "/target prose resolved", edge + OWN + trashed + " prose resolved");

        Response removed = SectionCalls.remove(document, "target", token);
        assertThat(removed.statusCode()).as(removed.asString()).isEqualTo(200);
        SectionCalls.trash(trashed);

        assertThat(EdgeCalls.walk(surface, document, Optional.of("source"))).containsExactly(
            edge + OWN + document + "/target prose unresolved", edge + OWN + trashed + " prose trashed");
    }

    @Test
    void four_hundred_fifty_incoming_edges_come_on_pages_of_200_200_and_50_each_once_on_rest() {
        String target = paged(Surface.REST);
        Set<String> seen = new HashSet<>();
        List<Long> remaining = new ArrayList<>();
        List<Integer> sizes = new ArrayList<>();
        Optional<String> after = Optional.empty();
        do {
            JsonPath page = EdgeCalls.page(Surface.REST, target, Optional.empty(), after);
            List<String> lines = EdgeCalls.lines(page);
            lines.forEach(line -> assertThat(seen.add(line)).as("once: " + line).isTrue());
            sizes.add(lines.size());
            remaining.add(page.getLong("fields.remaining"));
            after = Optional.ofNullable(page.getString("fields.next_cursor"));
        } while (after.isPresent() && sizes.size() < OutlineCalls.MOST_PAGES);

        assertThat(sizes).containsExactly(PAGE, PAGE, 50);
        assertThat(remaining).containsExactly(250L, 50L, 0L);
        assertThat(seen).isEqualTo(Set.copyOf(expected(Surface.REST, target)));
    }

    @Test
    void a_write_between_two_pages_neither_doubles_nor_gaps_the_edges_that_stand_throughout_on_mcp() {
        String target = paged(Surface.MCP);
        List<String> seen = new ArrayList<>();
        JsonPath first = EdgeCalls.page(Surface.MCP, target, Optional.empty(), Optional.empty());
        seen.addAll(EdgeCalls.lines(first));
        assertThat(first.getLong("fields.remaining")).isEqualTo(250L);

        String source = "refs-pages-src-mcp";
        SectionCalls.laid(source, "more", "More", "And " + OWN + target + "/zzz.");
        Optional<String> after = Optional.ofNullable(first.getString("fields.next_cursor"));
        while (after.isPresent() && seen.size() < OutlineCalls.MOST_PAGES * PAGE) {
            JsonPath page = EdgeCalls.page(Surface.MCP, target, Optional.empty(), after);
            seen.addAll(EdgeCalls.lines(page));
            after = Optional.ofNullable(page.getString("fields.next_cursor"));
        }

        List<String> expected = new ArrayList<>(expected(Surface.MCP, target));
        expected.add("incoming " + OWN + source + "/more " + OWN + target + "/zzz prose unresolved");
        assertThat(seen).as("each edge once, the one laid down after the cursor among them")
            .containsExactlyInAnyOrderElementsOf(expected);
        assertThat(after).isEmpty();
    }

    /** A document with 450 incoming edges, from one section, to 450 sections of it that do not stand. */
    private static String paged(Surface surface) {
        String target = "refs-pages-" + name(surface);
        String source = "refs-pages-src-" + name(surface);
        SectionCalls.document(target);
        SectionCalls.document(source);
        SectionCalls.laid(source, "many", "Many", IntStream.range(0, 450)
            .mapToObj(i -> OWN + target + "/s" + String.format(Locale.ROOT, "%03d", i))
            .collect(Collectors.joining(" ")));
        return target;
    }

    /** The 450 incoming lines {@link #paged} lays down, in their order. */
    private static List<String> expected(Surface surface, String target) {
        return IntStream.range(0, 450).mapToObj(i -> "incoming " + OWN + "refs-pages-src-" + name(surface) + "/many "
            + OWN + target + "/s" + String.format(Locale.ROOT, "%03d", i) + " prose unresolved").toList();
    }

    @Test
    void the_incoming_lines_run_by_source_and_then_by_target_in_the_order_of_the_bytes() {
        String target = "refs-order";
        String source = "refs-order-src";
        SectionCalls.document(target);
        SectionCalls.document(source);
        SectionCalls.laid(source, "z", "Z", OWN + target + "/b_c " + OWN + target + "/b-c " + OWN + target + "/b");
        SectionCalls.laid(source, "a", "A", OWN + target + "/b_c");

        assertThat(EdgeCalls.walk(Surface.REST, target, Optional.empty())).containsExactly(
            "incoming " + OWN + source + "/a " + OWN + target + "/b_c prose unresolved",
            "incoming " + OWN + source + "/z " + OWN + target + "/b prose unresolved",
            "incoming " + OWN + source + "/z " + OWN + target + "/b-c prose unresolved",
            "incoming " + OWN + source + "/z " + OWN + target + "/b_c prose unresolved");
    }

    @Test
    void every_cursor_that_is_not_one_of_the_edges_of_this_object_is_refused_on_rest() {
        cursors(Surface.REST);
    }

    @Test
    void every_cursor_that_is_not_one_of_the_edges_of_this_object_is_refused_on_mcp() {
        cursors(Surface.MCP);
    }

    private static void cursors(Surface surface) {
        String document = "refs-cursor-" + name(surface);
        String other = "refs-cursor-other-" + name(surface);
        String source = "refs-cursor-src-" + name(surface);
        SectionCalls.document(document);
        SectionCalls.document(other);
        SectionCalls.document(source);
        SectionCalls.laid(document, "intro", "Intro", "Body");
        SectionCalls.laid(source, "many", "Many", IntStream.range(0, PAGE + 1).mapToObj(i -> OWN + document + "/s" + i)
            .collect(Collectors.joining(" ")));
        for (int i = 0; i < 5; i++) {
            SectionCalls.laid(document, "big-" + i, "Big " + i, String.valueOf((char) ('a' + i)).repeat(65_536));
        }
        String refs = cursorOf(EdgeCalls.page(surface, document, Optional.empty(), Optional.empty()));
        String outline = cursorOf(OutlineCalls.page(surface, document, "fulldocument", Optional.empty()));
        Response listed = given().queryParam("target", "document").queryParam("page_size", 1)
            .get(SectionCalls.FOLDER);
        assertThat(listed.statusCode()).as(listed.asString()).isEqualTo(200);
        String query = listed.jsonPath().getString("next_cursor");
        assertThat(query).as("a second page of the listing").isNotBlank();

        refused(surface, EdgeCalls.refs(surface, document, Optional.empty(), Optional.of("not-a-cursor")),
            "CURSOR_MALFORMED", "a text of no cursor");
        refused(surface, EdgeCalls.refs(surface, document, Optional.of("intro"), Optional.of(refs)),
            "CURSOR_FOREIGN", "the cursor of the document on its section");
        refused(surface, EdgeCalls.refs(surface, other, Optional.empty(), Optional.of(refs)), "CURSOR_FOREIGN",
            "the cursor of another document");
        refused(surface, OutlineCalls.read(surface, document, "fulldocument", Optional.of(refs)), "CURSOR_FOREIGN",
            "the cursor of the edges with another include");
        refused(surface, EdgeCalls.refs(surface, document, Optional.empty(), Optional.of(outline)), "CURSOR_FOREIGN",
            "a cursor of the full document");
        refused(surface, EdgeCalls.refs(surface, document, Optional.empty(), Optional.of(query)), "CURSOR_FOREIGN",
            "a cursor of a listing");
        OutlineCalls.Answer meta = OutlineCalls.read(surface, document, "meta", Optional.of(refs));
        assertThat(meta.reason()).as(meta.raw()).isEqualTo("ARGUMENT_INVALID");
        assertThat(meta.offenders()).containsExactly("after");
        JsonPath second = EdgeCalls.page(surface, document, Optional.empty(), Optional.of(refs));
        assertThat(EdgeCalls.lines(second)).as("the cursor of the object goes on").isNotEmpty();
    }

    @Test
    void an_invisible_scope_and_an_absent_object_answer_not_found_on_rest() {
        absent(Surface.REST);
    }

    @Test
    void an_invisible_scope_and_an_absent_object_answer_not_found_on_mcp() {
        absent(Surface.MCP);
    }

    private static void absent(Surface surface) {
        String document = "refs-absent-" + name(surface);
        SectionCalls.document(document);
        for (OutlineCalls.Answer answer : List.of(
                OutlineCalls.readIn(surface, DatabaseResource.PRIVATE, "default", "x", "refs", Optional.empty()),
                OutlineCalls.readIn(surface, SectionCalls.SCOPE, "default", "refs-nowhere", "refs", Optional.empty()),
                EdgeCalls.refs(surface, document, Optional.of("nowhere"), Optional.empty()))) {
            assertThat(answer.refused()).as(answer.raw()).isTrue();
            assertThat(answer.reason()).as(answer.raw()).isEqualTo("NOT_FOUND");
            if (surface == Surface.REST) {
                assertThat(answer.status()).as(answer.raw()).isEqualTo(404);
            }
        }
    }

    private static String cursorOf(JsonPath page) {
        String cursor = page.getString("fields.next_cursor");
        assertThat(cursor).as("a second page follows").isNotBlank();
        return cursor;
    }

    private static void refused(Surface surface, OutlineCalls.Answer answer, String reason, String why) {
        assertThat(answer.refused()).as(why + ": " + answer.raw()).isTrue();
        assertThat(answer.reason()).as(why + ": " + answer.raw()).isEqualTo(reason);
        assertThat(answer.offenders()).as(why).containsExactly("after");
        if (surface == Surface.REST) {
            assertThat(answer.status()).as(answer.raw()).isEqualTo(400);
        }
    }

    private static String name(Surface surface) {
        return surface.name().toLowerCase(Locale.ROOT);
    }
}
