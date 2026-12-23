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

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The budget of an expansion (REA-0001 S8, A4; the concept of the documents,
 * section 6, "what goes beyond the budget is not delivered but named as left
 * out"), against the running service and PostgreSQL under the real roles
 * (C22.3): 200 edges per call over every object of the page, both relations
 * and every level, spent level by level, outgoing before incoming, the
 * objects in the order of the answer and the edges of an object in their
 * order; every edge beyond it counted in the {@code remaining} of its object,
 * and {@code expanded} there all the same. An object with 199, 200 and 201
 * edges; the budget spent in the middle of a level, between the relations and
 * before the second level; and the cut of an object in the order of the bytes,
 * where a hyphen and an underscore order otherwise in a linguistic collation.
 * A selection of the relation changes neither the budget nor
 * {@code remaining}. The figures are literals of the order: 200, and the edges
 * each test lays down.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
class QueryExpandBudgetIT {

    private static final String SCOPE = "query-expand-budget";
    private static final String OWN = ExpandCalls.own(SCOPE);

    /** Whether the documents of the class are laid down; through the service, so once it runs. */
    private static boolean laid;

    @BeforeEach
    void layDownTheDocuments() {
        if (laid) {
            return;
        }
        laid = true;
        DatabaseResource.scope(SCOPE);
        for (String slug : List.of("many", "mid", "rel", "feeder", "deep", "order")) {
            ExpandCalls.document(SCOPE, slug);
        }
        for (int count : new int[] {199, 200, 201}) {
            ExpandCalls.section(SCOPE, "many", "e" + count, targets("e" + count + "-", count));
        }
        ExpandCalls.section(SCOPE, "mid", "m1", targets("m1-", 150));
        ExpandCalls.section(SCOPE, "mid", "m2", targets("m2-", 100));
        ExpandCalls.section(SCOPE, "mid", "m3", targets("m3-", 10));
        ExpandCalls.section(SCOPE, "rel", "between", targets("b-", 200));
        for (int i = 0; i < 30; i++) {
            ExpandCalls.section(SCOPE, "feeder", String.format("f%02d", i), OWN + "rel/between");
        }
        ExpandCalls.section(SCOPE, "deep", "next", targets("n-", 3));
        ExpandCalls.section(SCOPE, "deep", "first", targets("d-", 199) + " " + OWN + "deep/next");
        ExpandCalls.section(SCOPE, "order", "cut", targets("aaa", 199) + " " + OWN + "x_a " + OWN + "x-b");
    }

    @Test
    void an_object_with_199_200_and_201_edges_shows_199_200_and_200_with_remaining_0_0_and_1() {
        Map<String, long[]> expected = Map.of("e199", new long[] {199, 0}, "e200", new long[] {200, 0},
            "e201", new long[] {200, 1});
        expected.forEach((slug, figures) -> {
            JsonPath page = page("document/slug eq 'many' and slug eq '" + slug + "'", "outgoing(levels=1)");
            assertThat(page.getList("objects[0].expanded.outgoing.edges")).as(slug).hasSize((int) figures[0]);
            assertThat(page.getLong("objects[0].expanded.outgoing.remaining")).as(slug).isEqualTo(figures[1]);
        });
    }

    @Test
    void the_budget_spent_in_the_middle_of_a_level_leaves_the_rest_of_the_cut_object_and_all_of_the_next() {
        JsonPath page = page("document/slug eq 'mid'", "outgoing(levels=1)");
        assertThat(QueryCalls.sectionPaths(page)).containsExactly("default/mid/m1", "default/mid/m2",
            "default/mid/m3");
        assertThat(page.getList("objects.expanded.outgoing.edges.collect { it.size() }")).containsExactly(150, 50, 0);
        assertThat(page.getList("objects.expanded.outgoing.remaining")).containsExactly(0, 50, 10);
        List<Object> cut = page.getList("objects[1].expanded.outgoing.edges.target");
        assertThat(cut).as("the first 50 of m2 in their order").containsExactlyElementsOf(
            IntStream.range(0, 50).mapToObj(n -> String.format("%sm2-%03d", OWN, n)).toList());
    }

    @Test
    void a_selection_of_the_relation_changes_neither_the_budget_nor_remaining() {
        for (String select : List.of("title", "*", "ordinal")) {
            JsonPath page = page("document/slug eq 'mid'", "outgoing(levels=1;select=" + select + ")");
            assertThat(page.getList("objects.expanded.outgoing.edges.collect { it.size() }")).as(select)
                .containsExactly(150, 50, 0);
            assertThat(page.getList("objects.expanded.outgoing.remaining")).as(select).containsExactly(0, 50, 10);
        }
        JsonPath deep = page("document/slug eq 'deep' and slug eq 'first'", "outgoing(select=title)");
        assertThat(deep.getList("objects[0].expanded.outgoing.edges")).hasSize(200);
        @SuppressWarnings("unchecked")
        Map<String, Object> next = (Map<String, Object>) deep.getList("objects[0].expanded.outgoing.edges.object")
            .stream().filter(object -> object != null).findFirst().orElseThrow();
        assertThat(next.get("fields")).as("the object of the relation in its selection")
            .isEqualTo(Map.of("title", "Title of next"));
        assertThat(next.get("expanded")).as("the second level as without the selection")
            .isEqualTo(Map.of("outgoing", Map.of("edges", List.of(), "remaining", 3)));
    }

    @Test
    void the_object_cut_is_the_last_one_the_budget_reaches_in_the_order_of_the_answer_whatever_its_name() {
        JsonPath page = ExpandCalls.page(Way.GET, SCOPE, Map.of("target", "section", "filter",
            "document/slug eq 'mid'", "direction", "desc", "expand", "outgoing(levels=1)"));
        assertThat(QueryCalls.sectionPaths(page)).containsExactly("default/mid/m3", "default/mid/m2",
            "default/mid/m1");
        assertThat(page.getList("objects.expanded.outgoing.edges.collect { it.size() }")).containsExactly(10, 100, 90);
        assertThat(page.getList("objects.expanded.outgoing.remaining")).containsExactly(0, 0, 60);
        assertThat(page.getList("objects[2].expanded.outgoing.edges.target")).as("the first 90 of m1 in their order")
            .containsExactlyElementsOf(IntStream.range(0, 90).mapToObj(n -> String.format("%sm1-%03d", OWN, n))
                .toList());
    }

    @Test
    void the_budget_spent_by_outgoing_leaves_incoming_its_count_alone() {
        JsonPath both = page("document/slug eq 'rel'", "outgoing(levels=1),incoming(levels=1)");
        assertThat(both.getList("objects[0].expanded.outgoing.edges")).hasSize(200);
        assertThat(both.getLong("objects[0].expanded.outgoing.remaining")).isZero();
        assertThat(both.getList("objects[0].expanded.incoming.edges")).as("expanded stands beyond the budget")
            .isEmpty();
        assertThat(both.getLong("objects[0].expanded.incoming.remaining")).isEqualTo(30L);

        JsonPath incoming = page("document/slug eq 'rel'", "incoming(levels=1)");
        assertThat(incoming.getList("objects[0].expanded.incoming.edges")).as("alone, the 30 come").hasSize(30);
        assertThat(incoming.getLong("objects[0].expanded.incoming.remaining")).isZero();
    }

    @Test
    void the_budget_spent_on_the_first_level_leaves_the_second_its_counts_alone() {
        JsonPath page = page("document/slug eq 'deep' and slug eq 'first'", "outgoing");
        List<Map<String, Object>> edges = page.getList("objects[0].expanded.outgoing.edges");
        assertThat(edges).hasSize(200);
        assertThat(page.getLong("objects[0].expanded.outgoing.remaining")).isZero();
        List<Map<String, Object>> shown = edges.stream().filter(edge -> edge.containsKey("object")).toList();
        assertThat(shown).as("one target stands").hasSize(1);
        @SuppressWarnings("unchecked")
        Map<String, Object> next = (Map<String, Object>) shown.get(0).get("object");
        assertThat(next.get("address")).isEqualTo(OWN + "deep/next");
        assertThat(next.get("expanded")).as("the second level shows none of its three edges and names them")
            .isEqualTo(Map.of("outgoing", Map.of("edges", List.of(), "remaining", 3)));
    }

    @Test
    void the_cut_of_an_object_follows_the_order_of_the_bytes() {
        JsonPath page = page("document/slug eq 'order' and slug eq 'cut'", "outgoing(levels=1)");
        List<Object> targets = page.getList("objects[0].expanded.outgoing.edges.target");
        assertThat(targets).hasSize(200);
        assertThat(targets.get(199)).as("a hyphen, 0x2D, before an underscore, 0x5F, whatever else follows")
            .isEqualTo(OWN + "x-b");
        assertThat(targets).doesNotContain(OWN + "x_a");
        assertThat(page.getLong("objects[0].expanded.outgoing.remaining")).isEqualTo(1L);
    }

    /** A page of sections of the scope with {@code filter} and {@code expand}, on GET. */
    private static JsonPath page(String filter, String expand) {
        return ExpandCalls.page(Way.GET, SCOPE, ExpandCalls.arguments("section", filter, Optional.of(expand)));
    }

    /** {@code count} addresses of the scope at which nothing stands, {@code <prefix>000} and on, by blanks. */
    private static String targets(String prefix, int count) {
        return IntStream.range(0, count).mapToObj(n -> String.format("%s%s%03d", OWN, prefix, n))
            .collect(Collectors.joining(" "));
    }
}
