/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.adapter.payload;

import ai.kumbuka.documents.domain.Choice;
import ai.kumbuka.documents.domain.DocumentDraft;
import ai.kumbuka.documents.domain.DocumentEdit;
import ai.kumbuka.documents.domain.DocumentsException;
import ai.kumbuka.documents.domain.Expand;
import ai.kumbuka.documents.domain.Filter;
import ai.kumbuka.documents.domain.PageCursor;
import ai.kumbuka.documents.domain.PageRequest;
import ai.kumbuka.documents.domain.QueryModel;
import ai.kumbuka.documents.domain.SortKey;
import ai.kumbuka.documents.surface.Arguments;
import ai.kumbuka.documents.surface.Caller;
import ai.kumbuka.documents.surface.FilterPosition;
import ai.kumbuka.documents.surface.RefusalCode;
import ai.kumbuka.documents.surface.SurfaceException;
import ai.kumbuka.documents.surface.Verb;
import org.assertj.core.api.ThrowableAssert;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The form checks of create, read, edit and query (C1.2): closed against the declaration, in their declared form. */
class ArgumentFormTest {

    private static final Caller ASSISTANT = new Caller("probe-writer", Set.of("owner"), true);

    @Test
    void a_create_in_its_declared_form_is_read_into_its_draft() {
        Arguments arguments = ArgumentForm.close(Verb.CREATE, create(), ASSISTANT);

        assertThat(arguments.scope()).isEqualTo("probe-documents");
        assertThat(arguments.laid()).isEqualTo(new DocumentDraft("default", "guide", "The guide", "How to begin",
            "en"));
        assertThat(arguments.idempotencyKey()).contains("key-1");
    }

    @Test
    void a_create_without_a_folder_is_refused_and_never_given_one() {
        Map<String, Object> sent = create();
        sent.remove("folder");

        refused(() -> ArgumentForm.close(Verb.CREATE, sent, ASSISTANT), RefusalCode.ARGUMENT_MISSING,
            List.of("folder"));
    }

    @Test
    void a_create_without_a_required_field_names_it_by_its_path() {
        Map<String, Object> sent = create();
        sent.put("fields", Map.of("title", "The guide"));

        refused(() -> ArgumentForm.close(Verb.CREATE, sent, ASSISTANT), RefusalCode.ARGUMENT_MISSING,
            List.of("fields.purpose", "fields.language"));
    }

    @Test
    void a_title_over_200_characters_is_refused() {
        Map<String, Object> sent = create();
        sent.put("fields", Map.of("title", "t".repeat(201), "purpose", "p", "language", "en"));

        refused(() -> ArgumentForm.close(Verb.CREATE, sent, ASSISTANT), RefusalCode.ARGUMENT_INVALID,
            List.of("fields.title"));

        sent.put("fields", Map.of("title", "t".repeat(200), "purpose", "p", "language", "en"));
        assertThat(ArgumentForm.close(Verb.CREATE, sent, ASSISTANT).laid().title()).hasSize(200);
    }

    @Test
    void an_upper_case_slug_is_refused_and_never_folded() {
        Map<String, Object> sent = create();
        sent.put("slug", "Guide");

        refused(() -> ArgumentForm.close(Verb.CREATE, sent, ASSISTANT), RefusalCode.ADDRESS_MALFORMED,
            List.of("slug"));
    }

    @Test
    void a_slug_over_63_characters_is_refused() {
        Map<String, Object> sent = create();
        sent.put("slug", "g".repeat(64));

        refused(() -> ArgumentForm.close(Verb.CREATE, sent, ASSISTANT), RefusalCode.ADDRESS_MALFORMED,
            List.of("slug"));
    }

    @Test
    void a_language_outside_the_tag_form_is_refused() {
        Map<String, Object> sent = create();
        sent.put("fields", Map.of("title", "t", "purpose", "p", "language", "English"));

        refused(() -> ArgumentForm.close(Verb.CREATE, sent, ASSISTANT), RefusalCode.ARGUMENT_INVALID,
            List.of("fields.language"));
    }

    @Test
    void an_argument_the_declaration_does_not_name_is_refused_with_what_the_call_accepts() {
        Map<String, Object> sent = create();
        sent.put("as_of", "2026-12-01");

        assertThatThrownBy(() -> ArgumentForm.close(Verb.CREATE, sent, ASSISTANT))
            .isInstanceOfSatisfying(SurfaceException.class, refused -> {
                assertThat(refused.code()).isEqualTo(RefusalCode.ARGUMENT_UNKNOWN);
                assertThat(refused.accepts()).isEqualTo(Verb.CREATE.top());
            });
    }

