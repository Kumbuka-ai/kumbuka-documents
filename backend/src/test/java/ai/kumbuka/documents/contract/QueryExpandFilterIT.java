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
import io.restassured.response.Response;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The filter of a relation of {@code expand}, its option {@code filter} (the
 * concept of the documents, section 6: {@code expand} with {@code filter} and
 * {@code select} per relation; REA-0001 S8), against the running service and
 * PostgreSQL under the real roles (C22.3): for each relation, a filter on a
 * field of both kinds ({@code title}), on a field of a document alone
 * ({@code purpose}), on a field of a section alone ({@code ordinal}), on the
 * tags and on the state of the summary shows exactly the objects of the
 * expansion without the filter that a query with the same filter shows on the
 * target of their kind in the scope, each as that query shows it; the edges
 * without an object -- {@code trashed}, {@code unresolved},
 * {@code cross-service-unchecked} -- stand without a filter and are gone under
 * one; a {@code moved} edge is held against the object at its
 * {@code current}; an edge to an object of the page that meets the filter
 * stands without {@code object}; {@code levels=3} filters on every level, two
 * relations each by their own filter, the filter with the selection of its
 * relation, and the page keeps the filter and the selection of the call. The
 * budget and {@code remaining}: a filter that takes away more edges than the
 * budget, so that {@code remaining} is positive without it and 0 with it, and
 * a filter that lets more edges through than the budget, whose
 * {@code remaining} counts the edges it lets through alone. And {@code ;}
 * sent raw on {@code GET}: it separates the query parameters, so that the
 * rest of the entry arrives as an argument of its own and is refused typed,
 * never with 500, and the same call percent-encoded answers. Every expectation is a
 * literal of the order or of the test, or the answer of a query without
 * {@code expand} or of the same expansion without the option; the one constant
 * of the service read is the scheme of another service, from which an address
 * of the test data is built at the run time.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
class QueryExpandFilterIT {

    private static final String SCOPE = "query-expand-filter";
    private static final String BUDGET = "query-expand-filter-budget";
    private static final String OWN = ExpandCalls.own(SCOPE);
    private static final String TAG = "component:router";

    /** Whether the documents of the class are laid down; through the service, so once it runs. */
    private static boolean laid;

    @BeforeEach
    void layDownTheDocuments() {
        if (laid) {
            return;
        }
        laid = true;
        String scopeId = DatabaseResource.scope(SCOPE);
        for (String slug : List.of("hub", "red", "blue", "new", "bin", "c1", "c2", "c3", "c4", "x2", "x3", "x4")) {
            ExpandCalls.document(SCOPE, slug);
        }
        ExpandCalls.section(SCOPE, "red", "one", "Back to " + OWN + "hub/links and on to " + OWN + "blue.");
        ExpandCalls.section(SCOPE, "blue", "two", "See " + OWN + "red.");
        ExpandCalls.section(SCOPE, "hub", "links", OWN + "red " + OWN + "blue " + OWN + "red/one " + OWN
            + "blue/two " + OWN + "old " + OWN + "gone " + OWN + "bin " + AddressProduction.MEMORY
            + "://example/thing/1");
        ExpandCalls.section(SCOPE, "c1", "s", OWN + "c2 " + OWN + "x2");
        ExpandCalls.section(SCOPE, "c2", "s", OWN + "c3 " + OWN + "x3");
        ExpandCalls.section(SCOPE, "c3", "s", OWN + "c4 " + OWN + "x4");
        ExpandCalls.section(SCOPE, "c4", "s", "The end.");
        ExpandCalls.trash(scopeId, "bin");
        MoveCalls.redirect(DatabaseResource.TENANT, scopeId, "default/old", "default/new");
        QueryCalls.seeded(scopeId, "default", "red", Map.of(), List.of(TAG));
        QueryCalls.seededSection(scopeId, "default", "blue", "two", Map.of(), List.of(TAG));
        QueryCalls.derived(scopeId, "default", "blue", Optional.empty(), "summary", 1);
        QueryCalls.derived(scopeId, "default", "red", Optional.of("one"), "summary", 1);

        String budgetId = DatabaseResource.scope(BUDGET);
        for (int n = 0; n < 210; n++) {
            QueryCalls.seeded(budgetId, "default", String.format("k%03d", n), Map.of("title", "'Keep'"), List.of());
        }
        ExpandCalls.document(BUDGET, "wide");
        ExpandCalls.document(BUDGET, "narrow");
        String own = ExpandCalls.own(BUDGET);
        ExpandCalls.section(BUDGET, "wide", "a", targets(own, "k", 210) + " " + targets(own, "g", 40));
        ExpandCalls.section(BUDGET, "narrow", "a", targets(own, "g", 250) + " " + targets(own, "k", 3));
    }

