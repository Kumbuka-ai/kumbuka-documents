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
import ai.kumbuka.documents.surface.AddressProduction;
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
 * The expansion of query, {@code expand} (REA-0001 S8, A4; the concept of the
 * documents, section 6), against the running service and PostgreSQL under the
 * real roles (C22.3): for each target and each relation one level and two,
 * the standard, member by member -- every object of the page carries
 * {@code expanded} beside {@code fields} with one member per relation asked
 * for in the order outgoing, incoming, each exactly {@code edges} and
 * {@code remaining}; the edges of an object are those read with
 * {@code include=refs} answers, in its order and its members; the object of
 * an edge is the object a query of its kind shows with the standard
 * selection, carrying the one relation it was reached by below the last level
 * and none on it --; every state of an edge with its object and without it,
 * and an object of the page in the trash; cycles of two and of three objects,
 * an edge to itself and an object reached on two ways, each with
 * {@code levels=4}; the three ways in alike; a walk whose {@code expand}
 * changes from page to page, without a double or a gap, and {@code count}
 * unchanged. Every expectation is a literal of the order or of the test, or
 * the answer of read or of a query without {@code expand}; the one constant
 * of the service it reads is the scheme of another service, which an address
 * of the test data is built from at the run time, as the order asks, and the
 * state of that edge is a literal. An edge whose target begins like the address of a document
 * but names another one is no incoming edge of it.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
class QueryExpandIT {

    private static final String SCOPE = "query-expand";
    private static final String STATES = "query-expand-states";
    private static final String CYCLES = "query-expand-cycles";
    private static final String OWN = ExpandCalls.own(SCOPE);
    private static final List<String> EDGE = List.of("direction", "source", "target", "origin", "state");

    /** Whether the documents of the class are laid down; through the service, so once it runs. */
    private static boolean laid;

    @BeforeEach
    void layDownTheDocuments() {
        if (laid) {
            return;
        }
        laid = true;
        DatabaseResource.scope(SCOPE);
        for (String slug : List.of("alpha", "beta", "gamma")) {
            ExpandCalls.document(SCOPE, slug);
        }
        ExpandCalls.section(SCOPE, "alpha", "intro", "See " + OWN + "beta and " + OWN + "beta/usage.");
        ExpandCalls.section(SCOPE, "beta", "usage", "Back to " + OWN + "alpha/intro.");
        ExpandCalls.section(SCOPE, "gamma", "notes", "About " + OWN + "alpha, and not about " + OWN + "alphab/y, "
            + OWN + "alphab or " + OWN + "alpha-b/y, whose addresses begin like the address of alpha.");

        String statesId = DatabaseResource.scope(STATES);
        String own = ExpandCalls.own(STATES);
        for (String slug : List.of("hub", "live", "live2", "new", "bin")) {
            ExpandCalls.document(STATES, slug);
        }
        ExpandCalls.section(STATES, "hub", "links", own + "live " + own + "live2 " + own + "old " + own + "bin "
            + own + "gone " + own + "oldbin " + AddressProduction.MEMORY + "://example/thing/1");
        ExpandCalls.section(STATES, "hub", "more", own + "live and " + own + "old");
        ExpandCalls.section(STATES, "bin", "part", own + "live");
        ExpandCalls.trash(statesId, "bin");
        MoveCalls.redirect(DatabaseResource.TENANT, statesId, "default/old", "default/new");
        MoveCalls.redirect(DatabaseResource.TENANT, statesId, "default/oldbin", "default/bin");

        DatabaseResource.scope(CYCLES);
        String cycle = ExpandCalls.own(CYCLES);
        for (String slug : List.of("c", "d1", "d2")) {
            ExpandCalls.document(CYCLES, slug);
        }
        ExpandCalls.section(CYCLES, "c", "a1", cycle + "c/a2");
        ExpandCalls.section(CYCLES, "c", "a2", cycle + "c/a1");
        ExpandCalls.section(CYCLES, "c", "b1", cycle + "c/b2");
        ExpandCalls.section(CYCLES, "c", "b2", cycle + "c/b3");
        ExpandCalls.section(CYCLES, "c", "b3", cycle + "c/b1");
        ExpandCalls.section(CYCLES, "c", "s", "Itself: " + cycle + "c/s");
        ExpandCalls.section(CYCLES, "c", "p1", cycle + "c/p2 " + cycle + "c/p3");
        ExpandCalls.section(CYCLES, "c", "p2", cycle + "c/p4");
        ExpandCalls.section(CYCLES, "c", "p3", cycle + "c/p4");
        ExpandCalls.section(CYCLES, "c", "p4", "No reference.");
        ExpandCalls.section(CYCLES, "d1", "x", cycle + "d2");
        ExpandCalls.section(CYCLES, "d2", "y", cycle + "d1");
    }