    @Test
    void a_read_takes_the_complete_address_and_include_meta() {
        Arguments arguments = ArgumentForm.close(Verb.READ, Map.of("address",
            "documents://probe-documents/default/guide", "include", "meta"), ASSISTANT);

        assertThat(arguments.scope()).isEqualTo("probe-documents");
        assertThat(arguments.target().slug()).isEqualTo("guide");
        refused(() -> ArgumentForm.close(Verb.READ, Map.of("address", "documents://probe-documents/default/guide",
            "include", "body"), ASSISTANT), RefusalCode.ARGUMENT_INVALID, List.of("include"));
        refused(() -> ArgumentForm.close(Verb.READ, Map.of("address", "documents://probe-documents/default/guide"),
            ASSISTANT), RefusalCode.ARGUMENT_MISSING, List.of("include"));
    }

    @Test
    void a_read_of_a_truncated_address_is_refused_with_the_calls_carried_there() {
        assertThatThrownBy(() -> ArgumentForm.close(Verb.READ, Map.of("address",
                "documents://probe-documents/default", "include", "meta"), ASSISTANT))
            .isInstanceOfSatisfying(SurfaceException.class, refused -> {
                assertThat(refused.code()).isEqualTo(RefusalCode.ADDRESS_TRUNCATED);
                assertThat(refused.accepts()).containsExactly("documents_create", "documents_query");
            });
        assertThatThrownBy(() -> ArgumentForm.close(Verb.READ, Map.of("address", "documents://probe-documents",
                "include", "meta"), new Caller("probe-writer", Set.of("owner"), false)))
            .isInstanceOfSatisfying(SurfaceException.class, refused -> {
                assertThat(refused.code()).isEqualTo(RefusalCode.ADDRESS_TRUNCATED);
                assertThat(refused.accepts()).as("a scope carries the digest alone").containsExactly("digest");
            });
    }

    private static Map<String, Object> create() {
        Map<String, Object> sent = new HashMap<>();
        sent.put("scope", "probe-documents");
        sent.put("folder", "default");
        sent.put("slug", "guide");
        sent.put("fields", Map.of("title", "The guide", "purpose", "How to begin", "language", "en"));
        sent.put("idempotency_key", "key-1");
        sent.put("unused", null);
        return sent;
    }

    private static void refused(ThrowableAssert.ThrowingCallable call, RefusalCode code, List<String> offenders) {
        assertThatThrownBy(call).isInstanceOfSatisfying(SurfaceException.class, refused -> {
            assertThat(refused.code()).isEqualTo(code);
            assertThat(refused.offenders()).isEqualTo(offenders);
        });
    }

    @Test
    void a_null_argument_is_an_absent_one() {
        Map<String, Object> sent = create();
        sent.put("idempotency_key", null);

        assertThat(ArgumentForm.close(Verb.CREATE, sent, ASSISTANT).idempotencyKey()).isEqualTo(Optional.empty());
    }

    @Test
    void an_edit_in_its_declared_form_is_read_into_its_change() {
        Arguments arguments = ArgumentForm.close(Verb.EDIT, edit(Map.of("title", "New", "summary", "In short")),
            ASSISTANT);

        assertThat(arguments.scope()).isEqualTo("probe-documents");
        assertThat(arguments.target().slug()).isEqualTo("guide");
        assertThat(arguments.conflictToken()).contains("2026-12-14T06:00:00.123456Z");
        assertThat(arguments.changed()).isEqualTo(new DocumentEdit(Optional.of("New"), Optional.empty(),
            Optional.of("In short")));
        assertThat(arguments.idempotencyKey()).contains("edit-1");
    }

    @Test
    void an_edit_without_a_field_or_with_every_field_null_is_missing_its_fields() {
        Map<String, Object> nulls = new HashMap<>();
        nulls.put("title", null);
        nulls.put("summary", null);
        for (Map<String, Object> fields : List.<Map<String, Object>>of(Map.of(), nulls)) {
            refused(() -> ArgumentForm.close(Verb.EDIT, edit(fields), ASSISTANT), RefusalCode.ARGUMENT_MISSING,
                List.of("fields"));
        }
        Map<String, Object> sent = edit(Map.of("title", "t"));
        sent.remove("fields");
        refused(() -> ArgumentForm.close(Verb.EDIT, sent, ASSISTANT), RefusalCode.ARGUMENT_MISSING,
            List.of("fields"));
    }

    @Test
    void a_null_summary_on_an_edit_is_left_out_and_removes_nothing() {
        Map<String, Object> fields = new HashMap<>();
        fields.put("title", "New");
        fields.put("summary", null);

        assertThat(ArgumentForm.close(Verb.EDIT, edit(fields), ASSISTANT).changed().summary()).isEmpty();
    }

