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
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Two creates started at the same moment, against PostgreSQL under the runtime
 * role (C10.4, REA-0001 S4): the loser is answered as the contract answers a
 * second call, never with a broken constraint. Two calls on one address with
 * different keys: one document, the other {@code ADDRESS_OCCUPIED} with the
 * read under {@code next}. One key with the same arguments: one document, both
 * answered with it. One key with other arguments: one document, the other
 * {@code IDEMPOTENCY_KEY_REUSED}. Each case runs several rounds, the two calls
 * released together by a barrier.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
class ConcurrentCreateIT {

    private static final int ROUNDS = 8;
    private static final String FOLDER = "/api/" + DatabaseResource.VISIBLE + "/default";
    private static final ExecutorService CALLERS = Executors.newFixedThreadPool(2);

    @AfterAll
    static void stopTheCallers() {
        CALLERS.shutdownNow();
    }

    @Test
    void two_creates_on_one_address_lay_down_one_document_and_the_other_is_occupied() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            String slug = "race-address-" + round;
            String one = "address-a-" + round;
            String other = "address-b-" + round;
            List<Response> answers = together(() -> create(slug, "First", one), () -> create(slug, "Second", other));

            assertThat(answers.get(0).statusCode()).as(describe(answers)).isEqualTo(201);
            assertThat(answers.get(1).statusCode()).as(describe(answers)).isEqualTo(409);
            assertThat(answers.get(1).jsonPath().getString("reason")).isEqualTo("ADDRESS_OCCUPIED");
            assertThat(answers.get(1).jsonPath().getList("data.next.call")).containsExactly("read");
            assertThat(documents(slug)).as("one document at the address").isEqualTo(1);
        }
    }

    @Test
    void one_key_with_the_same_arguments_lays_down_one_document_and_answers_it_twice() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            String slug = "race-repeat-" + round;
            String key = "repeat-" + round;
            List<Response> answers = together(() -> create(slug, "Same", key), () -> create(slug, "Same", key));

            assertThat(answers.get(0).statusCode()).as(describe(answers)).isEqualTo(201);
            assertThat(answers.get(1).statusCode()).as(describe(answers)).isEqualTo(201);
            assertThat(answers.get(1).jsonPath().getString("address"))
                .isEqualTo(answers.get(0).jsonPath().getString("address"));
            assertThat(answers.get(1).jsonPath().getString("conflict_token"))
                .isEqualTo(answers.get(0).jsonPath().getString("conflict_token"));
            assertThat(documents(slug)).as("one document for the two calls").isEqualTo(1);
        }
    }

    @Test
    void one_key_with_other_arguments_lays_down_one_document_and_the_other_is_reused() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            String key = "other-" + round;
            String first = "race-other-a-" + round;
            String second = "race-other-b-" + round;
            List<Response> answers = together(() -> create(first, "One", key), () -> create(second, "Two", key));

            assertThat(answers.get(0).statusCode()).as(describe(answers)).isEqualTo(201);
            assertThat(answers.get(1).statusCode()).as(describe(answers)).isEqualTo(409);
            assertThat(answers.get(1).jsonPath().getString("reason")).isEqualTo("IDEMPOTENCY_KEY_REUSED");
            assertThat(documents(first) + documents(second)).as("one document for the key").isEqualTo(1);
        }
    }

    /** The answers of the two calls, released together, the success first. */
    private static List<Response> together(Supplier<Response> one, Supplier<Response> other) throws Exception {
        CyclicBarrier start = new CyclicBarrier(2);
        List<Future<Response>> running = new ArrayList<>();
        for (Supplier<Response> call : List.of(one, other)) {
            running.add(CALLERS.submit(() -> {
                start.await(10, TimeUnit.SECONDS);
                return call.get();
            }));
        }
        List<Response> answers = new ArrayList<>();
        for (Future<Response> answer : running) {
            answers.add(answer.get(30, TimeUnit.SECONDS));
        }
        answers.sort(Comparator.comparingInt(Response::statusCode));
        return answers;
    }

    private static Response create(String slug, String title, String key) {
        RequestSpecification request = given().contentType("application/json").header("Idempotency-Key", key);
        return request.body("{\"slug\":\"" + slug + "\",\"fields\":{\"title\":\"" + title + "\",\"purpose\":\"p\","
            + "\"language\":\"en\"}}").post(FOLDER);
    }

    private static long documents(String slug) {
        return DatabaseResource.asRuntime(DatabaseResource.TENANT, DatabaseResource.WRITER,
            "SELECT count(*) FROM document WHERE slug = '" + slug + "'");
    }

    private static String describe(List<Response> answers) {
        return answers.get(0).statusCode() + " " + answers.get(0).asString() + " / " + answers.get(1).statusCode()
            + " " + answers.get(1).asString();
    }
}
