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
 * {@code expand} -- a list of relation names, each with at most one bracket of
 * the options {@code levels=n}, n from 1 to 4, 2 where left out, and
 * {@code select=<selection>}, separated by {@code ;}, each at most once, in
 * either order, blanks around commas, {@code ;}, brackets and {@code =}, the
 * commas inside a bracket separating names of the selection --, every text
 * outside it, the two relations in their fixed order whatever the order sent,
 * every name that is no relation refused under {@code expand.<name>}, every
 * name of the selection of a relation that is a member of neither a document
 * nor a section under {@code expand.<relation>.select.<name>}, all in the order
 * sent, and the members the selection of a relation chooses of each kind.
 * Every expectation is a literal of the order, but one: the description of
 * {@code expand} is held against every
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
    void an_entry_takes_select_beside_levels_in_either_order_and_a_comma_inside_a_bracket_separates_names() {
        assertThat(Expand.read("outgoing(select=title)")).contains(new Expand(List.of(
            new Expand.Entry("outgoing", 2, new Choice.Named(List.of("title"))))));
        assertThat(Expand.read("outgoing(levels=3;select=title,tags)")).contains(new Expand(List.of(
            new Expand.Entry("outgoing", 3, new Choice.Named(List.of("title", "tags"))))));
        assertThat(Expand.read("incoming( select = * ; levels = 1 ),outgoing")).contains(new Expand(List.of(
            new Expand.Entry("incoming", 1, new Choice.Every()), new Expand.Entry("outgoing", 2,
                new Choice.Standard()))));
        assertThat(Expand.read("outgoing(select= title , tags ,title)")).as("a name named twice counted once")
            .contains(new Expand(List.of(new Expand.Entry("outgoing", 2, new Choice.Named(List.of("title",
                "tags"))))));
        assertThat(Expand.read("outgoing(levels=2)")).as("levels alone, the standard selection")
            .contains(new Expand(List.of(new Expand.Entry("outgoing", 2, new Choice.Standard()))));
        String names = IntStream.range(0, 64).mapToObj(n -> "n" + n).collect(Collectors.joining(","));
        assertThat(Expand.read("outgoing(select=" + names + "),incoming")).as("64 names inside the bracket are no "
            + "entries").get().satisfies(read -> {
                assertThat(read.entries()).hasSize(2);
                assertThat(((Choice.Named) read.entries().get(0).choice()).names()).hasSize(64);
            });
        String many = IntStream.range(0, 63).mapToObj(n -> "n" + n).collect(Collectors.joining(","));
        assertThat(Expand.read("outgoing(select=a,b)," + many)).as("64 entries, the commas of the bracket not counted")
            .get().satisfies(read -> assertThat(read.entries()).hasSize(64));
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
            IntStream.range(0, 65).mapToObj(n -> "n" + n).collect(Collectors.joining(",")),
            "outgoing(select=)", "outgoing(select= )", "outgoing(select=title,)", "outgoing(select=,title)",
            "outgoing(select=*,title)", "outgoing(select=a/b)", "outgoing(select=ns.a)", "outgoing(select=title(x))",
            "outgoing(select=title;select=tags)", "outgoing(levels=2;)", "outgoing(;levels=2)",
            "outgoing(SELECT=title)", "outgoing(select=title", "outgoing(select=title))", "outgoing(select=title)x",
            "outgoing(select=" + IntStream.range(0, 65).mapToObj(n -> "n" + n).collect(Collectors.joining(",")) + ")",
            "outgoing(filter=title eq 'x')", "outgoing(select)", "outgoing(select=Title)", "outgoing(select==title)",
            "outgoing(levels=2;select=title;levels=3)", "outgoing(orderby=title)", "outgoing(expand=incoming)",
            "outgoing(select=title)(levels=2)", "outgoing(select=title),", "outgoing(select=title),outgoing");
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

    @Test
    void a_name_of_the_selection_of_a_relation_is_held_against_the_members_of_both_kinds() {
        assertThat(Expand.read("outgoing(select=purpose,slug,title)").orElseThrow().reaches())
            .as("purpose only a document carries, slug only a section").hasSize(1);
        for (String name : new String[] {"body", "foo", "address", "fields", "derived", "document_"}) {
            assertThatThrownBy(() -> Expand.read("outgoing(select=title," + name + ")").orElseThrow().reaches())
                .as(name).isInstanceOfSatisfying(DocumentsException.class, refused -> {
                    assertThat(refused.reason()).isEqualTo(DocumentsException.Reason.ARGUMENT_INVALID);
                    assertThat(refused.offenders()).containsExactly("expand.outgoing.select." + name);
                });
        }
    }

    @Test
    void one_refusal_names_every_defect_in_the_order_of_the_entries_and_of_the_names_sent() {
        assertThatThrownBy(() -> Expand.read("incoming(select=zeta,title,alpha),foo(select=beta),outgoing(select=gamma)"
            + ",tags").orElseThrow().reaches())
            .isInstanceOfSatisfying(DocumentsException.class, refused -> assertThat(refused.offenders())
                .as("the selection of foo, no relation, is not looked at").containsExactly(
                    "expand.incoming.select.zeta", "expand.incoming.select.alpha", "expand.foo",
                    "expand.outgoing.select.gamma", "expand.tags"));
    }

    @Test
    void the_selection_of_a_relation_chooses_the_members_of_each_kind_by_its_table() {
        List<Expand.Reach> reaches = Expand.read("incoming(select=purpose,slug),outgoing(levels=1;select=title)")
            .orElseThrow().reaches();
        assertThat(reaches).extracting(Expand.Reach::relation).containsExactly(Relation.OUTGOING, Relation.INCOMING);
        Expand.Reach outgoing = reaches.get(0);
        assertThat(outgoing.levels()).isEqualTo(1);
        assertThat(outgoing.documents().members()).containsExactly(DocumentMember.TITLE);
        assertThat(outgoing.documents().omitted()).containsExactly("purpose", "language", "summary", "existence",
            "trashed_by", "trashed_at", "version", "created_at", "updated_at", "tags", "derived_summary_state",
            "totals");
        assertThat(outgoing.sections().members()).containsExactly(SectionMember.TITLE);
        assertThat(outgoing.sections().omitted()).containsExactly("slug", "ordinal", "size", "tokens_estimated",
            "language_effective", "availability", "valid_from", "valid_until", "protected", "existence", "version",
            "created_at", "updated_at", "tags", "derived_summary_state", "document");
        Expand.Reach incoming = reaches.get(1);
        assertThat(incoming.documents().members()).as("a name the other kind carries takes no effect")
            .containsExactly(DocumentMember.PURPOSE);
        assertThat(incoming.documents().omitted()).doesNotContain("purpose", "slug").hasSize(12);
        assertThat(incoming.sections().members()).containsExactly(SectionMember.SLUG);
        assertThat(incoming.sections().omitted()).doesNotContain("slug", "purpose").hasSize(16);

        Expand.Reach none = Expand.read("outgoing(select=totals)").orElseThrow().reaches().get(0);
        assertThat(none.sections().members()).as("a list that names no member of a section chooses none of it")
            .isEmpty();
        assertThat(none.sections().omitted()).as("and leaves out every one").hasSize(17).startsWith("slug")
            .endsWith("document");
        Expand.Reach every = Expand.read("outgoing(select=*)").orElseThrow().reaches().get(0);
        assertThat(every.documents().omitted()).as("* leaves out nothing").isEmpty();
        assertThat(every.documents().members()).hasSize(13);
        assertThat(every.sections().omitted()).isEmpty();
        assertThat(every.sections().members()).hasSize(17);
        Expand.Reach standard = Expand.read("outgoing").orElseThrow().reaches().get(0);
        assertThat(standard.documents().members()).as("the standard selection of a document")
            .containsExactly(DocumentMember.TITLE, DocumentMember.PURPOSE, DocumentMember.SUMMARY,
                DocumentMember.VERSION, DocumentMember.DERIVED_SUMMARY_STATE, DocumentMember.TOTALS);
        assertThat(standard.sections().members()).as("the standard selection of a section")
            .containsExactly(SectionMember.TITLE, SectionMember.SIZE, SectionMember.TOKENS_ESTIMATED,
                SectionMember.AVAILABILITY, SectionMember.VERSION, SectionMember.DERIVED_SUMMARY_STATE,
                SectionMember.DOCUMENT);
        assertThat(standard).as("the same as the reach without a selection").isEqualTo(new Expand.Reach(
            Relation.OUTGOING, 2));
    }
}
