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
import ai.kumbuka.documents.contract.QueryCalls.Way;
import ai.kumbuka.documents.platform.CallerPermissions;
import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import io.quarkus.test.security.TestSecurity;
import io.restassured.path.json.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The selection of a relation of {@code expand}, its option {@code select}
 * (REA-0001 S8; the concept of the documents, section 6: {@code expand} with
 * {@code select} per relation), against the running service and PostgreSQL
 * under the real roles (C22.3): for each relation, with {@code select=title},
 * {@code *}, a list with one name only a document carries and one only a
 * section carries, and a list that names no member of the kind of the object,
 * every object at the other end of an edge equal, member by member, to the
 * object a query of its kind shows with the same selection, or with empty
 * {@code fields} and every member of its kind under {@code omitted} where the
 * list names none of them; the edges, their states and {@code remaining} as
 * without the option. {@code levels=3;select=title} chooses on every level;
 * two relations with two selections in one call each choose their own, and
 * the page follows the {@code select} of the call; the three ways in alike. An
 * incoming edge comes from the prose of a section, so the objects of
 * {@code incoming} are sections; the documents at the other end of an edge are
 * those of {@code outgoing}. Every expectation is a literal of the order or of
 * the test, the answer of a query without {@code expand}, or, for the edges,
 * their states and {@code remaining}, the answer of the same expansion without
 * the option {@code select}.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
class QueryExpandSelectIT {

    private static final String SCOPE = "query-expand-select";
    private static final String OWN = ExpandCalls.own(SCOPE);

    /** The complete object of a document, in its order, as the order names it. */
    private static final List<String> DOCUMENT = List.of("title", "purpose", "language", "summary", "existence",
        "trashed_by", "trashed_at", "version", "created_at", "updated_at", "creator", "contributor", "tags",
        "derived_summary_state", "totals");

    /** The complete object of a section, in its order, as the order names it. */
    private static final List<String> SECTION = List.of("slug", "title", "ordinal", "size", "tokens_estimated",
        "language_effective", "availability", "valid_from", "valid_until", "protected", "existence", "version",
        "created_at", "updated_at", "creator", "contributor", "tags", "derived_summary_state", "document");

    /** Whether the documents of the class are laid down; through the service, so once it runs. */
    private static boolean laid;

    @BeforeEach
    void layDownTheDocuments() {
        if (laid) {
            return;
        }
        laid = true;
        DatabaseResource.scope(SCOPE);
        for (String slug : List.of("alpha", "beta", "gamma", "c1", "c2", "c3", "c4")) {
            ExpandCalls.document(SCOPE, slug);
        }
        ExpandCalls.section(SCOPE, "alpha", "intro", "See " + OWN + "beta and " + OWN + "beta/usage.");
        ExpandCalls.section(SCOPE, "beta", "usage", "Back to " + OWN + "alpha/intro.");
        ExpandCalls.section(SCOPE, "gamma", "notes", "About " + OWN + "alpha.");
        ExpandCalls.section(SCOPE, "c1", "s", "On to " + OWN + "c2.");
        ExpandCalls.section(SCOPE, "c2", "s", "On to " + OWN + "c3.");
        ExpandCalls.section(SCOPE, "c3", "s", "On to " + OWN + "c4.");
        ExpandCalls.section(SCOPE, "c4", "s", "The end.");
    }

