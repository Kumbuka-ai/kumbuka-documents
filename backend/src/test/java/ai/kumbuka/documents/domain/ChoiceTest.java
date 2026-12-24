/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The selection of a query held against the table of its target (REA-0001
 * S8; the concept of the documents, sections 6 and 7): the complete object of
 * each target in its fixed order, the standard selection, a list in the
 * fixed order, what each selection leaves out, and the names it refuses; and,
 * for the selection of a relation, what a list chooses within each table
 * without refusing, and which names no table holds. Every expectation is a literal of the
 * order: the members of read with {@code include=meta} in their order, the
 * new members at their fixed place, and the cheap members the order names.
 */
class ChoiceTest {

    /** The complete object of a document, in its order. */
    private static final List<String> DOCUMENT = List.of("title", "purpose", "language", "summary", "existence",
        "trashed_by", "trashed_at", "version", "created_at", "updated_at", "creator", "contributor", "tags",
        "derived_summary_state", "totals");

    /** The complete object of a section, in its order. */
    private static final List<String> SECTION = List.of("slug", "title", "ordinal", "size", "tokens_estimated",
        "language_effective", "availability", "valid_from", "valid_until", "protected", "existence", "version",
        "created_at", "updated_at", "creator", "contributor", "tags", "derived_summary_state", "document");

    @Test
    void every_member_is_the_complete_object_in_its_fixed_order() {
        Choice.Chosen document = new Choice.Every().of(QueryModel.Target.DOCUMENT);
        assertThat(document.members()).extracting(QueryMember::member).containsExactlyElementsOf(DOCUMENT);
        Choice.Chosen section = new Choice.Every().of(QueryModel.Target.SECTION);
        assertThat(section.members()).extracting(QueryMember::member).containsExactlyElementsOf(SECTION);
    }

    @Test
    void the_standard_selection_carries_the_cheap_members_in_the_order_of_the_object() {
        Choice.Chosen document = new Choice.Standard().of(QueryModel.Target.DOCUMENT);
        assertThat(document.members()).extracting(QueryMember::member).containsExactly("title", "purpose", "summary",
            "version", "derived_summary_state", "totals");
        Choice.Chosen section = new Choice.Standard().of(QueryModel.Target.SECTION);
        assertThat(section.members()).extracting(QueryMember::member).containsExactly("title", "size",
            "tokens_estimated", "availability", "version", "derived_summary_state", "document");
    }

    @Test
    void a_list_chooses_its_names_in_the_order_of_the_object_whatever_the_order_sent() {
        Choice.Chosen chosen = new Choice.Named(List.of("totals", "tags", "title")).of(QueryModel.Target.DOCUMENT);
        assertThat(chosen.members()).extracting(QueryMember::member).containsExactly("title", "tags", "totals");
        assertThat(new Choice.Named(DOCUMENT.reversed()).of(QueryModel.Target.DOCUMENT).members())
            .extracting(QueryMember::member).as("a list of every member in reverse is the complete object")
            .containsExactlyElementsOf(DOCUMENT);
    }

    @Test
    void a_name_that_is_no_member_of_the_target_is_refused_naming_it_under_select() {
        for (String name : new String[] {"body", "derived", "foo", "tokens_estimated", "document", "slug"}) {
            assertThatThrownBy(() -> new Choice.Named(List.of("title", name)).of(QueryModel.Target.DOCUMENT)).as(name)
                .isInstanceOfSatisfying(DocumentsException.class, refused -> {
                    assertThat(refused.reason()).isEqualTo(DocumentsException.Reason.ARGUMENT_INVALID);
                    assertThat(refused.offenders()).containsExactly("select." + name);
                });
        }
        for (String name : new String[] {"body", "derived", "foo", "totals", "purpose", "summary", "language"}) {
            assertThatThrownBy(() -> new Choice.Named(List.of(name, "title")).of(QueryModel.Target.SECTION)).as(name)
                .isInstanceOfSatisfying(DocumentsException.class, refused ->
                    assertThat(refused.offenders()).containsExactly("select." + name));
        }
        assertThatThrownBy(() -> new Choice.Named(List.of("foo", "title", "body")).of(QueryModel.Target.DOCUMENT))
            .isInstanceOfSatisfying(DocumentsException.class, refused ->
                assertThat(refused.offenders()).as("every unknown name, in the order sent")
                    .containsExactly("select.foo", "select.body"));
    }

    @Test
    void a_member_without_a_value_stays_absent() {
        Choice.Chosen chosen = new Choice.Named(List.of("summary", "title")).of(QueryModel.Target.DOCUMENT);
        java.util.Map<String, Object> complete = new java.util.LinkedHashMap<>();
        complete.put("version", 3L);
        complete.put("title", "T");
        assertThat(chosen.shown(complete)).as("version is no member chosen, summary has no value")
            .containsExactly(java.util.Map.entry("title", "T"));
    }