    @Test
    void each_relation_shows_the_objects_a_query_with_the_same_filter_shows_on_the_target_of_their_kind() {
        List<String> filters = List.of(
            "title eq 'Title of red' or title eq 'Title of two' or title eq 'Title of links'",
            "purpose eq 'What red is for.'",
            "ordinal eq 1",
            "tags/any(t: t eq '" + TAG + "')",
            "derived_summary_state ne 'absent'");
        Map<String, String> pages = new LinkedHashMap<>();
        pages.put("outgoing", "slug eq 'hub'");
        pages.put("incoming", "slug eq 'red'");
        Map<String, Integer> shown = new LinkedHashMap<>();
        pages.forEach((relation, page) -> {
            Map<String, Map<String, Object>> without = objects(ExpandCalls.page(Way.GET, SCOPE,
                ExpandCalls.arguments("document", page, Optional.of(relation + "(levels=1)"))), relation);
            assertThat(without).as(relation + ": objects of both kinds without the filter").hasSizeGreaterThan(1);
            for (String filter : filters) {
                String expand = relation + "(levels=1;filter=" + filter + ")";
                JsonPath answer = ExpandCalls.page(Way.GET, SCOPE, ExpandCalls.arguments("document", page,
                    Optional.of(expand)));
                Map<String, Map<String, Object>> with = objects(answer, relation);
                Map<String, Map<String, Object>> queried = new LinkedHashMap<>(queried("document", filter));
                queried.putAll(queried("section", filter));
                List<String> expected = without.keySet().stream().filter(queried::containsKey).toList();
                assertThat(with.keySet()).as(expand + ": the objects of the expansion without the filter that the "
                    + "query with the filter shows").containsExactlyElementsOf(expected);
                with.forEach((address, object) -> assertThat(ExpandCalls.without(object, "expanded"))
                    .as(expand + ": " + address + " as the query shows it").isEqualTo(queried.get(address)));
                assertThat(states(answer, relation)).as(expand + ": no edge without an object")
                    .allMatch(state -> state.equals("resolved") || state.equals("moved"));
                shown.put(expand, with.size());
            }
        });
        assertThat(shown.get("outgoing(levels=1;filter=purpose eq 'What red is for.')"))
            .as("a field of a document alone: the document red, no section").isEqualTo(1);
        assertThat(shown.get("incoming(levels=1;filter=purpose eq 'What red is for.')"))
            .as("every incoming edge of this scope comes from the prose of a section, and a field of a document "
                + "alone lets no section through")
            .isZero();
        assertThat(shown.get("outgoing(levels=1;filter=ordinal eq 1)"))
            .as("a field of a section alone: the sections red/one and blue/two, no document").isEqualTo(2);
        assertThat(shown.get("outgoing(levels=1;filter=tags/any(t: t eq '" + TAG + "'))"))
            .as("the tag: red and blue/two").isEqualTo(2);
        assertThat(shown.get("incoming(levels=1;filter=tags/any(t: t eq '" + TAG + "'))"))
            .as("the tag: the source blue/two").isEqualTo(1);
        assertThat(shown.get("outgoing(levels=1;filter=derived_summary_state ne 'absent')"))
            .as("a summary: blue and red/one").isEqualTo(2);
    }

