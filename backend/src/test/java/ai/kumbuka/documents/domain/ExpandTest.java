/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Properties;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The expansion of a query, read and held against the table of the relations
 * (REA-0001 S8, A4; the concept of the documents, section 6): the form of
 * {@code expand} -- a list of relation names, each with at most
 * {@code (levels=n)}, n from 1 to 4, 2 where left out, blanks around commas,
 * brackets and {@code =} --, every text outside it, the two relations in their
 * fixed order whatever the order sent, and every name that is no relation
 * refused under {@code expand.<name>}. Every expectation is a literal of the
 * order, but one: the description of {@code expand} is held against every
 * relation of the table, read from the table on purpose, so that a relation
 * added to it without a description turns the test red; the two relations of
 * today are held as literals beside it.
 */
class ExpandTest {

    @Test
    void the_relations_are_outgoing_and_incoming_in_that_order() {
        assertThat(Relation.names()).containsExactly("outgoing", "incoming");
        assertThat(Relation.OUTGOING.direction()).isEqualTo("outgoing");
        assertThat(Relation.INCOMING.direction()).isEqualTo("incoming");
    }

    @Test
    void the_description_of_expand_names_every_relation_of_the_table() throws IOException {
        Properties bundle = new Properties();
        try (InputStream text = ExpandTest.class.getResourceAsStream("/messages/argument.properties")) {
            assertThat(text).as("the bundle of the argument descriptions").isNotNull();
            bundle.load(new InputStreamReader(text, StandardCharsets.UTF_8));
        }
        assertThat(bundle.getProperty("expand")).as("the description of expand").isNotBlank()
            .contains("outgoing", "incoming");
        for (String name : Relation.names()) {
            assertThat(bundle.getProperty("expand")).as("the description names the relation " + name).contains(name);
        }
    }

    @Test
    void a_list_of_names_is_read_with_levels_2_where_left_out_and_blanks_around_commas_brackets_and_equals() {
        assertThat(Expand.read("outgoing")).contains(new Expand(List.of(new Expand.Entry("outgoing", 2))));
        assertThat(Expand.read(" outgoing ( levels = 3 ) ,\tincoming ")).contains(new Expand(List.of(
            new Expand.Entry("outgoing", 3), new Expand.Entry("incoming", 2))));
        assertThat(Expand.read("incoming(levels=1),outgoing(levels=4)")).contains(new Expand(List.of(
            new Expand.Entry("incoming", 1), new Expand.Entry("outgoing", 4))));
        assertThat(Expand.read("foo,document")).as("a name in the grammar passes the form")
            .contains(new Expand(List.of(new Expand.Entry("foo", 2), new Expand.Entry("document", 2))));
        String names = IntStream.range(0, 64).mapToObj(n -> "n" + n).collect(Collectors.joining(","));
        assertThat(Expand.read(names)).as("64 entries").get()
            .satisfies(read -> assertThat(read.entries()).hasSize(64));
        assertThat(Expand.read("outgoing" + " ".repeat(1992))).as("2000 characters").isPresent();
    }

    @Test
    void every_text_outside_the_form_is_refused() {
        List<String> texts = List.of("", " ", "\t", "outgoing\u0000", "outgoing" + " ".repeat(1993),
            "outgoing,,incoming", "outgoing,", ",outgoing", "*", "outgoing/incoming", "ns.outgoing", "ns.*",
            "outgoing,outgoing", "outgoing(levels=1),outgoing", "outgoing()", "outgoing( )", "outgoing($select=title)",
            "outgoing(filter=state eq 'resolved')", "outgoing($levels=2)", "outgoing(levels=2;levels=3)",
            "outgoing(levels=2,levels=3)", "outgoing(levels=0)", "outgoing(levels=5)", "outgoing(levels=max)",
            "outgoing(levels=+2)", "outgoing(levels=02)", "outgoing(levels=-1)", "outgoing(levels=2",
            "outgoing(", "outgoing)", "outgoing(levels=2))", "outgoing((levels=2))", "outgoing(levels=2)x",
            "outgoing(levels)", "outgoing(=2)", "outgoing(LEVELS=2)", "Outgoing", "1outgoing", "out-going",
            "a" + "b".repeat(64), "outgoing incoming",
            IntStream.range(0, 65).mapToObj(n -> "n" + n).collect(Collectors.joining(",")));
        for (String text : texts) {
            assertThat(Expand.read(text)).as(text.length() > 40 ? text.substring(0, 40) : text).isEmpty();
        }
    }

    @Test
    void the_relations_follow_their_fixed_order_whatever_the_order_sent() {
        assertThat(Expand.read("incoming(levels=1),outgoing").orElseThrow().reaches()).containsExactly(
            new Expand.Reach(Relation.OUTGOING, 2), new Expand.Reach(Relation.INCOMING, 1));
        assertThat(Expand.read("incoming").orElseThrow().reaches()).containsExactly(
            new Expand.Reach(Relation.INCOMING, 2));
        assertThat(Expand.NONE.reaches()).isEmpty();
        assertThat(Expand.NONE.isEmpty()).isTrue();
    }

    @Test
    void a_name_that_is_no_relation_is_invalid_under_expand_every_one_in_the_order_sent() {
        for (String name : new String[] {"document", "tags", "foo", "refs", "outgoing_", "out"}) {
            assertThatThrownBy(() -> Expand.read("outgoing," + name).orElseThrow().reaches()).as(name)
                .isInstanceOfSatisfying(DocumentsException.class, refused -> {
                    assertThat(refused.reason()).isEqualTo(DocumentsException.Reason.ARGUMENT_INVALID);
                    assertThat(refused.offenders()).containsExactly("expand." + name);
                });
        }
        assertThatThrownBy(() -> Expand.read("tags(levels=1),incoming,document").orElseThrow().reaches())
            .isInstanceOfSatisfying(DocumentsException.class, refused ->
                assertThat(refused.offenders()).containsExactly("expand.tags", "expand.document"));
        assertThat(Expand.read("foo")).as("the form takes it, the resolution refuses it").isPresent();
    }
}