    @Test
    void an_edit_of_the_language_or_the_slug_is_an_unknown_argument() {
        assertThatThrownBy(() -> ArgumentForm.close(Verb.EDIT, edit(Map.of("language", "de")), ASSISTANT))
            .isInstanceOfSatisfying(SurfaceException.class, refused -> {
                assertThat(refused.code()).isEqualTo(RefusalCode.ARGUMENT_UNKNOWN);
                assertThat(refused.accepts()).containsExactly("fields.title", "fields.purpose", "fields.summary",
                    "fields.order");
            });
        Map<String, Object> sent = edit(Map.of("title", "t"));
        sent.put("slug", "renamed");
        assertThatThrownBy(() -> ArgumentForm.close(Verb.EDIT, sent, ASSISTANT))
            .isInstanceOfSatisfying(SurfaceException.class, refused -> {
                assertThat(refused.code()).isEqualTo(RefusalCode.ARGUMENT_UNKNOWN);
                assertThat(refused.accepts()).isEqualTo(Verb.EDIT.top());
            });
    }

    @Test
    void an_edited_field_holds_its_bound_and_is_not_blank() {
        refused(() -> ArgumentForm.close(Verb.EDIT, edit(Map.of("title", "t".repeat(201))), ASSISTANT),
            RefusalCode.ARGUMENT_INVALID, List.of("fields.title"));
        refused(() -> ArgumentForm.close(Verb.EDIT, edit(Map.of("summary", "s".repeat(1501))), ASSISTANT),
            RefusalCode.ARGUMENT_INVALID, List.of("fields.summary"));
        refused(() -> ArgumentForm.close(Verb.EDIT, edit(Map.of("purpose", " ")), ASSISTANT),
            RefusalCode.ARGUMENT_INVALID, List.of("fields.purpose"));
        assertThat(ArgumentForm.close(Verb.EDIT, edit(Map.of("summary", "s".repeat(1500))), ASSISTANT).changed()
            .summary()).map(String::length).contains(1500);
    }

    @Test
    void an_edit_without_a_conflict_token_passes_the_form_and_leaves_it_to_the_object_rule() {
        Map<String, Object> sent = edit(Map.of("title", "t"));
        sent.remove("conflict_token");

        assertThat(ArgumentForm.close(Verb.EDIT, sent, ASSISTANT).conflictToken()).isEmpty();
    }

    @Test
    void an_edit_of_a_truncated_address_is_refused_with_the_calls_carried_there() {
        Map<String, Object> sent = edit(Map.of("title", "t"));
        sent.put("address", "documents://probe-documents/default");

        assertThatThrownBy(() -> ArgumentForm.close(Verb.EDIT, sent, ASSISTANT))
            .isInstanceOfSatisfying(SurfaceException.class, refused -> {
                assertThat(refused.code()).isEqualTo(RefusalCode.ADDRESS_TRUNCATED);
                assertThat(refused.accepts()).containsExactly("documents_create", "documents_query");
            });
    }

    @Test
    void a_query_without_paging_arguments_asks_for_the_first_page_of_50_by_slug_ascending() {
        Arguments arguments = ArgumentForm.close(Verb.QUERY, query(), ASSISTANT);

        assertThat(arguments.scope()).isEqualTo("probe-documents");
        assertThat(arguments.listed().folder()).isEqualTo("default");
        assertThat(arguments.listed().page()).isEqualTo(new PageRequest(50, SortKey.SLUG, false, Optional.empty()));
    }

    @Test
    void a_query_takes_its_declared_paging_arguments() {
        PageCursor cursor = new PageCursor(UUID.fromString("00000000-0000-4000-8000-000000000001"),
            "probe-documents", "default", "document", SortKey.CREATED_AT, true, PageCursor.UNFILTERED,
            Instant.parse("2026-12-14T06:00:00.123456Z"), "default", "guide");
        Map<String, Object> sent = query();
        sent.put("page_size", 200);
        sent.put("sort", "created_at");
        sent.put("direction", "desc");
        sent.put("after", cursor.write());

        assertThat(ArgumentForm.close(Verb.QUERY, sent, ASSISTANT).listed().page())
            .isEqualTo(new PageRequest(200, SortKey.CREATED_AT, true, Optional.of(cursor)));
    }

    @Test
    void a_query_requires_its_scope_folder_and_target_and_takes_no_other_target() {
        Map<String, Object> sent = query();
        sent.remove("target");
        refused(() -> ArgumentForm.close(Verb.QUERY, sent, ASSISTANT), RefusalCode.ARGUMENT_MISSING,
            List.of("target"));
        for (String other : new String[] {"sections", "documents", "Section", "", "folder"}) {
            sent.put("target", other);
            refused(() -> ArgumentForm.close(Verb.QUERY, sent, ASSISTANT), RefusalCode.ARGUMENT_INVALID,
                List.of("target"));
        }
        sent.put("target", "section");
        assertThat(ArgumentForm.close(Verb.QUERY, sent, ASSISTANT).listed().target()).as("the target section")
            .isEqualTo(QueryModel.Target.SECTION);
        sent.put("target", "document");
        assertThat(ArgumentForm.close(Verb.QUERY, sent, ASSISTANT).listed().target())
            .isEqualTo(QueryModel.Target.DOCUMENT);
        sent.remove("folder");
        sent.remove("scope");
        sent.put("target", "document");
        refused(() -> ArgumentForm.close(Verb.QUERY, sent, ASSISTANT), RefusalCode.ARGUMENT_MISSING,
            List.of("scope", "folder"));
    }