    @Test
    void the_edges_without_an_object_stand_without_a_filter_and_are_gone_under_one_and_moved_follows_current() {
        List<String> without = ExpandCalls.tree(ExpandCalls.page(Way.GET, SCOPE, ExpandCalls.arguments("document",
            "slug eq 'hub'", Optional.of("outgoing(levels=1)"))), OWN);
        assertThat(without).as("without the filter").contains(
            "    hub/links > bin trashed",
            "    hub/links > gone unresolved",
            "    hub/links > " + AddressProduction.MEMORY + "://example/thing/1 cross-service-unchecked",
            "    hub/links > old moved current=new = new");
        assertThat(ExpandCalls.tree(ExpandCalls.page(Way.GET, SCOPE, ExpandCalls.arguments("document",
            "slug eq 'hub'", Optional.of("outgoing(levels=1;filter=title ne 'x')"))), OWN)).as("a filter every "
                + "object meets keeps every edge with an object, and none without").containsExactly(
            "hub",
            "  outgoing remaining=0",
            "    hub/links > blue resolved = blue",
            "    hub/links > blue/two resolved = blue/two",
            "    hub/links > old moved current=new = new",
            "    hub/links > red resolved = red",
            "    hub/links > red/one resolved = red/one");
        assertThat(ExpandCalls.tree(ExpandCalls.page(Way.GET, SCOPE, ExpandCalls.arguments("document",
            "slug eq 'hub'", Optional.of("outgoing(levels=1;filter=title eq 'Title of new')"))), OWN))
            .as("the moved edge, held against the object at its current address").containsExactly(
                "hub",
                "  outgoing remaining=0",
                "    hub/links > old moved current=new = new");
        assertThat(ExpandCalls.tree(ExpandCalls.page(Way.GET, SCOPE, ExpandCalls.arguments("document",
            "slug eq 'hub' or slug eq 'red'", Optional.of("outgoing(levels=1;filter=title eq 'Title of red')"))), OWN))
            .as("an edge to an object of the page that meets the filter stands without object").containsExactly(
                "hub",
                "  outgoing remaining=0",
                "    hub/links > red resolved",
                "red",
                "  outgoing remaining=0");
    }

    @Test
    void levels_filter_on_every_level_and_two_relations_each_by_their_own_filter_beside_the_selection() {
        String deep = "outgoing(levels=3;filter=startswith(title,'Title of c'))";
        assertThat(ExpandCalls.tree(ExpandCalls.page(Way.GET, SCOPE, ExpandCalls.arguments("document", "slug eq 'c1'",
            Optional.of(deep))), OWN)).as(deep).containsExactly(
                "c1",
                "  outgoing remaining=0",
                "    c1/s > c2 resolved = c2",
                "      outgoing remaining=0",
                "        c2/s > c3 resolved = c3",
                "          outgoing remaining=0",
                "            c3/s > c4 resolved = c4");
        assertThat(ExpandCalls.tree(ExpandCalls.page(Way.GET, SCOPE, ExpandCalls.arguments("document", "slug eq 'c1'",
            Optional.of("outgoing(levels=3)"))), OWN)).as("without the filter, x2, x3 and x4 on the three levels")
            .contains("    c1/s > x2 resolved = x2", "        c2/s > x3 resolved = x3",
                "            c3/s > x4 resolved = x4");

        String both = "outgoing(levels=1;filter=title eq 'Title of blue'),incoming(levels=1;filter=title eq "
            + "'Title of two')";
        assertThat(ExpandCalls.tree(ExpandCalls.page(Way.GET, SCOPE, ExpandCalls.arguments("document",
            "slug eq 'red'", Optional.of(both))), OWN)).as(both).containsExactly(
                "red",
                "  outgoing remaining=0",
                "    red/one > blue resolved = blue",
                "  incoming remaining=0",
                "    blue/two > red resolved = blue/two");

        Map<String, Object> arguments = ExpandCalls.arguments("document", "slug eq 'hub'",
            Optional.of("outgoing(levels=1;filter=title eq 'Title of red';select=purpose)"));
        arguments.put("select", "version");
        JsonPath page = ExpandCalls.page(Way.GET, SCOPE, arguments);
        Map<String, Map<String, Object>> reached = objects(page, "outgoing");
        assertThat(reached.keySet()).as("the filter of the relation").containsExactly(OWN + "red");
        assertThat(reached.get(OWN + "red").get("fields")).as("with the selection of the relation")
            .isEqualTo(Map.of("purpose", "What red is for."));
        Map<String, Object> plain = ExpandCalls.arguments("document", "slug eq 'hub'", Optional.empty());
        plain.put("select", "version");
        assertThat(ExpandCalls.without(page.getMap("$"), "expanded")).as("the page follows the filter and the "
            + "select of the call, as without expand").isEqualTo(ExpandCalls.page(Way.GET, SCOPE, plain).getMap("$"));
    }

