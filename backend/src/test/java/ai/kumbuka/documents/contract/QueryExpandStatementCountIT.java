/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.contract;

import ai.kumbuka.documents.DatabaseResource;
import ai.kumbuka.documents.StatementRecorder;
import ai.kumbuka.documents.WithoutRealm;
import ai.kumbuka.documents.platform.CallerPermissions;
import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import io.quarkus.test.security.TestSecurity;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * An expansion reads in bounded work (REA-0001 S8, A4), measured and not
 * claimed, against the running service and PostgreSQL under the real roles
 * (C22.3): the statements the service prepares for one call, counted by
 * Hibernate's statistics, are as many for page_size 1 as for 50 and for one
 * edge per object as for two, for each relation and for both, so none is
 * read per object or per edge; a level whose budget is spent reads the counts
 * of its edges alone, fewer statements and never more; a level without
 * objects reads nothing; and
 * for an object with 450 edges, far more than the budget of 200, the
 * statements that read edges hand the service no more than 200 rows, one
 * more per statement at most, outgoing and incoming. The SQL of an expansion
 * reads the column of the body as no value, and no statement it runs -- every
 * execution of the call beyond the executions of the same call without
 * {@code expand}, counted text by text, so that a read of the expansion whose
 * text the page reads too stays in, the reads of the objects at the other ends
 * of the edges, of the states of their summaries of both kinds and of the
 * sums of their sections among them -- compares an address with {@code LIKE};
 * that the check would see such a statement in those reads, and that the
 * former formation of the list, every text of the plain call taken out whole,
 * missed the states and the sums, is shown on statements built from the
 * recorded ones. The check finds {@code LIKE} and {@code ILIKE} in any case
 * and without blanks around them, which the former check, {@code like}
 * between two blanks, missed, shown red on planted statements; it admits the
 * one comparison with {@code LIKE} a filter forms for {@code contains},
 * {@code startswith} and {@code endswith} on a text field, shown on the
 * statements of an expansion whose relations carry such filters, and finds an
 * address compared with {@code LIKE} planted beside it. The
 * selection of a relation: as many statements for page_size 1 as for 50 for
 * each selection; the tags, the states and the sums read only where it
 * chooses them, one statement each per relation, level and kind, with the
 * figures beyond {@code select=title} held as literals of the test for one
 * relation of one level and of two, and for two relations of one level each,
 * so that a level of a relation shows as its own figure --
 * {@code select=title} measured reading none of them for either kind and
 * fewer statements than the standard selection, {@code select=*} measured at
 * most as many beyond {@code select=title} as {@code *} on a page of each kind
 * for each level of each relation. The filter of a relation: for each relation
 * and level, with the standard selection, {@code select=title} and
 * {@code select=*}, as many statements with a filter of one predicate and with
 * one of seven -- on the title, the existence, the slug, the version, the
 * tags and the state of the summary -- as without a filter, for page_size 1
 * and 50, the figure beyond the same expansion without the filter, 0, held as
 * a literal of the test for each.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
class QueryExpandStatementCountIT {

    private static final String FEW = "query-expand-count-few";
    private static final String MANY = "query-expand-count-many";
    private static final String WIDE = "query-expand-count-wide";
    private static final String BOTH = "query-expand-count-both";
    private static final Pattern DOCUMENT_AT = Pattern.compile("\\bfrom (?:documents\\.)?document \\w+ where\\b");
    private static final Pattern SIZE = Pattern.compile("octet_length\\(\\w+\\.body\\)");
    private static final Pattern BODY = Pattern.compile("\\bbody\\b");

    /** {@code LIKE} or {@code ILIKE} as a word, in any case, whatever stands around it. */
    private static final Pattern LIKE = Pattern.compile("(?i)(?<![a-z0-9_])i?like(?![a-z0-9_])");

    /**
     * The comparison of a text field of a filter, as {@code FilterClause}
     * forms it for {@code contains}, {@code startswith} and {@code endswith}.
     */
    private static final Pattern FIELD_LIKE = Pattern.compile("\\b\\w+\\.(?:title|purpose|summary|language|"
        + "language_effective|slug|folder) like \\? escape '!'");

    /** Whether the documents of the class are laid down; through the service, so once it runs. */
    private static boolean laid;

    @Inject
    SessionFactory factory;

