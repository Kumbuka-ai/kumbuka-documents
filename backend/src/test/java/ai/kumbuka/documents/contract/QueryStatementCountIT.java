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
import io.restassured.specification.RequestSpecification;
import jakarta.inject.Inject;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * A page of a filtered query is read with a fixed number of statements, for
 * each target, whatever its size, the number of documents its sections belong
 * to and the number of predicates its filter names (REA-0001 S8, the concept
 * of the documents, section 6, "Reading and filtering": the filter is part of
 * the statement), measured and not claimed, as TagStatementCountIT measures
 * the tags of a page: the statements the service prepares for one call are
 * counted by Hibernate's statistics, enabled for the call alone, for a filter
 * with one and with five predicates, each with page_size 1 and 50, with and
 * without {@code count}, and for the sections of one document and of many.
 * The count is the same within each; a statement per row, per document, per
 * tag or per state of a summary would add some. And the SQL of a query of
 * sections, read as the ORM sends it ({@link StatementRecorder}), reads the
 * column of the body as no value: only its size, counted by the store.
 * Against the running service and PostgreSQL under the real roles (C22.3).
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
class QueryStatementCountIT {

    private static final String SCOPE = "query-statements";
    private static final String ONE_DOCUMENT = "query-statements-one";
    private static final String MANY_DOCUMENTS = "query-statements-many";
    private static final Pattern SIZE = Pattern.compile("octet_length\\(\\w+\\.body\\)");
    private static final Pattern BODY = Pattern.compile("\\bbody\\b");
    private static final List<String> TAGS = List.of("count:a", "count:b", "count:c", "count:d", "count:e");

    @Inject
    SessionFactory factory;

    /** The statements of a page without {@code count}, measured first. */
    private long uncounted;

    @BeforeAll
    static void layDownTheDocuments() {
        String scopeId = DatabaseResource.scope(SCOPE);
        for (int i = 0; i < 60; i++) {
            QueryCalls.seeded(scopeId, "default", String.format("counted-%02d", i), Map.of(), TAGS);
        }
        String one = DatabaseResource.scope(ONE_DOCUMENT);
        QueryCalls.seeded(one, "default", "counted", Map.of(), TAGS);
        String many = DatabaseResource.scope(MANY_DOCUMENTS);
        for (int i = 0; i < 60; i++) {
            QueryCalls.seededSection(one, "default", "counted", String.format("part-%02d", i), Map.of(), TAGS);
            QueryCalls.seeded(many, "default", String.format("counted-%02d", i), Map.of(), TAGS);
            QueryCalls.seededSection(many, "default", String.format("counted-%02d", i), "part", Map.of(), TAGS);
            QueryCalls.derived(one, "default", "counted", Optional.of(String.format("part-%02d", i)), "summary", 1);
            QueryCalls.derived(many, "default", String.format("counted-%02d", i), Optional.of("part"), "summary", 1);
        }
    }

    @Test
    void a_page_takes_as_many_statements_for_one_tag_predicate_as_for_five_and_for_1_row_as_for_50() {
        String one = "tags/any(t: t eq 'count:a')";
        List<String> five = new ArrayList<>();
        TAGS.forEach(tag -> five.add("tags/any(t: t eq '" + tag + "')"));
        for (boolean count : new boolean[] {false, true}) {
            List<Long> measured = new ArrayList<>();
            for (String filter : List.of(one, String.join(" and ", five))) {
                for (int size : new int[] {1, 50}) {
                    measured.add(counted(filter, size, count));
                }
            }
            assertThat(measured).as("count " + count + ": one and five tag predicates, page_size 1 and 50")
                .containsOnly(measured.get(0));
            if (count) {
                assertThat(measured.get(0)).as("the count is one statement more").isEqualTo(uncounted + 1);
            } else {
                uncounted = measured.get(0);
            }
        }
    }

    @Test
    void a_page_of_documents_takes_as_many_statements_with_one_predicate_as_with_five_of_every_kind() {
        String one = "derived_summary_state eq 'absent'";
        String five = "derived_summary_state eq 'absent' and tags/any(t: t eq 'count:a') and version ge 1 and "
            + "slug ne 'none' and existence eq 'live'";
        for (boolean count : new boolean[] {false, true}) {
            List<Long> measured = new ArrayList<>();
            for (String filter : List.of(one, five)) {
                for (int size : new int[] {1, 50}) {
                    measured.add(counted("document", SCOPE, filter, size, count));
                }
            }
            assertThat(measured).as("count " + count + ": one and five predicates, page_size 1 and 50")
                .containsOnly(measured.get(0));
        }
    }