    @Test
    void a_page_size_outside_1_to_200_or_not_a_whole_number_is_rejected_and_never_capped() {
        for (Object size : new Object[] {0, 201, -1, 2.5, "50", 10_000_000_000L}) {
            Map<String, Object> sent = query();
            sent.put("page_size", size);
            refused(() -> ArgumentForm.close(Verb.QUERY, sent, ASSISTANT), RefusalCode.PAGE_SIZE_REJECTED,
                List.of("page_size"));
        }
        Map<String, Object> sent = query();
        sent.put("page_size", 1);
        assertThat(ArgumentForm.close(Verb.QUERY, sent, ASSISTANT).listed().page().size()).isEqualTo(1);
    }

    @Test
    void a_sort_by_a_value_is_refused_naming_the_field_and_every_other_unknown_key_naming_sort() {
        Map<String, Object> sent = query();
        for (String name : List.of("amount", "tags_many", "a", "a" + "b".repeat(62))) {
            sent.put("sort", "values/" + name);
            refused(() -> ArgumentForm.close(Verb.QUERY, sent, ASSISTANT), RefusalCode.SORT_UNDECLARED,
                List.of("sort.values." + name));
        }
        for (String other : List.of("values/", "values/Amount", "values/1a", "values/a-b", "values/a/b",
            "values/" + "a".repeat(64), "values", "document/values/a", "title")) {
            sent.put("sort", other);
            refused(() -> ArgumentForm.close(Verb.QUERY, sent, ASSISTANT), RefusalCode.SORT_UNDECLARED,
                List.of("sort"));
        }
    }

    @Test
    void an_undeclared_sort_key_and_an_unknown_direction_are_refused() {
        Map<String, Object> sent = query();
        sent.put("sort", "title");
        refused(() -> ArgumentForm.close(Verb.QUERY, sent, ASSISTANT), RefusalCode.SORT_UNDECLARED,
            List.of("sort"));
        sent.put("sort", "slug");
        sent.put("direction", "up");
        refused(() -> ArgumentForm.close(Verb.QUERY, sent, ASSISTANT), RefusalCode.ARGUMENT_INVALID,
            List.of("direction"));
    }

    @Test
    void an_unreadable_cursor_is_malformed_and_named_by_its_argument_alone() {
        for (String after : new String[] {"not a cursor", "bWFya2VkN2YzYQ", ""}) {
            Map<String, Object> sent = query();
            sent.put("after", after);
            refused(() -> ArgumentForm.close(Verb.QUERY, sent, ASSISTANT), RefusalCode.CURSOR_MALFORMED,
                List.of("after"));
        }
    }

    @Test
    void a_query_without_filter_and_count_lists_without_a_filter_and_counts_nothing() {
        Arguments.Query listed = ArgumentForm.close(Verb.QUERY, query(), ASSISTANT).listed();

        assertThat(listed.filter()).isEmpty();
        assertThat(listed.count()).isFalse();
        assertThat(listed.everyFolder()).isFalse();
    }

    @Test
    void a_query_takes_a_filter_the_parser_reads_count_as_a_truth_value_and_the_folder_star() {
        Map<String, Object> sent = query();
        sent.put("folder", "*");
        sent.put("filter", "tags/any(t: t eq 'component:router') and existence eq 'trashed'");
        sent.put("count", true);

        Arguments.Query listed = ArgumentForm.close(Verb.QUERY, sent, ASSISTANT).listed();

        assertThat(listed.everyFolder()).isTrue();
        assertThat(listed.count()).isTrue();
        assertThat(listed.filter()).get().satisfies(filter -> {
            assertThat(filter.expression()).isPresent();
            assertThat(filter.refusal()).isEmpty();
        });
    }