    @BeforeEach
    void layDownTheDocuments() {
        if (laid) {
            return;
        }
        laid = true;
        for (String scope : List.of(FEW, MANY, WIDE, BOTH)) {
            DatabaseResource.scope(scope);
        }
        for (int i = 0; i < 60; i++) {
            ExpandCalls.document(FEW, slug(i));
            ExpandCalls.document(MANY, slug(i));
        }
        for (int i = 0; i < 60; i++) {
            ExpandCalls.section(FEW, slug(i), "a", ExpandCalls.own(FEW) + slug(i + 1) + "/a");
            ExpandCalls.section(MANY, slug(i), "a", ExpandCalls.own(MANY) + slug(i + 1) + "/a "
                + ExpandCalls.own(MANY) + slug(i + 2) + "/a");
        }
        for (int i = 0; i < 60; i++) {
            ExpandCalls.document(BOTH, slug(i));
        }
        for (int i = 0; i < 60; i++) {
            ExpandCalls.section(BOTH, slug(i), "a", ExpandCalls.own(BOTH) + slug(i + 1) + " "
                + ExpandCalls.own(BOTH) + slug(i + 1) + "/a");
        }
        for (String slug : List.of("wide", "hot", "feed", "bare")) {
            ExpandCalls.document(WIDE, slug);
        }
        ExpandCalls.section(WIDE, "wide", "a", IntStream.range(0, 450).mapToObj(n -> String.format("%sgone-%03d",
            ExpandCalls.own(WIDE), n)).collect(Collectors.joining(" ")));
        ExpandCalls.section(WIDE, "feed", "a", IntStream.range(0, 450).mapToObj(n -> String.format("%shot/x%03d",
            ExpandCalls.own(WIDE), n)).collect(Collectors.joining(" ")));
    }

    @Test
    void an_expansion_takes_as_many_statements_for_page_size_1_as_for_50_and_for_one_edge_as_for_two() {
        for (String expand : List.of("outgoing", "incoming", "outgoing(levels=1),incoming(levels=1)")) {
            List<Long> measured = new ArrayList<>();
            for (String scope : List.of(FEW, MANY)) {
                for (int size : new int[] {1, 50}) {
                    measured.add(prepared(scope, "slug ge 's05'", size, expand));
                }
            }
            assertThat(measured).as(expand + ": one edge per object and two, page_size 1 and 50")
                .containsOnly(measured.get(0));
            long plain = prepared(FEW, "slug ge 's05'", 1, "");
            assertThat(measured.get(0)).as(expand + ": beyond the page, a bounded number of statements per relation "
                + "and level").isGreaterThan(plain).isLessThanOrEqualTo(plain + 32L * expand.split(",").length);
        }
    }

    @Test
    void a_level_whose_budget_is_spent_reads_the_counts_of_its_edges_alone() {
        long few = prepared(FEW, "slug ge 's05'", 50, "outgoing,incoming");
        long spent = prepared(MANY, "slug ge 's05'", 50, "outgoing,incoming");
        assertThat(spent).as("two edges per object spend the budget on the first level; the second reads fewer "
            + "statements, never more").isLessThan(few);
        assertThat(few).as("one edge per object leaves budget for every level")
            .isEqualTo(prepared(FEW, "slug ge 's05'", 1, "outgoing,incoming"));
        List<String> statements = StatementRecorder.during(() -> assertThat(given().queryParam("target", "document")
            .queryParam("filter", "slug ge 's05'").queryParam("page_size", 50).queryParam("expand",
                "outgoing,incoming").get("/api/" + MANY + "/default").statusCode()).isEqualTo(200));
        assertThat(statements.stream().filter(sql -> sql.contains("count(distinct")).count())
            .as("every level of both relations counts its edges: " + statements).isEqualTo(4L);
        assertThat(statements.stream().filter(sql -> sql.contains("min(e1_0.state)")).count())
            .as("the first level of each relation reads its edges, the second, whose budget is spent, none")
            .isEqualTo(2L);
        assertThat(statements.stream().filter(sql -> sql.contains("octet_length(s1_0.body),s1_0.language_effective"))
            .count()).as("and the second reads no object at the end of an edge: the sections of the first level "
                + "alone, one statement per relation").isEqualTo(2L);
    }