    @Test
    void a_page_of_sections_takes_as_many_statements_for_one_document_as_for_many_and_for_one_predicate_as_five() {
        String one = "tags/any(t: t eq 'count:a')";
        String five = "tags/any(t: t eq 'count:a') and document/tags/any(t: t eq 'count:b') and "
            + "derived_summary_state eq 'present' and document/derived_summary_state eq 'absent' and size gt 0";
        long uncountedSections = 0;
        for (boolean count : new boolean[] {false, true}) {
            List<Long> measured = new ArrayList<>();
            for (String scope : List.of(ONE_DOCUMENT, MANY_DOCUMENTS)) {
                for (String filter : List.of(one, five)) {
                    for (int size : new int[] {1, 50}) {
                        measured.add(counted("section", scope, filter, size, count));
                    }
                }
            }
            assertThat(measured).as("count " + count + ": one document and many, one and five predicates, page_size "
                + "1 and 50").containsOnly(measured.get(0));
            if (count) {
                assertThat(measured.get(0)).as("the count is one statement more").isEqualTo(uncountedSections + 1);
            } else {
                uncountedSections = measured.get(0);
            }
        }
    }

    @Test
    void no_statement_of_a_query_of_sections_reads_the_body_as_a_value() {
        List<String> statements = StatementRecorder.during(() -> {
            for (String filter : new String[] {"size gt 0", "slug ne 'none' and document/slug ne 'none'"}) {
                for (String scope : List.of(ONE_DOCUMENT, MANY_DOCUMENTS)) {
                    Response answer = given().queryParam("target", "section").queryParam("filter", filter)
                        .queryParam("count", true).get("/api/" + scope + "/*");
                    assertThat(answer.statusCode()).as(answer.asString()).isEqualTo(200);
                    assertThat(answer.jsonPath().getList("objects")).as("a full page").hasSize(50);
                }
            }
        });
        List<String> sections = statements.stream().filter(sql -> sql.contains("section")).toList();
        assertThat(sections).as("the statements of the sections were recorded: " + statements).isNotEmpty();
        assertThat(sections).as("each names the body only to count its bytes in the store")
            .allSatisfy(sql -> assertThat(BODY.matcher(SIZE.matcher(sql).replaceAll("")).find()).as(sql).isFalse());

        List<String> read = StatementRecorder.during(() -> assertThat(given().queryParam("include", "body")
            .get("/api/" + ONE_DOCUMENT + "/default/counted/part-00").statusCode()).isEqualTo(200));
        assertThat(read).as("the recorder sees a statement that reads the body as a value, the read of a section "
            + "with its body: " + read).anyMatch(sql -> BODY.matcher(SIZE.matcher(sql).replaceAll("")).find());
    }

    /** The statements the service prepares for one page of {@code filter} with {@code size}, which must answer 200. */
    private long counted(String filter, int size, boolean count) {
        return counted("document", SCOPE, filter, size, count);
    }

    /**
     * The statements the service prepares for one page of {@code target} over
     * every folder of {@code scope}, of {@code filter} with {@code size},
     * which must answer 200 with a full page.
     */
    private long counted(String target, String scope, String filter, int size, boolean count) {
        RequestSpecification call = given().queryParam("target", target).queryParam("filter", filter)
            .queryParam("page_size", size).queryParam("count", count);
        Statistics statistics = factory.getStatistics();
        boolean enabled = statistics.isStatisticsEnabled();
        statistics.setStatisticsEnabled(true);
        statistics.clear();
        try {
            Response answer = call.get("/api/" + scope + "/*");
            assertThat(answer.statusCode()).as(answer.asString()).isEqualTo(200);
            assertThat(answer.jsonPath().getList("objects")).as("the page is full").hasSize(size);
            long prepared = statistics.getPrepareStatementCount();
            assertThat(prepared).as("the statistics measured the call; zero would mean they did not").isPositive();
            return prepared;
        } finally {
            statistics.setStatisticsEnabled(enabled);
        }
    }
}