    @Test
    void a_filter_the_parser_does_not_take_is_invalid_and_its_message_names_where_the_parser_stopped() {
        for (String text : new String[] {"slug eq 'a' and (", "slug eq 'a';drop table", "title eq", "slug eq"}) {
            Map<String, Object> sent = query();
            sent.put("filter", text);
            assertThatThrownBy(() -> ArgumentForm.close(Verb.QUERY, sent, ASSISTANT)).as(text)
                .isInstanceOfSatisfying(SurfaceException.class, refused -> {
                    assertThat(refused.code()).isEqualTo(RefusalCode.ARGUMENT_INVALID);
                    assertThat(refused.offenders()).containsExactly("filter");
                    assertThat(refused.stop()).as("the position of the stop").isPresent();
                });
        }
        Map<String, Object> sent = query();
        sent.put("filter", "slug eq 'a';drop table");
        assertThatThrownBy(() -> ArgumentForm.close(Verb.QUERY, sent, ASSISTANT))
            .isInstanceOfSatisfying(SurfaceException.class, refused ->
                assertThat(refused.stop().map(FilterPosition::character)).contains("12"));
    }

    @Test
    void a_filter_over_a_bound_is_invalid_without_a_position() {
        String twentyComparisons = String.join(" and ", java.util.Collections.nCopies(17, "version gt 1"));
        String deep = "not (".repeat(8) + "slug eq 'a'" + ")".repeat(8);
        String list = "slug in (" + String.join(",", java.util.Collections.nCopies(51, "'a'")) + ")";
        String longText = "slug eq '" + "a".repeat(2000) + "'";
        for (String text : new String[] {twentyComparisons + " and " + twentyComparisons, deep, list, longText}) {
            Map<String, Object> sent = query();
            sent.put("filter", text);
            assertThatThrownBy(() -> ArgumentForm.close(Verb.QUERY, sent, ASSISTANT)).as(text.substring(0, 20))
                .isInstanceOfSatisfying(SurfaceException.class, refused -> {
                    assertThat(refused.code()).isEqualTo(RefusalCode.ARGUMENT_INVALID);
                    assertThat(refused.offenders()).containsExactly("filter");
                    assertThat(refused.stop()).isEmpty();
                });
        }
        Map<String, Object> sent = query();
        sent.put("filter", String.join(" and ", java.util.Collections.nCopies(32, "version gt 1")));
        assertThat(ArgumentForm.close(Verb.QUERY, sent, ASSISTANT).listed().filter()).as("32 comparisons")
            .get().extracting(filter -> filter.expression().isPresent()).isEqualTo(true);
    }

    @Test
    void a_count_that_is_no_truth_value_and_a_filter_that_is_no_text_are_invalid() {
        for (Object count : new Object[] {"true", 1, "yes"}) {
            Map<String, Object> sent = query();
            sent.put("count", count);
            refused(() -> ArgumentForm.close(Verb.QUERY, sent, ASSISTANT), RefusalCode.ARGUMENT_INVALID,
                List.of("count"));
        }
        Map<String, Object> sent = query();
        sent.put("filter", Map.of("slug", "a"));
        refused(() -> ArgumentForm.close(Verb.QUERY, sent, ASSISTANT), RefusalCode.ARGUMENT_INVALID,
            List.of("filter"));
    }

    @Test
    void the_filter_is_read_against_the_model_of_its_target() {
        Map<String, Object> sent = query();
        sent.put("target", "section");
        sent.put("filter", "document/slug eq 'guide' and ordinal gt 1");
        assertThat(ArgumentForm.close(Verb.QUERY, sent, ASSISTANT).listed().filter()).as("a section")
            .get().satisfies(filter -> assertThat(filter.refusal()).isEmpty());
        sent.put("target", "document");
        assertThat(ArgumentForm.close(Verb.QUERY, sent, ASSISTANT).listed().filter()).as("a document")
            .get().satisfies(filter -> assertThat(filter.refusal()).contains(new Filter.Refusal(
                DocumentsException.Reason.PREDICATE_UNKNOWN, List.of("filter.document"))));
    }

    @Test
    void a_field_the_model_does_not_know_is_kept_for_the_resolution_and_not_refused_by_the_form() {
        Map<String, Object> sent = query();
        sent.put("filter", "author eq 'x'");

        Arguments.Query listed = ArgumentForm.close(Verb.QUERY, sent, ASSISTANT).listed();

        assertThat(listed.filter()).get().satisfies(filter -> assertThat(filter.refusal()).isPresent());
    }

    @Test
    void a_query_without_select_takes_the_standard_selection_and_reads_a_star_or_a_list_of_names() {
        assertThat(ArgumentForm.close(Verb.QUERY, query(), ASSISTANT).listed().select())
            .isEqualTo(new Choice.Standard());
        Map<String, Choice> read = new LinkedHashMap<>();
        read.put("*", new Choice.Every());
        read.put(" * ", new Choice.Every());
        read.put("title", new Choice.Named(List.of("title")));
        read.put(" title ,\tpurpose ", new Choice.Named(List.of("title", "purpose")));
        read.put("purpose,title,purpose", new Choice.Named(List.of("purpose", "title")));
        read.put("foo,_x9", new Choice.Named(List.of("foo", "_x9")));
        read.put("a" + "b".repeat(63), new Choice.Named(List.of("a" + "b".repeat(63))));
        read.put(names(64), new Choice.Named(java.util.Arrays.asList(names(64).split(","))));
        read.forEach((text, choice) -> {
            Map<String, Object> sent = query();
            sent.put("select", text);
            assertThat(ArgumentForm.close(Verb.QUERY, sent, ASSISTANT).listed().select()).as(text).isEqualTo(choice);
        });
    }