    @Test
    void a_level_without_objects_reads_nothing() {
        long one = prepared(WIDE, "slug eq 'bare'", 1, "outgoing(levels=1)");
        assertThat(prepared(WIDE, "slug eq 'bare'", 1, "outgoing(levels=4)"))
            .as("a document without edges: levels 2 to 4 have no objects and read nothing").isEqualTo(one);
        assertThat(prepared(WIDE, "slug eq 'none'", 1, "outgoing(levels=4),incoming(levels=4)"))
            .as("an empty page reads nothing for its expansion").isEqualTo(prepared(WIDE, "slug eq 'none'", 1, ""));
    }

    @Test
    void an_object_with_450_edges_hands_the_service_no_more_edge_rows_than_the_budget() {
        for (String[] call : new String[][] {{"wide", "outgoing(levels=1)", "outgoing"},
            {"hot", "incoming(levels=1)", "incoming"}}) {
            Statistics statistics = factory.getStatistics();
            boolean enabled = statistics.isStatisticsEnabled();
            statistics.setStatisticsEnabled(true);
            statistics.clear();
            try {
                Response answer = given().queryParam("target", "document").queryParam("filter", "slug eq '"
                    + call[0] + "'").queryParam("expand", call[1]).get("/api/" + WIDE + "/default");
                assertThat(answer.statusCode()).as(answer.asString()).isEqualTo(200);
                assertThat(answer.jsonPath().getList("objects[0].expanded." + call[2] + ".edges")).hasSize(200);
                assertThat(answer.jsonPath().getLong("objects[0].expanded." + call[2] + ".remaining"))
                    .isEqualTo(250L);
                List<String> reads = Arrays.stream(statistics.getQueries()).filter(hql -> hql.contains("min(e.state)"))
                    .toList();
                assertThat(reads).as(call[0] + ": the statement that reads the edges ran").isNotEmpty();
                long rows = reads.stream().mapToLong(hql -> statistics.getQueryStatistics(hql).getExecutionRowCount())
                    .sum();
                assertThat(rows).as(call[0] + ": edge rows handed to the service, at most the budget and one more per "
                    + "statement").isLessThanOrEqualTo(200L + reads.size());
            } finally {
                statistics.setStatisticsEnabled(enabled);
            }
        }
    }

    @Test
    void the_sql_of_an_expansion_reads_no_body_and_no_statement_it_runs_compares_with_like() {
        List<String> expansion = expansionStatements("outgoing,incoming");
        assertThat(expansion.stream().filter(sql -> sql.contains("edge")).toList())
            .as("the statements of the edges were recorded: " + expansion).isNotEmpty();
        assertThat(documentsAt(expansion)).as("the read of the documents at the other ends was recorded: "
            + expansion).isNotEmpty();
        assertThat(sectionsAt(expansion)).as("the read of the sections at the other ends was recorded: "
            + expansion).isNotEmpty();
        List<String> statements = StatementRecorder.during(() -> calls("outgoing,incoming"));
        assertThat(statements).as("no statement of the call reads the body as a value")
            .allSatisfy(sql -> assertThat(BODY.matcher(SIZE.matcher(sql).replaceAll("")).find()).as(sql).isFalse());
        assertThat(likeComparisons(expansion)).as("no statement of the expansion compares with like").isEmpty();
        List<String> chosen = expansionStatements("outgoing(select=*),incoming(select=*)");
        assertThat(chosen.stream().filter(sql -> sql.contains("tag_attachment")).toList())
            .as("with select=* the tags of the objects are read too: " + chosen).isNotEmpty();
        assertThat(likeComparisons(chosen)).as("and no statement of that expansion compares with like").isEmpty();
        List<String> title = expansionStatements("outgoing(select=title),incoming(select=title)");
        assertThat(documentsAt(title)).as("select=title still reads the documents at the other ends: " + title)
            .isNotEmpty();
        assertThat(sectionsAt(title)).as("and the sections: " + title).isNotEmpty();
        assertThat(title).as("but neither the tags, nor the states of the summaries, nor the sums of either kind")
            .noneMatch(sql -> sql.contains("tag_attachment") || sql.contains("machine_field")
                || sql.toLowerCase().contains("sum("));
    }