    @Test
    void the_three_ways_in_answer_the_same_filter_of_a_relation() {
        Map<String, Object> arguments = ExpandCalls.arguments("document", "slug eq 'hub'",
            Optional.of("outgoing(levels=2;filter=tags/any(t: t eq '" + TAG + "') or ordinal eq 1),incoming"));
        JsonPath get = ExpandCalls.page(Way.GET, SCOPE, arguments);
        JsonPath body = ExpandCalls.page(Way.BODY, SCOPE, arguments);
        JsonPath mcp = ExpandCalls.page(Way.MCP, SCOPE, arguments);
        assertThat(body.getMap("$")).as("$query as GET").isEqualTo(get.getMap("$"));
        assertThat(ExpandCalls.without(mcp.getMap("$"), "next")).as("MCP as GET, but the names of the calls")
            .isEqualTo(ExpandCalls.without(get.getMap("$"), "next"));
        assertThat(objects(get, "outgoing").keySet()).as("ordinal is no field of a document, so the expression lets "
            + "no document through, the tagged red neither").containsExactly(OWN + "blue/two", OWN + "red/one");
    }

    @Test
    void a_filter_that_takes_away_more_edges_than_the_budget_leaves_remaining_0() {
        JsonPath without = ExpandCalls.page(Way.GET, BUDGET, ExpandCalls.arguments("document", "slug eq 'narrow'",
            Optional.of("outgoing(levels=1)")));
        assertThat(without.getList("objects[0].expanded.outgoing.edges")).as("without the filter").hasSize(200);
        assertThat(without.getLong("objects[0].expanded.outgoing.remaining")).as("253 edges, 200 shown")
            .isEqualTo(53L);
        JsonPath with = ExpandCalls.page(Way.GET, BUDGET, ExpandCalls.arguments("document", "slug eq 'narrow'",
            Optional.of("outgoing(levels=1;filter=title eq 'Keep')")));
        assertThat(with.getList("objects[0].expanded.outgoing.edges.target")).as("the three edges to an object "
            + "the filter lets through").containsExactlyElementsOf(IntStream.range(0, 3)
                .mapToObj(n -> String.format("%sk%03d", ExpandCalls.own(BUDGET), n)).toList());
        assertThat(with.getLong("objects[0].expanded.outgoing.remaining")).as("the 250 edges without an object "
            + "exist for this call no more").isZero();
    }

    @Test
    void remaining_counts_the_edges_the_filter_lets_through_alone() {
        JsonPath without = ExpandCalls.page(Way.GET, BUDGET, ExpandCalls.arguments("document", "slug eq 'wide'",
            Optional.of("outgoing(levels=1)")));
        assertThat(without.getList("objects[0].expanded.outgoing.edges")).as("without the filter").hasSize(200);
        assertThat(without.getLong("objects[0].expanded.outgoing.remaining")).as("250 edges, 200 shown")
            .isEqualTo(50L);
        JsonPath with = ExpandCalls.page(Way.GET, BUDGET, ExpandCalls.arguments("document", "slug eq 'wide'",
            Optional.of("outgoing(levels=1;filter=title eq 'Keep')")));
        assertThat(with.getList("objects[0].expanded.outgoing.edges.target")).as("the first 200 of the 210 edges "
            + "the filter lets through, in their order").containsExactlyElementsOf(IntStream.range(0, 200)
                .mapToObj(n -> String.format("%sk%03d", ExpandCalls.own(BUDGET), n)).toList());
        assertThat(with.getLong("objects[0].expanded.outgoing.remaining")).as("210 let through, 200 shown; the 40 "
            + "unresolved edges are not counted").isEqualTo(10L);
    }