    @Test
    void a_select_outside_its_form_is_invalid_naming_select_and_repeats_nothing_of_it() {
        String sent = "sentmarker";
        for (String text : new String[] {"", " ", "\t", sent + "\u0000", sent + ",title".repeat(400), names(65),
            sent + ",," + sent, sent + ",", "," + sent, "document/" + sent, "document($select=" + sent + ")",
            "ns.*", "ns." + sent, "*," + sent, sent + ",*", "*,*", "**", "Title" + sent, "1" + sent,
            sent + "-x", "a" + "b".repeat(64), sent + " x"}) {
            Map<String, Object> arguments = query();
            arguments.put("select", text);
            assertThatThrownBy(() -> ArgumentForm.close(Verb.QUERY, arguments, ASSISTANT))
                .as(text.length() > 40 ? text.substring(0, 40) : text)
                .isInstanceOfSatisfying(SurfaceException.class, refused -> {
                    assertThat(refused.code()).isEqualTo(RefusalCode.ARGUMENT_INVALID);
                    assertThat(refused.offenders()).containsExactly("select");
                    assertThat(String.valueOf(refused.getMessage())).doesNotContain(sent);
                });
        }
        for (Object text : new Object[] {1, true, List.of("title"), Map.of("title", 1)}) {
            Map<String, Object> arguments = query();
            arguments.put("select", text);
            refused(() -> ArgumentForm.close(Verb.QUERY, arguments, ASSISTANT), RefusalCode.ARGUMENT_INVALID,
                List.of("select"));
        }
    }

    @Test
    void a_name_of_select_that_is_no_member_passes_the_form_for_the_resolution_after_the_scope() {
        Map<String, Object> sent = query();
        sent.put("select", "body,derived,totals");
        assertThat(ArgumentForm.close(Verb.QUERY, sent, ASSISTANT).listed().select())
            .isEqualTo(new Choice.Named(List.of("body", "derived", "totals")));
    }

    @Test
    void a_query_without_expand_expands_nothing_and_reads_relations_with_their_levels_selections_and_filters() {
        assertThat(ArgumentForm.close(Verb.QUERY, query(), ASSISTANT).listed().expand()).isEqualTo(Expand.NONE);
        Map<String, Expand> read = new LinkedHashMap<>();
        read.put("outgoing", new Expand(List.of(new Expand.Entry("outgoing", 2))));
        read.put(" incoming ( levels = 4 ) , outgoing(levels=1) ", new Expand(List.of(
            new Expand.Entry("incoming", 4), new Expand.Entry("outgoing", 1))));
        read.put("foo", new Expand(List.of(new Expand.Entry("foo", 2))));
        read.put("outgoing(levels=3;select=title,tags)", new Expand(List.of(new Expand.Entry("outgoing", 3,
            new Choice.Named(List.of("title", "tags"))))));
        read.put("incoming( select = * ; levels = 1 ),outgoing", new Expand(List.of(new Expand.Entry("incoming", 1,
            new Choice.Every()), new Expand.Entry("outgoing", 2))));
        read.put("outgoing(select=foo)", new Expand(List.of(new Expand.Entry("outgoing", 2,
            new Choice.Named(List.of("foo"))))));
        read.put("outgoing(levels=3;filter=tags/any(t: t eq 'component:router');select=title)", new Expand(List.of(
            new Expand.Entry("outgoing", 3, new Choice.Named(List.of("title")),
                Optional.of("tags/any(t: t eq 'component:router')")))));
        read.put("outgoing(filter=foo eq 1)", new Expand(List.of(new Expand.Entry("outgoing", 2,
            new Choice.Standard(), Optional.of("foo eq 1")))));
        read.forEach((text, expand) -> {
            Map<String, Object> sent = query();
            sent.put("expand", text);
            assertThat(ArgumentForm.close(Verb.QUERY, sent, ASSISTANT).listed().expand()).as(text).isEqualTo(expand);
        });
    }