    @Test
    void a_document_follows_each_relation_one_level_and_two_member_by_member() {
        Map<String, List<String>> expected = new LinkedHashMap<>();
        expected.put("outgoing(levels=1)", List.of(
            "alpha",
            "  outgoing remaining=0",
            "    alpha/intro > beta resolved = beta",
            "    alpha/intro > beta/usage resolved = beta/usage"));
        expected.put("outgoing", List.of(
            "alpha",
            "  outgoing remaining=0",
            "    alpha/intro > beta resolved = beta",
            "      outgoing remaining=0",
            "        beta/usage > alpha/intro resolved = alpha/intro",
            "    alpha/intro > beta/usage resolved = beta/usage",
            "      outgoing remaining=0",
            "        beta/usage > alpha/intro resolved"));
        expected.put("incoming(levels=1)", List.of(
            "alpha",
            "  incoming remaining=0",
            "    beta/usage > alpha/intro resolved = beta/usage",
            "    gamma/notes > alpha resolved = gamma/notes"));
        expected.put("incoming", List.of(
            "alpha",
            "  incoming remaining=0",
            "    beta/usage > alpha/intro resolved = beta/usage",
            "      incoming remaining=0",
            "        alpha/intro > beta/usage resolved = alpha/intro",
            "    gamma/notes > alpha resolved = gamma/notes",
            "      incoming remaining=0"));
        expected.forEach((expand, tree) -> {
            JsonPath page = ExpandCalls.page(Way.GET, SCOPE, ExpandCalls.arguments("document", "slug eq 'alpha'",
                Optional.of(expand)));
            assertThat(ExpandCalls.tree(page, OWN)).as(expand).containsExactlyElementsOf(tree);
            memberByMember(page, expand.contains("levels=1") ? 1 : 2);
        });
    }

    @Test
    void a_section_follows_each_relation_one_level_and_two_member_by_member_and_both_together() {
        Map<String, List<String>> expected = new LinkedHashMap<>();
        expected.put("incoming(levels=1),outgoing(levels=1)", List.of(
            "beta/usage",
            "  outgoing remaining=0",
            "    beta/usage > alpha/intro resolved = alpha/intro",
            "  incoming remaining=0",
            "    alpha/intro > beta/usage resolved = alpha/intro"));
        expected.put("outgoing,incoming", List.of(
            "beta/usage",
            "  outgoing remaining=0",
            "    beta/usage > alpha/intro resolved = alpha/intro",
            "      outgoing remaining=0",
            "        alpha/intro > beta resolved = beta",
            "        alpha/intro > beta/usage resolved",
            "  incoming remaining=0",
            "    alpha/intro > beta/usage resolved = alpha/intro",
            "      incoming remaining=0",
            "        beta/usage > alpha/intro resolved"));
        expected.forEach((expand, tree) -> {
            JsonPath page = ExpandCalls.page(Way.GET, SCOPE, ExpandCalls.arguments("section",
                "document/slug eq 'beta' and slug eq 'usage'", Optional.of(expand)));
            assertThat(ExpandCalls.tree(page, OWN)).as(expand).containsExactlyElementsOf(tree);
            assertThat(page.getMap("objects[0].expanded").keySet()).as(expand + ": the relations in their order")
                .containsExactly("outgoing", "incoming");
            memberByMember(page, expand.contains("levels=1") ? 1 : 2);
        });
    }

