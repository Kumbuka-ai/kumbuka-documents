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

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * A page of a filtered query is read with a fixed number of statements,
 * whatever its size and the number of tags its filter names (REA-0001 S8, the
 * concept of the documents, section 6, "Reading and filtering": the filter is
 * part of the statement), measured and not claimed, as TagStatementCountIT
 * measures the tags of a page: the statements the service prepares for one
 * call are counted by Hibernate's statistics, enabled for the call alone, for
 * a filter with one and with five tag predicates, each with page_size 1 and
 * 50, with and without {@code count}. The count is the same within each; a
 * statement per row or per tag would add some. Against the running service
 * and PostgreSQL under the real roles (C22.3).
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
class QueryStatementCountIT {

    private static final String SCOPE = "query-statements";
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

    /** The statements the service prepares for one page of {@code filter} with {@code size}, which must answer 200. */
    private long counted(String filter, int size, boolean count) {
        RequestSpecification call = given().queryParam("target", "document").queryParam("filter", filter)
            .queryParam("page_size", size).queryParam("count", count);
        Statistics statistics = factory.getStatistics();
        boolean enabled = statistics.isStatisticsEnabled();
        statistics.setStatisticsEnabled(true);
        statistics.clear();
        try {
            Response answer = call.get("/api/" + SCOPE + "/*");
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