    @Test
    void each_selection_names_the_members_it_left_out_in_the_order_of_the_object() {
        assertThat(new Choice.Standard().of(QueryModel.Target.DOCUMENT).omitted()).containsExactly("language",
            "existence", "trashed_by", "trashed_at", "created_at", "updated_at", "creator", "contributor", "tags");
        assertThat(new Choice.Standard().of(QueryModel.Target.SECTION).omitted()).containsExactly("slug", "ordinal",
            "language_effective", "valid_from", "valid_until", "protected", "existence", "created_at", "updated_at",
            "creator", "contributor", "tags");
        assertThat(new Choice.Named(List.of("title")).of(QueryModel.Target.DOCUMENT).omitted()).containsExactly(
            "purpose", "language", "summary", "existence", "trashed_by", "trashed_at", "version", "created_at",
            "updated_at", "creator", "contributor", "tags", "derived_summary_state", "totals");
        assertThat(new Choice.Named(List.of("title")).of(QueryModel.Target.SECTION).omitted()).containsExactly(
            "slug", "ordinal", "size", "tokens_estimated", "language_effective", "availability", "valid_from",
            "valid_until", "protected", "existence", "version", "created_at", "updated_at", "creator", "contributor",
            "tags", "derived_summary_state", "document");
        assertThat(new Choice.Named(List.of("version", "title")).of(QueryModel.Target.DOCUMENT).omitted())
            .as("version, title, title").containsExactly("purpose", "language", "summary", "existence",
                "trashed_by", "trashed_at", "created_at", "updated_at", "creator", "contributor", "tags",
                "derived_summary_state", "totals");
        assertThat(new Choice.Named(List.of("version", "title")).of(QueryModel.Target.SECTION).omitted())
            .containsExactly("slug", "ordinal", "size", "tokens_estimated", "language_effective", "availability",
                "valid_from", "valid_until", "protected", "existence", "created_at", "updated_at", "creator",
                "contributor", "tags", "derived_summary_state", "document");
        assertThat(new Choice.Every().of(QueryModel.Target.DOCUMENT).omitted()).isEmpty();
        assertThat(new Choice.Every().of(QueryModel.Target.SECTION).omitted()).isEmpty();
        assertThat(new Choice.Named(DOCUMENT.reversed()).of(QueryModel.Target.DOCUMENT).omitted()).isEmpty();
        assertThat(new Choice.Named(SECTION.reversed()).of(QueryModel.Target.SECTION).omitted()).isEmpty();
        assertThat(new Choice.Named(List.of("summary")).of(QueryModel.Target.DOCUMENT).omitted())
            .as("a member chosen is never named, whether an object carries a value for it or not")
            .doesNotContain("summary").containsExactly("title", "purpose", "language", "existence", "trashed_by",
                "trashed_at", "version", "created_at", "updated_at", "creator", "contributor", "tags",
                "derived_summary_state", "totals");
    }

    @Test
    void creator_and_contributor_stand_after_updated_at_in_both_targets_outside_the_standard_selection() {
        for (QueryModel.Target target : QueryModel.Target.values()) {
            List<String> complete = new Choice.Every().of(target).members().stream().map(QueryMember::member).toList();
            assertThat(complete.subList(complete.indexOf("updated_at"), complete.indexOf("updated_at") + 3))
                .as(target.value()).containsExactly("updated_at", "creator", "contributor");
            assertThat(new Choice.Standard().of(target).members()).extracting(QueryMember::member).as(target.value())
                .doesNotContain("creator", "contributor");
            assertThat(new Choice.Standard().of(target).omitted()).as(target.value())
                .containsSubsequence("updated_at", "creator", "contributor");
            Choice.Chosen named = new Choice.Named(List.of("contributor", "creator")).of(target);
            assertThat(named.members()).extracting(QueryMember::member).containsExactly("creator", "contributor");
            assertThat(named.omitted()).doesNotContain("creator", "contributor");
        }
    }

    @Test
    void the_estimate_of_a_size_is_a_quarter_rounded_up() {
        assertThat(OutlineTotals.estimate(0)).isZero();
        assertThat(OutlineTotals.estimate(1)).isEqualTo(1);
        assertThat(OutlineTotals.estimate(4)).isEqualTo(1);
        assertThat(OutlineTotals.estimate(5)).isEqualTo(2);
        assertThat(new OutlineTotals(2, 9).fields()).containsExactly(java.util.Map.entry("section_count", 2L),
            java.util.Map.entry("size", 9L), java.util.Map.entry("tokens_estimated", 3L));
    }
    @Test
    void within_a_target_a_list_chooses_the_names_of_its_table_and_refuses_none() {
        Choice list = new Choice.Named(List.of("slug", "purpose", "title", "foo"));
        Choice.Chosen document = list.within(QueryModel.Target.DOCUMENT);
        assertThat(document.members()).extracting(QueryMember::member).containsExactly("title", "purpose");
        assertThat(document.omitted()).containsExactly("language", "summary", "existence", "trashed_by",
            "trashed_at", "version", "created_at", "updated_at", "creator", "contributor", "tags",
            "derived_summary_state", "totals");
        Choice.Chosen section = list.within(QueryModel.Target.SECTION);
        assertThat(section.members()).extracting(QueryMember::member).containsExactly("slug", "title");
        Choice.Chosen none = new Choice.Named(List.of("totals")).within(QueryModel.Target.SECTION);
        assertThat(none.members()).as("no member of the table named: none chosen").isEmpty();
        assertThat(none.omitted()).as("and every one left out").containsExactlyElementsOf(SECTION);
        assertThat(new Choice.Every().within(QueryModel.Target.SECTION).omitted()).isEmpty();
        assertThat(new Choice.Standard().within(QueryModel.Target.DOCUMENT).members()).extracting(QueryMember::member)
            .containsExactly("title", "purpose", "summary", "version", "derived_summary_state", "totals");
    }

    @Test
    void the_unknown_names_are_those_of_no_table_named_in_the_order_sent() {
        List<QueryModel.Target> both = List.of(QueryModel.Target.DOCUMENT, QueryModel.Target.SECTION);
        assertThat(new Choice.Named(List.of("zeta", "slug", "purpose", "alpha", "body")).unknown(both))
            .containsExactly("zeta", "alpha", "body");
        assertThat(new Choice.Named(List.of("slug", "purpose")).unknown(List.of(QueryModel.Target.DOCUMENT)))
            .containsExactly("slug");
        assertThat(new Choice.Every().unknown(both)).isEmpty();
        assertThat(new Choice.Standard().unknown(both)).isEmpty();
    }
}