    @Test
    void every_state_of_an_outgoing_edge_stands_with_its_object_where_one_is_shown_and_without_where_none_is() {
        JsonPath page = ExpandCalls.page(Way.GET, STATES, ExpandCalls.arguments("document", "slug eq 'hub'",
            Optional.of("outgoing(levels=1)")));
        assertThat(ExpandCalls.tree(page, ExpandCalls.own(STATES))).containsExactly(
            "hub",
            "  outgoing remaining=0",
            "    hub/links > bin trashed",
            "    hub/links > gone unresolved",
            "    hub/links > live resolved = live",
            "    hub/links > live2 resolved = live2",
            "    hub/links > old moved current=new = new",
            "    hub/links > oldbin trashed current=bin",
            "    hub/links > " + AddressProduction.MEMORY + "://example/thing/1 cross-service-unchecked",
            "    hub/more > live resolved",
            "    hub/more > old moved current=new");
        memberByMember(page, 1, STATES);
    }

    @Test
    void an_incoming_edge_shows_its_source_once_and_an_object_of_the_page_in_the_trash_expands_too() {
        JsonPath both = ExpandCalls.page(Way.GET, STATES, ExpandCalls.arguments("document",
            "slug in ('live', 'live2')", Optional.of("incoming(levels=1)")));
        assertThat(ExpandCalls.tree(both, ExpandCalls.own(STATES))).as("the source of bin/part lies in the trash")
            .containsExactly(
                "live",
                "  incoming remaining=0",
                "    hub/links > live resolved = hub/links",
                "    hub/more > live resolved = hub/more",
                "live2",
                "  incoming remaining=0",
                "    hub/links > live2 resolved");
        memberByMember(both, 1, STATES);

        JsonPath trashed = ExpandCalls.page(Way.GET, STATES, ExpandCalls.arguments("document",
            "existence eq 'trashed' and slug eq 'bin'", Optional.of("outgoing(levels=1),incoming(levels=1)")));
        assertThat(ExpandCalls.tree(trashed, ExpandCalls.own(STATES))).containsExactly(
            "bin",
            "  outgoing remaining=0",
            "    bin/part > live resolved = live",
            "  incoming remaining=0",
            "    hub/links > bin trashed = hub/links");
        memberByMember(trashed, 1, STATES);
    }

    @Test
    void a_cycle_of_two_and_of_three_an_edge_to_itself_and_two_ways_to_one_object_end_with_levels_4() {
        String own = ExpandCalls.own(CYCLES);
        Map<String, List<String>> expected = new LinkedHashMap<>();
        expected.put("a1", List.of(
            "c/a1",
            "  outgoing remaining=0",
            "    c/a1 > c/a2 resolved = c/a2",
            "      outgoing remaining=0",
            "        c/a2 > c/a1 resolved",
            "  incoming remaining=0",
            "    c/a2 > c/a1 resolved = c/a2",
            "      incoming remaining=0",
            "        c/a1 > c/a2 resolved"));
        expected.put("b1", List.of(
            "c/b1",
            "  outgoing remaining=0",
            "    c/b1 > c/b2 resolved = c/b2",
            "      outgoing remaining=0",
            "        c/b2 > c/b3 resolved = c/b3",
            "          outgoing remaining=0",
            "            c/b3 > c/b1 resolved",
            "  incoming remaining=0",
            "    c/b3 > c/b1 resolved = c/b3",
            "      incoming remaining=0",
            "        c/b2 > c/b3 resolved = c/b2",
            "          incoming remaining=0",
            "            c/b1 > c/b2 resolved"));
        expected.put("s", List.of(
            "c/s",
            "  outgoing remaining=0",
            "    c/s > c/s resolved",
            "  incoming remaining=0",
            "    c/s > c/s resolved"));
        expected.put("p1", List.of(
            "c/p1",
            "  outgoing remaining=0",
            "    c/p1 > c/p2 resolved = c/p2",
            "      outgoing remaining=0",
            "        c/p2 > c/p4 resolved = c/p4",
            "          outgoing remaining=0",
            "    c/p1 > c/p3 resolved = c/p3",
            "      outgoing remaining=0",
            "        c/p3 > c/p4 resolved",
            "  incoming remaining=0"));
        expected.forEach((slug, tree) -> {
            JsonPath page = ExpandCalls.page(Way.GET, CYCLES, ExpandCalls.arguments("section",
                "document/slug eq 'c' and slug eq '" + slug + "'", Optional.of("outgoing(levels=4),incoming(levels=4)")));
            assertThat(ExpandCalls.tree(page, own)).as(slug).containsExactlyElementsOf(tree);
            memberByMember(page, 4, CYCLES);
        });
        JsonPath documents = ExpandCalls.page(Way.GET, CYCLES, ExpandCalls.arguments("document", "slug eq 'd1'",
            Optional.of("outgoing(levels=4)")));
        assertThat(ExpandCalls.tree(documents, own)).as("a cycle of two documents").containsExactly(
            "d1",
            "  outgoing remaining=0",
            "    d1/x > d2 resolved = d2",
            "      outgoing remaining=0",
            "        d2/y > d1 resolved");
        memberByMember(documents, 4, CYCLES);
    }