    @Test
    void a_semicolon_sent_raw_on_get_separates_the_query_parameters_and_is_refused_typed_never_with_500() {
        Response answer = given().urlEncodingEnabled(false).queryParam("target", "document")
            .queryParam("filter", "slug%20eq%20%27hub%27").queryParam("expand", "outgoing(levels=1;select=title)")
            .get("/api/" + SCOPE + "/default");
        assertThat(answer.statusCode()).as(answer.asString()).isNotEqualTo(500).isEqualTo(400);
        assertThat(answer.jsonPath().getString("reason")).as(answer.asString()).isEqualTo("ARGUMENT_INVALID");
        assertThat(answer.jsonPath().getList("data.offenders")).as("observed: the raw ; ends the parameter expand, "
            + "and select=title) arrives as the argument select, outside its form: " + answer.asString())
            .containsExactly("select");
        Response encoded = given().queryParam("target", "document").queryParam("filter", "slug eq 'hub'")
            .queryParam("expand", "outgoing(levels=1;select=title)").get("/api/" + SCOPE + "/default");
        assertThat(encoded.statusCode()).as("encoded as %3B, the same call answers: " + encoded.asString())
            .isEqualTo(200);
        List<Map<String, Object>> fields = encoded.jsonPath().getList("objects[0].expanded.outgoing.edges.object"
            + ".fields");
        assertThat(fields.stream().filter(Objects::nonNull).toList()).as("each object in its title alone")
            .isNotEmpty().allSatisfy(shown -> assertThat(shown.keySet()).containsExactly("title"));
    }

    /**
     * The objects at the other ends of the edges of the first object of
     * {@code page} in {@code relation}, by address, in the order of the
     * edges.
     */
    @SuppressWarnings("unchecked")
    private static Map<String, Map<String, Object>> objects(JsonPath page, String relation) {
        Map<String, Map<String, Object>> objects = new LinkedHashMap<>();
        List<Map<String, Object>> edges = page.getList("objects[0].expanded." + relation + ".edges");
        for (Map<String, Object> edge : edges) {
            Map<String, Object> object = (Map<String, Object>) edge.get("object");
            if (object != null) {
                objects.put((String) object.get("address"), object);
            }
        }
        return objects;
    }

    /** The states of the edges of the first object of {@code page} in {@code relation}. */
    private static Set<String> states(JsonPath page, String relation) {
        return new LinkedHashSet<>(page.getList("objects[0].expanded." + relation + ".edges.state"));
    }

    /**
     * The objects a query of {@code target} with {@code filter} shows in the
     * folder default of the scope, by address; none where the filter does not
     * resolve against the target.
     */
    private static Map<String, Map<String, Object>> queried(String target, String filter) {
        Map<String, Object> arguments = ExpandCalls.arguments(target, filter, Optional.empty());
        arguments.put("page_size", 200);
        MoveCalls.Answer answer = QueryCalls.query(Way.GET, SCOPE, "default", arguments);
        Map<String, Map<String, Object>> objects = new LinkedHashMap<>();
        if (answer.refused()) {
            assertThat(answer.reason()).as(target + " " + filter + ": " + answer.raw()).isEqualTo("PREDICATE_UNKNOWN");
            return objects;
        }
        assertThat(answer.body().getString("next_cursor")).as("one page holds them").isNull();
        List<Map<String, Object>> found = answer.body().getList("objects");
        found.forEach(object -> objects.put((String) object.get("address"), object));
        return objects;
    }

    /** The addresses {@code own}{@code prefix}000 to the one before {@code count}, separated by blanks. */
    private static String targets(String own, String prefix, int count) {
        List<String> targets = new ArrayList<>();
        IntStream.range(0, count).forEach(n -> targets.add(String.format("%s%s%03d", own, prefix, n)));
        return targets.stream().collect(Collectors.joining(" "));
    }
}