    @Test
    void an_expand_outside_its_form_is_invalid_naming_expand_and_repeats_nothing_of_it() {
        String sent = "sentmarker";
        for (String text : new String[] {"", " ", sent + "\u0000", sent + " ".repeat(2000), sent + ",," + sent,
            sent + ",", "," + sent, "*", sent + "/" + sent, "ns." + sent, sent + "," + sent, sent + "()",
            sent + "($select=title)", sent + "($filter=x)", sent + "($levels=2)", sent + "(levels=2;levels=3)",
            sent + "(levels=0)", sent + "(levels=5)", sent + "(levels=max)", sent + "(levels=+2)",
            sent + "(levels=02)", sent + "(levels=2", "Sent" + sent, "1" + sent, sent + "-x", "a" + "b".repeat(64),
            "outgoing(select=" + sent + ",)", "outgoing(select=*," + sent + ")", "outgoing(select=" + sent + ";select="
            + sent + ")", "outgoing(select=" + sent + "/x)", "outgoing(SELECT=" + sent + ")", "outgoing(select=" + sent,
            "outgoing(select=" + sent + "))", "outgoing(select=" + sent + ")x", "outgoing(filter=)",
            "outgoing(filter= )", "outgoing(filter=title eq '" + sent + "';filter=title eq 'y')",
            "outgoing($filter=title eq '" + sent + "')", "outgoing(FILTER=title eq '" + sent + "')",
            "outgoing(filter=title eq '" + sent + ")", "outgoing(filter=contains(title,'" + sent + "')",
            "outgoing(filter=title eq '" + sent + "'))", "outgoing(filter=title eq '" + sent + "')y",
            "outgoing(filter=title eq '" + sent + "';)", "outgoing(orderby=" + sent + ")",
            IntStream.range(0, 65).mapToObj(n -> sent + n).collect(Collectors.joining(","))}) {
            Map<String, Object> arguments = query();
            arguments.put("expand", text);
            assertThatThrownBy(() -> ArgumentForm.close(Verb.QUERY, arguments, ASSISTANT))
                .as(text.length() > 40 ? text.substring(0, 40) : text)
                .isInstanceOfSatisfying(SurfaceException.class, refused -> {
                    assertThat(refused.code()).isEqualTo(RefusalCode.ARGUMENT_INVALID);
                    assertThat(refused.offenders()).containsExactly("expand");
                    assertThat(String.valueOf(refused.getMessage())).doesNotContain(sent);
                });
        }
        for (Object text : new Object[] {1, true, List.of("outgoing"), Map.of("outgoing", 1)}) {
            Map<String, Object> arguments = query();
            arguments.put("expand", text);
            refused(() -> ArgumentForm.close(Verb.QUERY, arguments, ASSISTANT), RefusalCode.ARGUMENT_INVALID,
                List.of("expand"));
        }
    }

    @Test
    void the_folder_star_is_taken_by_query_alone() {
        Map<String, Object> sent = new HashMap<>();
        sent.put("scope", "probe-documents");
        sent.put("folder", "*");
        sent.put("slug", "guide");
        sent.put("fields", Map.of("title", "t", "purpose", "p", "language", "en"));
        refused(() -> ArgumentForm.close(Verb.CREATE, sent, ASSISTANT), RefusalCode.ADDRESS_MALFORMED,
            List.of("folder"));
    }

    private static Map<String, Object> edit(Map<String, Object> fields) {
        Map<String, Object> sent = new HashMap<>();
        sent.put("address", "documents://probe-documents/default/guide");
        sent.put("conflict_token", "2026-12-14T06:00:00.123456Z");
        sent.put("fields", fields);
        sent.put("idempotency_key", "edit-1");
        return sent;
    }

    @Test
    void a_text_field_of_create_edit_write_or_derive_that_holds_u0000_anywhere_is_invalid_naming_the_field() {
        for (String text : List.of("\u0000title", "ti\u0000tle", "title\u0000")) {
            for (String field : List.of("title", "purpose")) {
                Map<String, Object> fields = new HashMap<>(Map.of("title", "The guide", "purpose", "How to begin",
                    "language", "en"));
                fields.put(field, text);
                Map<String, Object> sent = create();
                sent.put("fields", fields);
                refusedWithoutValue(() -> ArgumentForm.close(Verb.CREATE, sent, ASSISTANT), "fields." + field);
            }
            for (String field : List.of("title", "purpose", "summary")) {
                refusedWithoutValue(() -> ArgumentForm.close(Verb.EDIT, edit(Map.of(field, text)), ASSISTANT),
                    "fields." + field);
            }
            refusedWithoutValue(() -> ArgumentForm.close(Verb.WRITE, onSection(Map.of("title", text)), ASSISTANT),
                "fields.title");
            refusedWithoutValue(() -> ArgumentForm.close(Verb.DERIVE, derive(Map.of("summary", text), Map.of()),
                ASSISTANT), "fields.summary");
            refusedWithoutValue(() -> ArgumentForm.close(Verb.DERIVE, derive(Map.of("summary", "A summary."),
                Map.of("model", text)), ASSISTANT), "model");
            refusedWithoutValue(() -> ArgumentForm.close(Verb.DERIVE, derive(Map.of("summary", "A summary."),
                Map.of("node", text)), ASSISTANT), "node");
        }
    }