    @Test
    void every_execution_beyond_the_plain_call_counts_the_states_and_the_sums_whose_text_the_page_reads_too() {
        List<String> plain = StatementRecorder.during(() -> single(""));
        List<String> expanded = StatementRecorder.during(() -> single("outgoing(levels=1;select=*)"));
        List<String> expansion = beyond(expanded, plain);
        List<String> former = expanded.stream().filter(sql -> !plain.contains(sql)).toList();
        Map<String, List<String>> reads = new LinkedHashMap<>();
        reads.put("the states of the documents", documentStates(expansion));
        reads.put("the states of the sections", sectionStates(expansion));
        reads.put("the sums of the sections of the documents", sums(expansion));
        assertThat(likeComparisons(expansion)).as("no statement of the expansion compares with like: " + expansion)
            .isEmpty();
        reads.forEach((name, read) -> {
            assertThat(read).as(name + " stand in the list of the expansion: " + expansion).isNotEmpty();
            assertThat(plain).as(name + ": the page reads the same text, " + plain).contains(read.get(0));
            assertThat(former).as("RED STATE: the former formation of the list, every text of the plain call taken "
                + "out whole, leaves out " + name).doesNotContain(read.get(0));
            String planted = read.get(0) + " and 1 = 1 and 'x' like ?";
            List<String> changed = new ArrayList<>(expanded);
            changed.set(changed.lastIndexOf(read.get(0)), planted);
            assertThat(likeComparisons(beyond(changed, plain))).as("RED STATE: the check finds the like planted in "
                + name).containsExactly(planted);
        });
    }

    @Test
    void the_check_for_like_sees_a_like_in_the_reads_of_the_objects_at_the_other_ends() {
        List<String> expansion = expansionStatements("outgoing,incoming");
        for (List<String> read : List.of(documentsAt(expansion), sectionsAt(expansion))) {
            assertThat(read).as("the read was recorded: " + expansion).isNotEmpty();
            String planted = read.get(0) + " and d1_0.slug like ?";
            List<String> changed = new ArrayList<>(expansion);
            changed.set(changed.indexOf(read.get(0)), planted);
            assertThat(planted).as("RED STATE: the former check, the statements that name edge alone, does not "
                + "see this read").doesNotContain("edge");
            assertThat(documentsAt(changed).contains(planted) || sectionsAt(changed).contains(planted))
                .as("the statement built from the read is still recognised as that read").isTrue();
            assertThat(likeComparisons(changed)).as("RED STATE: the check finds the like planted in the read")
                .containsExactly(planted);
        }
    }

    @Test
    void a_selection_of_a_relation_takes_as_many_statements_for_page_size_1_as_for_50_and_reads_what_it_chooses() {
        Map<String, Map<String, Long>> extra = new LinkedHashMap<>();
        extra.put(FEW + " outgoing(levels=1)", Map.of("", 1L, "title", 0L, "*", 2L, "purpose", 0L, "tags", 1L));
        extra.put(FEW + " outgoing", Map.of("", 2L, "title", 0L, "*", 4L, "purpose", 0L, "tags", 2L));
        extra.put(FEW + " outgoing(levels=1),incoming(levels=1)", Map.of("", 2L, "title", 0L, "*", 4L,
            "purpose", 0L, "tags", 2L));
        extra.put(BOTH + " outgoing(levels=1)", Map.of("", 3L, "title", 0L, "*", 5L, "purpose", 0L, "tags", 2L));
        extra.put(BOTH + " incoming(levels=1)", Map.of("", 1L, "title", 0L, "*", 2L, "purpose", 0L, "tags", 1L));
        extra.put(BOTH + " outgoing", Map.of("", 6L, "title", 0L, "*", 10L, "purpose", 0L, "tags", 4L));
        extra.put(BOTH + " outgoing(levels=1),incoming(levels=1)", Map.of("", 4L, "title", 0L, "*", 7L,
            "purpose", 0L, "tags", 3L));
        Map<String, Long> page = new LinkedHashMap<>();
        for (String target : List.of("document", "section")) {
            for (String select : List.of("title", "*")) {
                page.put(target + " " + select, preparedPage(BOTH, target, select));
            }
        }
        long pageEvery = page.get("document *") - page.get("document title") + page.get("section *")
            - page.get("section title");
        assertThat(pageEvery).as("* on a page of documents and on a page of sections, beyond select=title")
            .isEqualTo(5L);
        extra.forEach((call, figures) -> {
            String scope = call.substring(0, call.indexOf(' '));
            String relations = call.substring(call.indexOf(' ') + 1);
            Map<String, Long> counted = new LinkedHashMap<>();
            for (String select : List.of("title", "", "*", "purpose", "tags")) {
                String expand = selected(relations, select);
                List<Long> measured = new ArrayList<>();
                for (int size : new int[] {1, 50}) {
                    measured.add(prepared(scope, "slug ge 's05'", size, expand));
                }
                assertThat(measured).as(scope + " " + expand + ": page_size 1 and 50").containsOnly(measured.get(0));
                counted.put(select, measured.get(0));
                assertThat(measured.get(0) - counted.get("title")).as(scope + " " + expand + ": the tags, the states "
                    + "and the sums the selection chooses, one statement each per relation, level and kind, beyond "
                    + "select=title").isEqualTo(figures.get(select));
            }
            assertThat(counted.get("title")).as(call + ": select=title measured fewer than the standard selection")
                .isLessThan(counted.get(""));
            assertThat(counted.get("*") - counted.get("title")).as(call + ": select=* measured at most as many "
                + "beyond select=title as * on a page of each kind, for each level of each relation the call reads")
                .isLessThanOrEqualTo(levels(relations) * pageEvery);
        });
    }