    @Test
    void the_three_ways_in_answer_the_same_expansion() {
        for (String[] call : new String[][] {{"document", "slug eq 'alpha'", "outgoing,incoming"},
            {"section", "document/slug eq 'beta'", "outgoing(levels=3),incoming(levels=1)"}}) {
            Map<String, Object> arguments = ExpandCalls.arguments(call[0], call[1], Optional.of(call[2]));
            JsonPath get = ExpandCalls.page(Way.GET, SCOPE, arguments);
            JsonPath body = ExpandCalls.page(Way.BODY, SCOPE, arguments);
            JsonPath mcp = ExpandCalls.page(Way.MCP, SCOPE, arguments);
            assertThat(body.getMap("$")).as(call[2] + ": $query as GET").isEqualTo(get.getMap("$"));
            assertThat(ExpandCalls.without(mcp.getMap("$"), "next")).as(call[2] + ": MCP as GET, but the names of "
                + "the calls").isEqualTo(ExpandCalls.without(get.getMap("$"), "next"));
            assertThat(mcp.getString("objects[0].expanded.outgoing.edges[0].object.next[0].call"))
                .as("an object at the end of an edge names the read in the names of MCP").isEqualTo("documents_read");
            assertThat(get.getString("objects[0].expanded.outgoing.edges[0].object.next[0].call"))
                .isEqualTo("read");
        }
    }

    @Test
    void a_walk_whose_expand_changes_from_page_to_page_hands_out_every_document_once_and_count_stays() {
        List<String> walked = new ArrayList<>();
        Optional<String> after = Optional.empty();
        List<Optional<String>> expands = List.of(Optional.of("outgoing"), Optional.empty(),
            Optional.of("incoming(levels=1)"), Optional.of("outgoing(levels=4),incoming"));
        int pages = 0;
        do {
            Map<String, Object> arguments = new LinkedHashMap<>();
            arguments.put("page_size", 1);
            expands.get(pages % expands.size()).ifPresent(expand -> arguments.put("expand", expand));
            after.ifPresent(cursor -> arguments.put("after", cursor));
            JsonPath page = ExpandCalls.page(Way.GET, SCOPE, arguments);
            walked.addAll(QueryCalls.paths(page));
            after = Optional.ofNullable(page.getString("next_cursor"));
            pages++;
        } while (after.isPresent() && pages < 10);
        assertThat(walked).as("no double, no gap").containsExactly("default/alpha", "default/beta", "default/gamma");

        for (Way way : Way.values()) {
            Map<String, Object> plain = new LinkedHashMap<>();
            plain.put("count", true);
            Map<String, Object> expanded = new LinkedHashMap<>(plain);
            expanded.put("expand", "outgoing,incoming");
            JsonPath without = ExpandCalls.page(way, SCOPE, plain);
            JsonPath with = ExpandCalls.page(way, SCOPE, expanded);
            assertThat(with.getLong("count")).as(way + ": count unchanged").isEqualTo(3L)
                .isEqualTo(without.getLong("count"));
            assertThat(with.getMap("$").keySet()).as(way + ": the page is objects and count (C9.2)")
                .containsExactly("objects", "count");
            assertThat(ExpandCalls.without(with.getMap("$"), "expanded")).as(way + ": the page without expanded is "
                + "the page without expand").isEqualTo(without.getMap("$"));
        }
    }