    @Test
    void a_language_that_holds_u0000_is_invalid_naming_the_field() {
        for (String text : List.of("\u0000en", "e\u0000n", "en\u0000")) {
            Map<String, Object> sent = create();
            sent.put("fields", Map.of("title", "The guide", "purpose", "How to begin", "language", text));
            refusedWithoutValue(() -> ArgumentForm.close(Verb.CREATE, sent, ASSISTANT), "fields.language");
        }
    }

    @Test
    void a_text_field_keeps_every_character_but_u0000() {
        String controls = "a\u0001b\u001Fc\u007Fd\tE\u00E9\uD83D\uDE00";
        Map<String, Object> sent = create();
        sent.put("fields", Map.of("title", controls, "purpose", controls, "language", "en"));
        assertThat(ArgumentForm.close(Verb.CREATE, sent, ASSISTANT).laid().title()).isEqualTo(controls);
        assertThat(ArgumentForm.close(Verb.EDIT, edit(Map.of("summary", controls)), ASSISTANT).changed().summary())
            .contains(controls);
        assertThat(ArgumentForm.close(Verb.WRITE, onSection(Map.of("title", controls)), ASSISTANT).written().title())
            .contains(controls);
        assertThat(ArgumentForm.close(Verb.DERIVE, derive(Map.of("summary", controls), Map.of("model", controls,
            "node", controls)), ASSISTANT).derived().model()).isEqualTo(controls);
    }

    @Test
    void a_limit_of_curate_outside_the_years_1_to_9999_in_utc_is_invalid_naming_the_field() {
        for (String field : List.of("valid_from", "valid_until")) {
            for (String time : List.of("-9999-01-01T00:00:00Z", "0000-12-31T23:59:59Z", "+10000-01-01T00:00:00Z")) {
                refused(() -> ArgumentForm.close(Verb.CURATE, onSection(Map.of(field, time)), ASSISTANT),
                    RefusalCode.ARGUMENT_INVALID, List.of("fields." + field));
            }
        }
    }

    @Test
    void a_limit_of_curate_at_either_end_of_the_years_1_to_9999_in_utc_is_taken() {
        for (String field : List.of("valid_from", "valid_until")) {
            for (String time : List.of("0001-01-01T00:00:00Z", "9999-12-31T23:59:59.999999Z")) {
                Optional<Instant> taken = (field.equals("valid_from")
                    ? ArgumentForm.close(Verb.CURATE, onSection(Map.of(field, time)), ASSISTANT).curated().validFrom()
                    : ArgumentForm.close(Verb.CURATE, onSection(Map.of(field, time)), ASSISTANT).curated().validUntil())
                    .flatMap(limit -> limit.at());
                assertThat(taken).as(field + " " + time).contains(Instant.parse(time));
            }
        }
    }

    /** {@code ARGUMENT_INVALID} naming {@code offender} alone, the message holding no U+0000 of the text sent. */
    private static void refusedWithoutValue(ThrowableAssert.ThrowingCallable call, String offender) {
        assertThatThrownBy(call).isInstanceOfSatisfying(SurfaceException.class, refused -> {
            assertThat(refused.code()).isEqualTo(RefusalCode.ARGUMENT_INVALID);
            assertThat(refused.offenders()).isEqualTo(List.of(offender));
            assertThat(String.valueOf(refused.getMessage())).doesNotContain("\u0000");
        });
    }

    /** The arguments of a write or a curate of the section intro with {@code fields}. */
    private static Map<String, Object> onSection(Map<String, Object> fields) {
        Map<String, Object> sent = new HashMap<>();
        sent.put("address", "documents://probe-documents/default/guide/intro");
        sent.put("fields", fields);
        return sent;
    }

    private static Map<String, Object> derive(Map<String, Object> fields, Map<String, Object> provenance) {
        Map<String, Object> sent = new HashMap<>();
        sent.put("address", "documents://probe-documents/default/guide");
        sent.put("fields", fields);
        sent.put("model", "probe-model");
        sent.put("input_version", 1);
        sent.putAll(provenance);
        return sent;
    }

    /** {@code count} distinct names in the grammar of a name, {@code n0} to {@code n<count - 1>}, comma-separated. */
    private static String names(int count) {
        return String.join(",", java.util.stream.IntStream.range(0, count).mapToObj(n -> "n" + n).toList());
    }

    private static Map<String, Object> query() {
        Map<String, Object> sent = new HashMap<>();
        sent.put("scope", "probe-documents");
        sent.put("folder", "default");
        sent.put("target", "document");
        return sent;
    }
}