    @Test
    void a_filter_of_a_relation_takes_as_many_statements_as_none_for_page_size_1_and_50_and_any_number_of_predicates() {
        String one = "startswith(title,'Title of ')";
        String many = "startswith(title,'Title of ') and title ne 'x' and existence eq 'live' and not (slug eq 'zz') "
            + "and version ge 1 and not tags/any(t: t eq 'none') and derived_summary_state ne 'stale'";
        Map<String, Long> beyond = new LinkedHashMap<>();
        for (String scope : List.of(FEW, BOTH)) {
            for (String relations : List.of("outgoing(levels=1)", "outgoing", "incoming(levels=1)",
                    "outgoing(levels=1),incoming(levels=1)")) {
                for (String select : List.of("", "title", "*")) {
                    beyond.put(scope + " " + relations + " select=" + select, 0L);
                }
            }
        }
        beyond.forEach((call, figure) -> {
            String[] parts = call.split(" ");
            String select = parts[2].substring("select=".length());
            String plain = optioned(parts[1], select.isEmpty() ? "" : "select=" + select);
            for (int size : new int[] {1, 50}) {
                long without = prepared(parts[0], "slug ge 's05'", size, plain);
                for (String filter : List.of(one, many)) {
                    String expand = optioned(plain, "filter=" + filter);
                    assertThat(prepared(parts[0], "slug ge 's05'", size, expand) - without).as(call + ", page_size "
                        + size + ", " + expand + ": the statements beyond the same expansion without the filter, a "
                        + "figure of the test").isEqualTo(figure);
                }
            }
        });
    }

    @Test
    void the_check_for_like_finds_ilike_and_like_without_blanks_and_admits_the_like_of_a_text_field_of_a_filter() {
        List<String> filtered = expansionStatements("outgoing(filter=contains(title,'Title')),incoming(filter="
            + "startswith(title,'Title') or endswith(slug,'a'))");
        assertThat(filtered.stream().filter(sql -> LIKE.matcher(sql).find()).toList()).as("the filter of a relation "
            + "compares its text fields with like: " + filtered).isNotEmpty();
        assertThat(formerLikeComparisons(filtered)).as("the former check reads that like as a defect").isNotEmpty();
        assertThat(likeComparisons(filtered)).as("the check admits the like of a text field of a filter, and no "
            + "statement of the filtered expansion compares an address with like").isEmpty();
        String filteredEdges = filtered.stream().filter(sql -> sql.contains("count(distinct")).findFirst()
            .orElseThrow();
        String plainEdges = expansionStatements("outgoing,incoming").stream().filter(sql -> sql.contains(
            "count(distinct")).findFirst().orElseThrow();
        for (String base : List.of(filteredEdges, plainEdges)) {
            for (String planted : List.of(base + " and e1_0.target_address ilike ?",
                    base + " and (e1_0.target_address)like(?)", base + " and (d1_0.folder||'/'||d1_0.slug) LIKE ?",
                    base + " and e1_0.target_address like ? escape '!'", base + " and d1_0.slug like ?",
                    base + " and r1_0.former_address like ? escape '!'")) {
                assertThat(likeComparisons(List.of(planted))).as("RED STATE: the check finds the like planted on an "
                    + "address: " + planted).containsExactly(planted);
            }
        }
        assertThat(formerLikeComparisons(List.of(plainEdges + " and e1_0.target_address ilike ?",
            plainEdges + " and (e1_0.target_address)like(?)"))).as("RED STATE: the former check misses ilike and a "
            + "like without blanks around it").isEmpty();
    }

