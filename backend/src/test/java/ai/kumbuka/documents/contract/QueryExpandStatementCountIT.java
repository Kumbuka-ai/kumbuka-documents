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
import java.util.List;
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
 * reads the column of the body as no value, and compares no address with
 * {@code LIKE}.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
class QueryExpandStatementCountIT {

    private static final String FEW = "query-expand-count-few";
    private static final String MANY = "query-expand-count-many";
    private static final String WIDE = "query-expand-count-wide";
    private static final Pattern SIZE = Pattern.compile("octet_length\\(\\w+\\.body\\)");
    private static final Pattern BODY = Pattern.compile("\\bbody\\b");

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
        for (String scope : List.of(FEW, MANY, WIDE)) {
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
        for (String slug : List.of("wide", "hot", "feed", "bare")) {
            ExpandCalls.document(WIDE, slug);
        }
        ExpandCalls.section(WIDE, "wide", "a", IntStream.range(0, 450).mapToObj(n -> String.format(
            ExpandCalls.own(WIDE) + "gone-%03d", n)).collect(Collectors.joining(" ")));
        ExpandCalls.section(WIDE, "feed", "a", IntStream.range(0, 450).mapToObj(n -> String.format(
            ExpandCalls.own(WIDE) + "hot/x%03d", n)).collect(Collectors.joining(" ")));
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
    void the_sql_of_an_expansion_reads_no_body_and_compares_no_address_with_like() {
        List<String> statements = StatementRecorder.during(() -> {
            for (String target : List.of("document", "section")) {
                Response answer = given().queryParam("target", target).queryParam("page_size", 50)
                    .queryParam("expand", "outgoing,incoming").get("/api/" + MANY + "/default");
                assertThat(answer.statusCode()).as(answer.asString()).isEqualTo(200);
            }
        });
        List<String> edges = statements.stream().filter(sql -> sql.contains("edge")).toList();
        assertThat(edges).as("the statements of the edges were recorded: " + statements).isNotEmpty();
        assertThat(statements).as("no statement reads the body as a value")
            .allSatisfy(sql -> assertThat(BODY.matcher(SIZE.matcher(sql).replaceAll("")).find()).as(sql).isFalse());
        assertThat(edges).as("no statement of the edges compares with like")
            .allSatisfy(sql -> assertThat(sql.toLowerCase()).as(sql).doesNotContain(" like "));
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
