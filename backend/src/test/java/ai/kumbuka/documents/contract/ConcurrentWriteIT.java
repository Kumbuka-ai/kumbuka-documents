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
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static ai.kumbuka.documents.contract.SectionCalls.count;
import static ai.kumbuka.documents.contract.SectionCalls.document;
import static ai.kumbuka.documents.contract.SectionCalls.laid;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Two writes of one section with one conflict token, started at the same
 * moment, against PostgreSQL under the runtime role (C10.2, C11.1, REA-0001
 * S6): exactly one changes the section and the other is answered
 * {@code CONFLICT_TOKEN_STALE} with the token the winner set, and the version
 * rises by one. And two writes on one free address at the same moment: one
 * lays the section down, the other finds it standing and, sent without a
 * token, is answered {@code CONFLICT_TOKEN_MISSING}; one section stands.
 * Several rounds, the two calls released together by a barrier.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
class ConcurrentWriteIT {

    private static final int ROUNDS = 8;
    private static final ExecutorService CALLERS = Executors.newFixedThreadPool(2);

    @AfterAll
    static void stopTheCallers() {
        CALLERS.shutdownNow();
    }

    @Test
    void two_writes_with_one_token_change_the_section_once() throws Exception {
        document("race-write");
        for (int round = 0; round < ROUNDS; round++) {
            String section = "intro-" + round;
            String token = laid("race-write", section, "Intro", "Body").getString("conflict_token");

            List<Response> answers = together(
                () -> SectionCalls.write("race-write", section, token, Map.of("body", "One")),
                () -> SectionCalls.write("race-write", section, token, Map.of("body", "Two")));

            String described = described(answers);
            assertThat(answers.get(0).statusCode()).as(described).isEqualTo(200);
            assertThat(answers.get(1).statusCode()).as(described).isEqualTo(412);
            assertThat(answers.get(1).jsonPath().getString("reason")).isEqualTo("CONFLICT_TOKEN_STALE");
            assertThat(answers.get(1).jsonPath().getString("data.conflict_token"))
                .as("the loser is answered with the token the winner set")
                .isEqualTo(answers.get(0).jsonPath().getString("conflict_token"));
            assertThat(count("SELECT s.version FROM section s JOIN document d ON d.id = s.document_id WHERE d.slug = "
                + "'race-write' AND s.slug = '" + section + "'")).as("one change").isEqualTo(2);
        }
    }

    @Test
    void two_writes_on_one_free_address_lay_down_one_section() throws Exception {
        document("race-free");
        for (int round = 0; round < ROUNDS; round++) {
            String section = "free-" + round;

            List<Response> answers = together(
                () -> SectionCalls.write("race-free", section, null, Map.of("title", "One", "body", "One")),
                () -> SectionCalls.write("race-free", section, null, Map.of("title", "Two", "body", "Two")));

            String described = described(answers);
            assertThat(answers.get(0).statusCode()).as(described).isEqualTo(201);
            assertThat(answers.get(1).statusCode()).as(described).isEqualTo(428);
            assertThat(answers.get(1).jsonPath().getString("reason")).isEqualTo("CONFLICT_TOKEN_MISSING");
            assertThat(count("SELECT count(*) FROM section s JOIN document d ON d.id = s.document_id WHERE d.slug = "
                + "'race-free' AND s.slug = '" + section + "'")).as("one section").isEqualTo(1);
        }
    }

    /** The answers of two calls released together, the success first. */
    private static List<Response> together(Callable<Response> one, Callable<Response> other) throws Exception {
        CyclicBarrier start = new CyclicBarrier(2);
        List<Future<Response>> running = new ArrayList<>();
        for (Callable<Response> call : List.of(one, other)) {
            running.add(CALLERS.submit(() -> {
                start.await(10, TimeUnit.SECONDS);
                return call.call();
            }));
        }
        List<Response> answers = new ArrayList<>();
        for (Future<Response> answer : running) {
            answers.add(answer.get(30, TimeUnit.SECONDS));
        }
        answers.sort(Comparator.comparingInt(Response::statusCode));
        return answers;
    }

    private static String described(List<Response> answers) {
        return answers.get(0).statusCode() + " " + answers.get(0).asString() + " / " + answers.get(1).statusCode()
            + " " + answers.get(1).asString();
    }
}