    /** The levels of every relation of {@code relations} together, 2 where an entry names none. */
    private static int levels(String relations) {
        return Arrays.stream(relations.split(",")).mapToInt(entry -> entry.contains("levels=")
            ? Integer.parseInt(entry.substring(entry.indexOf("levels=") + 7, entry.indexOf("levels=") + 8)) : 2)
            .sum();
    }

    /**
     * The statements of the expansion of a query of each target of the folder
     * default of {@value #BOTH}, of 50, with {@code expand}: of every text the
     * call runs, each occurrence beyond the plain call
     * ({@link #beyond}), the same query without {@code expand}.
     */
    private static List<String> expansionStatements(String expand) {
        List<String> plain = StatementRecorder.during(() -> calls(""));
        List<String> expanded = StatementRecorder.during(() -> calls(expand));
        return beyond(expanded, plain);
    }

    /**
     * Of {@code expanded}, in its order, every execution of a text beyond as
     * many as {@code plain} runs of that text: a read whose text the plain
     * call runs too stays in for each further time the call runs it.
     */
    private static List<String> beyond(List<String> expanded, List<String> plain) {
        Map<String, Integer> left = new HashMap<>();
        plain.forEach(sql -> left.merge(sql, 1, Integer::sum));
        List<String> statements = new ArrayList<>();
        for (String sql : expanded) {
            int runs = left.getOrDefault(sql, 0);
            if (runs > 0) {
                left.put(sql, runs - 1);
            } else {
                statements.add(sql);
            }
        }
        return statements;
    }

    /**
     * A query of one document of the folder default of {@value #BOTH} and one
     * of the section of one document, each a page of 1 with the standard
     * selection, with {@code expand} where it is not empty: the page reads
     * the states of its object and, for the document, its sums, each for one
     * object, as the expansion reads them for the one object of each kind a
     * level shows.
     */
    private static void single(String expand) {
        for (String[] page : new String[][] {{"document", "slug eq 's05'"},
            {"section", "document/slug eq 's05' and slug eq 'a'"}}) {
            var call = given().queryParam("target", page[0]).queryParam("filter", page[1]).queryParam("page_size", 1);
            if (!expand.isEmpty()) {
                call.queryParam("expand", expand);
            }
            Response answer = call.get("/api/" + BOTH + "/default");
            assertThat(answer.statusCode()).as(answer.asString()).isEqualTo(200);
        }
    }

    /** The reads of the states of the summaries of documents among {@code statements}. */
    private static List<String> documentStates(List<String> statements) {
        return statements.stream().filter(sql -> sql.contains("machine_field") && sql.contains("document_id")
            && !sql.contains("section_id")).toList();
    }

    /** The reads of the states of the summaries of sections among {@code statements}. */
    private static List<String> sectionStates(List<String> statements) {
        return statements.stream().filter(sql -> sql.contains("machine_field") && sql.contains("section_id")
            && !sql.contains("document_id")).toList();
    }

    /** The reads of the sums of the sections of documents among {@code statements}. */
    private static List<String> sums(List<String> statements) {
        return statements.stream().filter(sql -> sql.toLowerCase().contains("sum(")).toList();
    }

    private static void calls(String expand) {
        for (String target : List.of("document", "section")) {
            var call = given().queryParam("target", target).queryParam("page_size", 50);
            if (!expand.isEmpty()) {
                call.queryParam("expand", expand);
            }
            Response answer = call.get("/api/" + BOTH + "/default");
            assertThat(answer.statusCode()).as(answer.asString()).isEqualTo(200);
        }
    }

    /** The statements among {@code statements} that read documents by their paths, DocumentRepository.at. */
    private static List<String> documentsAt(List<String> statements) {
        return statements.stream().filter(sql -> DOCUMENT_AT.matcher(sql).find() && paths(sql)).toList();
    }