    @Test
    void each_relation_shows_the_members_its_selection_chooses_for_each_kind_as_a_query_of_that_kind_does() {
        Map<String, String[]> selections = new LinkedHashMap<>();
        selections.put("title", new String[] {"title", "title"});
        selections.put("*", new String[] {"*", "*"});
        selections.put("purpose,slug", new String[] {"purpose", "slug"});
        selections.put("totals", new String[] {"totals", ""});
        selections.put("ordinal", new String[] {"", "ordinal"});
        for (String relation : List.of("outgoing", "incoming")) {
            for (Map.Entry<String, String[]> selection : selections.entrySet()) {
                String expand = relation + "(levels=1;select=" + selection.getKey() + ")";
                JsonPath page = ExpandCalls.page(Way.GET, SCOPE, ExpandCalls.arguments("document", "slug eq 'alpha'",
                    Optional.of(expand)));
                JsonPath plain = ExpandCalls.page(Way.GET, SCOPE, ExpandCalls.arguments("document",
                    "slug eq 'alpha'", Optional.of(relation + "(levels=1)")));
                assertThat(ExpandCalls.tree(page, OWN)).as(expand + ": the edges, their states and remaining as "
                    + "without the option").isEqualTo(ExpandCalls.tree(plain, OWN)).hasSizeGreaterThan(3);
                assertThat(ExpandCalls.without(page.getMap("objects[0]"), "expanded")).as(expand + ": the object of "
                    + "the page follows the select of the call").isEqualTo(queried(OWN + "alpha", "").orElseThrow());
                List<Map<String, Object>> objects = objects(page, relation);
                assertThat(objects).as(expand + ": an object at the other end of every edge").hasSize(2);
                if (relation.equals("outgoing")) {
                    assertThat(objects).extracting(object -> object.get("address")).as("a document and a section")
                        .containsExactly(OWN + "beta", OWN + "beta/usage");
                }
                for (Map<String, Object> object : objects) {
                    chosen(expand, object, selection.getValue());
                }
            }
        }
    }

    @Test
    void the_selection_of_a_relation_chooses_on_every_level() {
        JsonPath page = ExpandCalls.page(Way.GET, SCOPE, ExpandCalls.arguments("document", "slug eq 'c1'",
            Optional.of("outgoing(levels=3;select=title)")));
        assertThat(ExpandCalls.tree(page, OWN)).containsExactly(
            "c1",
            "  outgoing remaining=0",
            "    c1/s > c2 resolved = c2",
            "      outgoing remaining=0",
            "        c2/s > c3 resolved = c3",
            "          outgoing remaining=0",
            "            c3/s > c4 resolved = c4");
        List<String> levels = new ArrayList<>();
        Map<String, Object> object = page.getMap("objects[0]");
        for (int level = 1; level <= 3; level++) {
            Map<String, Object> shown = objects(object, "outgoing").get(0);
            assertThat(fields(shown).keySet()).as("level " + level + ": the title alone").containsExactly("title");
            assertThat(ExpandCalls.without(shown, "expanded")).as("level " + level + ": as a query with select=title")
                .isEqualTo(queried((String) shown.get("address"), "title").orElseThrow());
            levels.add((String) shown.get("address"));
            object = shown;
        }
        assertThat(levels).containsExactly(OWN + "c2", OWN + "c3", OWN + "c4");
        assertThat(object).as("on the last level no expanded").doesNotContainKey("expanded");
    }

    @Test
    void two_relations_choose_each_their_own_and_the_page_follows_the_select_of_the_call() {
        Map<String, Object> arguments = ExpandCalls.arguments("section", "document/slug eq 'beta' and slug eq 'usage'",
            Optional.of("incoming(levels=1;select=*),outgoing(levels=1;select=title)"));
        arguments.put("select", "version");
        JsonPath page = ExpandCalls.page(Way.GET, SCOPE, arguments);
        Map<String, Object> object = page.getMap("objects[0]");
        assertThat(ExpandCalls.without(object, "expanded")).as("the page with select=version, as without expand")
            .isEqualTo(queried(OWN + "beta/usage", "version").orElseThrow());
        assertThat(fields(object).keySet()).containsExactly("version");
        Map<String, Object> outgoing = objects(object, "outgoing").get(0);
        Map<String, Object> incoming = objects(object, "incoming").get(0);
        assertThat(outgoing.get("address")).isEqualTo(OWN + "alpha/intro");
        assertThat(incoming.get("address")).isEqualTo(OWN + "alpha/intro");
        assertThat(outgoing).as("outgoing with select=title").isEqualTo(queried(OWN + "alpha/intro", "title")
            .orElseThrow());
        assertThat(incoming).as("incoming with select=*").isEqualTo(queried(OWN + "alpha/intro", "*").orElseThrow());
        assertThat(incoming).as("* leaves out nothing").doesNotContainKey("omitted");
        assertThat(fields(incoming).keySet()).as("every member of a section, but the two times of validity it holds "
            + "no value for (C7.2)").containsExactlyElementsOf(SECTION.stream().filter(member ->
                !member.equals("valid_from") && !member.equals("valid_until")).toList());
    }