    private static void memberByMember(JsonPath page, int levels) {
        memberByMember(page, levels, SCOPE);
    }

    /**
     * Holds every object of {@code page} member by member against what read
     * and a query without {@code expand} answer: the members of an object,
     * those of {@code expanded}, of a branch and of an edge; the edges of each
     * object that carries {@code expanded} equal to those of read with
     * {@code include=refs} in the relation, where none remains; each object at
     * the end of an edge equal to the object a query of its kind shows, with
     * {@code expanded} below level {@code levels} and without on it.
     */
    @SuppressWarnings("unchecked")
    private static void memberByMember(JsonPath page, int levels, String scope) {
        List<Map<String, Object>> objects = page.getList("objects");
        for (Map<String, Object> object : objects) {
            assertThat(object.keySet()).as("an object of the page carries expanded beside fields")
                .containsExactly("address", "fields", "conflict_token", "next", "omitted", "expanded");
            assertThat(ExpandCalls.without(object, "expanded")).as("the object of the page is the object of a "
                + "query without expand").isEqualTo(queried(scope, (String) object.get("address")));
            expansion(object, levels, 1, scope);
        }
    }

    @SuppressWarnings("unchecked")
    private static void expansion(Map<String, Object> object, int levels, int level, String scope) {
        String address = (String) object.get("address");
        Map<String, Map<String, Object>> expanded = (Map<String, Map<String, Object>>) object.get("expanded");
        for (Map.Entry<String, Map<String, Object>> branch : expanded.entrySet()) {
            assertThat(branch.getValue().keySet()).as(address + ": a branch is edges and remaining")
                .containsExactly("edges", "remaining");
            List<Map<String, Object>> edges = (List<Map<String, Object>>) branch.getValue().get("edges");
            String relation = branch.getKey();
            if (((Number) branch.getValue().get("remaining")).longValue() == 0) {
                List<Object> read = ExpandCalls.refs(scope, address.substring(ExpandCalls.own(scope).length()))
                    .stream().filter(edge -> relation.equals(edge.get("direction"))).map(edge -> (Object) edge)
                    .toList();
                assertThat(edges.stream().map(edge -> ExpandCalls.without(edge, "object")).toList())
                    .as(address + ", " + relation + ": the edges of read with include=refs").isEqualTo(read);
            }
            for (Map<String, Object> edge : edges) {
                List<String> members = new ArrayList<>(EDGE);
                if (edge.containsKey("current")) {
                    members.add("current");
                }
                if (edge.containsKey("object")) {
                    members.add("object");
                }
                assertThat(edge.keySet()).as(address + ": the members of an edge").containsExactlyElementsOf(members);
                if (edge.containsKey("object")) {
                    Map<String, Object> shown = (Map<String, Object>) edge.get("object");
                    assertThat(ExpandCalls.without(shown, "expanded")).as(address + ": the object of an edge is the "
                        + "object of a query").isEqualTo(queried(scope, (String) shown.get("address")));
                    if (level < levels) {
                        assertThat(((Map<String, Object>) shown.get("expanded")).keySet())
                            .as("below the last level the one relation it was reached by").containsExactly(relation);
                        expansion(shown, levels, level + 1, scope);
                    } else {
                        assertThat(shown).as("on the last level no expanded").doesNotContainKey("expanded");
                    }
                }
            }
        }
    }

    /** The object at {@code address} as a query of its kind shows it with the standard selection. */
    private static Object queried(String scope, String address) {
        String[] path = address.substring(ExpandCalls.own(scope).length()).split("/");
        Map<String, Object> arguments = path.length == 1
            ? ExpandCalls.arguments("document", "slug eq '" + path[0] + "' and existence in ('live', 'trashed')",
                Optional.empty())
            : ExpandCalls.arguments("section", "document/slug eq '" + path[0] + "' and slug eq '" + path[1]
                + "' and document/existence in ('live', 'trashed')", Optional.empty());
        List<Object> objects = ExpandCalls.page(Way.GET, scope, arguments).getList("objects");
        assertThat(objects).as("the query finds " + address).hasSize(1);
        return objects.get(0);
    }
}