    /** The statements among {@code statements} that read sections by their paths, SectionRepository.at. */
    private static List<String> sectionsAt(List<String> statements) {
        return statements.stream().filter(sql -> sql.contains("octet_length(") && paths(sql)).toList();
    }

    /** Whether {@code sql} joins the parts of a path, as the reads by paths compare them. */
    private static boolean paths(String sql) {
        return sql.contains("||") || sql.toLowerCase().contains("concat(");
    }

    /**
     * The statements among {@code statements} that compare with {@code LIKE}
     * or {@code ILIKE} anything but a text field of a filter: every
     * occurrence of either word, in any case and whatever stands around it,
     * that is not the comparison {@code FilterClause} forms for
     * {@code contains}, {@code startswith} and {@code endswith} -- a single
     * column of a text field of an object, {@code like}, a bound parameter and
     * the escape character of the service. {@code slug} and {@code folder}
     * are text fields a filter may name, so their column in exactly that form
     * is admitted; the target of an edge, a former or current address, a
     * concatenation of parts of a path, and any column compared with
     * {@code LIKE} without that escape, {@code slug} among them, are not.
     */
    private static List<String> likeComparisons(List<String> statements) {
        return statements.stream().filter(sql -> LIKE.matcher(FIELD_LIKE.matcher(sql).replaceAll(" ")).find())
            .toList();
    }

    /** The check this test held before: {@code like} between two blanks, in any case. */
    private static List<String> formerLikeComparisons(List<String> statements) {
        return statements.stream().filter(sql -> sql.toLowerCase().contains(" like ")).toList();
    }

    /** {@code relations} with {@code select=<select>} added to each entry; unchanged where it is empty. */
    private static String selected(String relations, String select) {
        return optioned(relations, select.isEmpty() ? "" : "select=" + select);
    }

    /**
     * {@code relations}, entries without a bracket inside, with {@code option}
     * added to each entry; unchanged where it is empty.
     */
    private static String optioned(String relations, String option) {
        if (option.isEmpty()) {
            return relations;
        }
        return String.join(",", Arrays.stream(relations.split(",")).map(entry -> entry.endsWith(")")
            ? entry.substring(0, entry.length() - 1) + ";" + option + ")" : entry + "(" + option + ")").toList());
    }

    /**
     * The statements the service prepares for one page of 50 of {@code target}
     * of the folder default of {@code scope} with {@code select}, without
     * {@code expand}.
     */
    private long preparedPage(String scope, String target, String select) {
        Statistics statistics = factory.getStatistics();
        boolean enabled = statistics.isStatisticsEnabled();
        statistics.setStatisticsEnabled(true);
        statistics.clear();
        try {
            Response answer = given().queryParam("target", target).queryParam("select", select)
                .queryParam("page_size", 50).get("/api/" + scope + "/default");
            assertThat(answer.statusCode()).as(answer.asString()).isEqualTo(200);
            long prepared = statistics.getPrepareStatementCount();
            assertThat(prepared).as("the statistics measured the call").isPositive();
            return prepared;
        } finally {
            statistics.setStatisticsEnabled(enabled);
        }
    }

    /**
     * The statements the service prepares for one page of documents of the
     * folder default of {@code scope} that {@code filter} takes, of
     * {@code size}, with {@code expand} where it is not empty.
     */
    private long prepared(String scope, String filter, int size, String expand) {
        var call = given().queryParam("target", "document").queryParam("filter", filter)
            .queryParam("page_size", size);
        if (!expand.isEmpty()) {
            call.queryParam("expand", expand);
        }
        Statistics statistics = factory.getStatistics();
        boolean enabled = statistics.isStatisticsEnabled();
        statistics.setStatisticsEnabled(true);
        statistics.clear();
        try {
            Response answer = call.get("/api/" + scope + "/default");
            assertThat(answer.statusCode()).as(answer.asString()).isEqualTo(200);
            long prepared = statistics.getPrepareStatementCount();
            assertThat(prepared).as("the statistics measured the call; zero would mean they did not").isPositive();
            return prepared;
        } finally {
            statistics.setStatisticsEnabled(enabled);
        }
    }

    private static String slug(int i) {
        return String.format("s%02d", i);
    }
}