    @Test
    void the_three_ways_in_answer_the_same_selection_of_a_relation() {
        for (String[] call : new String[][] {{"document", "slug eq 'alpha'", "outgoing(select=title,slug),"
            + "incoming( select = * ; levels = 1 )"}, {"section", "document/slug eq 'beta'",
            "outgoing(levels=3;select=purpose,ordinal)"}}) {
            Map<String, Object> arguments = ExpandCalls.arguments(call[0], call[1], Optional.of(call[2]));
            JsonPath get = ExpandCalls.page(Way.GET, SCOPE, arguments);
            JsonPath body = ExpandCalls.page(Way.BODY, SCOPE, arguments);
            JsonPath mcp = ExpandCalls.page(Way.MCP, SCOPE, arguments);
            assertThat(body.getMap("$")).as(call[2] + ": $query as GET").isEqualTo(get.getMap("$"));
            assertThat(ExpandCalls.without(mcp.getMap("$"), "next")).as(call[2] + ": MCP as GET, but the names of "
                + "the calls").isEqualTo(ExpandCalls.without(get.getMap("$"), "next"));
            assertThat(get.getList("objects[0].expanded.outgoing.edges")).as(call[2]).isNotEmpty();
        }
    }

    /**
     * Holds {@code object}, shown under {@code expand}, against the object a
     * query of its kind shows with the selection {@code kinds} names for that
     * kind -- {@code [document, section]} --, or, where that is empty, against
     * empty {@code fields} and every member of its kind under {@code omitted},
     * the rest as the standard query shows it.
     */
    private static void chosen(String expand, Map<String, Object> object, String[] kinds) {
        String address = (String) object.get("address");
        boolean document = address.substring(OWN.length()).split("/").length == 1;
        String select = kinds[document ? 0 : 1];
        Map<String, Object> shown = castMap(ExpandCalls.without(object, "expanded"));
        if (!select.isEmpty()) {
            assertThat(shown).as(expand + ", " + address + ": the object of a query with select=" + select)
                .isEqualTo(queried(address, select).orElseThrow());
            return;
        }
        assertThat(shown.keySet()).as(expand + ", " + address + ": fields stands, empty")
            .containsExactly("address", "fields", "conflict_token", "next", "omitted");
        assertThat(fields(shown)).as(expand + ", " + address + ": no member of its kind chosen").isEmpty();
        assertThat(shown.get("omitted")).as(expand + ", " + address + ": every member of its kind left out")
            .isEqualTo(document ? DOCUMENT : SECTION);
        Map<String, Object> standard = queried(address, "").orElseThrow();
        for (String member : List.of("address", "conflict_token", "next")) {
            assertThat(shown.get(member)).as(expand + ", " + address + ": " + member + " as without a selection")
                .isEqualTo(standard.get(member));
        }
    }

    /** The objects at the other ends of the edges of the first object of {@code page} in {@code relation}. */
    private static List<Map<String, Object>> objects(JsonPath page, String relation) {
        return objects(page.getMap("objects[0]"), relation);
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> objects(Map<String, Object> object, String relation) {
        Map<String, Map<String, Object>> expanded = (Map<String, Map<String, Object>>) object.get("expanded");
        List<Map<String, Object>> edges = (List<Map<String, Object>>) expanded.get(relation).get("edges");
        return edges.stream().filter(edge -> edge.containsKey("object"))
            .map(edge -> (Map<String, Object>) edge.get("object")).toList();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> fields(Map<String, Object> object) {
        return (Map<String, Object>) object.get("fields");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> castMap(Object value) {
        return (Map<String, Object>) value;
    }

    /**
     * The object at {@code address} as a query of its kind shows it with
     * {@code select}, the standard selection where it is empty, without
     * {@code expand}.
     */
    private static Optional<Map<String, Object>> queried(String address, String select) {
        String[] path = address.substring(OWN.length()).split("/");
        Map<String, Object> arguments = path.length == 1
            ? ExpandCalls.arguments("document", "slug eq '" + path[0] + "'", Optional.empty())
            : ExpandCalls.arguments("section", "document/slug eq '" + path[0] + "' and slug eq '" + path[1] + "'",
                Optional.empty());
        if (!select.isEmpty()) {
            arguments.put("select", select);
        }
        List<Map<String, Object>> objects = ExpandCalls.page(Way.GET, SCOPE, arguments).getList("objects");
        assertThat(objects).as("the query finds " + address).hasSize(1);
        return Optional.of(objects.get(0));
    }
}
