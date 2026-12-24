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

/**
 * The choice between the refusals of an expression of the filter of a
 * relation that resolves against neither type: where both are of the same
 * code and name different paths, the refusal against the type of a document
 * is the one the call answers with. Two refusals {@code ARGUMENT_INVALID}
 * with different paths arise from no expression: the parser refuses a field
 * one type lacks as {@code PREDICATE_UNKNOWN} before any operator or literal
 * is judged, and the fields both types share are of the same kind and the
 * same absence, so the rule is shown on {@link RelationFilter#chosen}, which
 * {@link RelationFilter#resolve} calls, with refusals built here. Two
 * refusals {@code PREDICATE_UNKNOWN} with different paths arise from
 * {@code document/foo eq 'a'} and are shown through
 * {@link RelationFilter#resolve} as well; the case of one
 * {@code ARGUMENT_INVALID} beside one {@code PREDICATE_UNKNOWN} is held in
 * {@code ExpandTest}.
 */
class RelationFilterTest {

    @Test
    void of_two_argument_invalid_refusals_with_different_paths_the_one_against_a_document_is_chosen() {
        Filter.Refusal document = new Filter.Refusal(DocumentsException.Reason.ARGUMENT_INVALID,
            List.of("filter.title"));
        Filter.Refusal section = new Filter.Refusal(DocumentsException.Reason.ARGUMENT_INVALID,
            List.of("filter.document.title"));

        assertThat(RelationFilter.chosen(document, section)).isEqualTo(document);
    }

    @Test
    void of_two_predicate_unknown_refusals_with_different_paths_the_one_against_a_document_is_chosen() {
        Filter.Refusal document = new Filter.Refusal(DocumentsException.Reason.PREDICATE_UNKNOWN,
            List.of("filter.document"));
        Filter.Refusal section = new Filter.Refusal(DocumentsException.Reason.PREDICATE_UNKNOWN,
            List.of("filter.document.foo"));

        assertThat(RelationFilter.chosen(document, section)).isEqualTo(document);
    }

    @Test
    void an_expression_unknown_against_both_types_under_different_paths_is_refused_with_the_path_of_a_document() {
        String text = "document/foo eq 'a'";
        assertThat(QueryModel.parse(text, QueryModel.Target.DOCUMENT)).isInstanceOfSatisfying(Filter.class,
            read -> assertThat(read.refusal()).contains(new Filter.Refusal(
                DocumentsException.Reason.PREDICATE_UNKNOWN, List.of("filter.document"))));
        assertThat(QueryModel.parse(text, QueryModel.Target.SECTION)).isInstanceOfSatisfying(Filter.class,
            read -> assertThat(read.refusal()).contains(new Filter.Refusal(
                DocumentsException.Reason.PREDICATE_UNKNOWN, List.of("filter.document.foo"))));

        assertThat(RelationFilter.resolve(text).refusal()).contains(new Filter.Refusal(
            DocumentsException.Reason.PREDICATE_UNKNOWN, List.of("filter.document")));
    }

    @Test
    void a_filter_on_creator_or_contributor_of_a_document_or_a_section_is_refused_naming_the_option() {
        Filter.Refusal invalid = new Filter.Refusal(DocumentsException.Reason.ARGUMENT_INVALID, List.of("filter"));
        for (String text : List.of("creator eq 'probe-writer'", "contributor eq 'probe-second'", "creator eq null",
                "title eq 'a' or contributor ne null", "not (creator eq 'x')", "document/creator eq 'x'",
                "slug eq 'a' or not (document/contributor eq 'x')")) {
            RelationFilter.Resolution resolution = RelationFilter.resolve(text);
            assertThat(resolution.refusal()).as(text).contains(invalid);
            assertThat(resolution.filter()).as(text).isEmpty();
        }
        assertThat(RelationFilter.resolve("title eq 'a'").filter()).as("a filter naming no person resolves")
            .isPresent();
    }
}
