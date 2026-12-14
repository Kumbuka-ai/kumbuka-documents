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
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Two edits of one document with one conflict token, started at the same
 * moment, against PostgreSQL under the runtime role (C10.2, C11.1): exactly
 * one changes the document and the other is answered
 * {@code CONFLICT_TOKEN_STALE} with what then holds, and the version rises by
 * one. Several rounds, the two calls released together by a barrier.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
class ConcurrentEditIT {

    private static final int ROUNDS = 8;
    private static final String FOLDER = "/api/" + DatabaseResource.VISIBLE + "/default";
    private static final ExecutorService CALLERS = Executors.newFixedThreadPool(2);

    @AfterAll
    static void stopTheCallers() {
        CALLERS.shutdownNow();
    }

    @Test
    void two_edits_with_one_token_change_the_document_once() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            String slug = "race-edit-" + round;
            Response created = given().contentType("application/json").body("{\"slug\":\"" + slug + "\",\"fields\":"
                + "{\"title\":\"t\",\"purpose\":\"p\",\"language\":\"en\"}}").post(FOLDER);
            assertThat(created.statusCode()).as(created.asString()).isEqualTo(201);
            String token = created.jsonPath().getString("conflict_token");

            List<Response> answers = together(slug, token, "One", "Two");

            String described = answers.get(0).statusCode() + " " + answers.get(0).asString() + " / "
                + answers.get(1).statusCode() + " " + answers.get(1).asString();
            assertThat(answers.get(0).statusCode()).as(described).isEqualTo(200);
            assertThat(answers.get(1).statusCode()).as(described).isEqualTo(412);
            assertThat(answers.get(1).jsonPath().getString("reason")).isEqualTo("CONFLICT_TOKEN_STALE");
            assertThat(answers.get(1).jsonPath().getString("data.conflict_token"))
                .as("the loser is answered with the token the winner set")
                .isEqualTo(answers.get(0).jsonPath().getString("conflict_token"));
            assertThat(DatabaseResource.asRuntime(DatabaseResource.TENANT, DatabaseResource.WRITER,
                "SELECT version FROM document WHERE slug = '" + slug + "'")).as("one change").isEqualTo(2);
        }
    }

    /** The answers of two edits with one token, released together, the success first. */
    private static List<Response> together(String slug, String token, String one, String other) throws Exception {
        CyclicBarrier start = new CyclicBarrier(2);
        List<Future<Response>> running = new ArrayList<>();
        for (String title : List.of(one, other)) {
            running.add(CALLERS.submit(() -> {
                start.await(10, TimeUnit.SECONDS);
                return given().contentType("application/json").header("If-Match", "\"" + token + "\"")
                    .body("{\"fields\":{\"title\":\"" + title + "\"}}").patch(FOLDER + "/" + slug);
            }));
        }
        List<Response> answers = new ArrayList<>();
        for (Future<Response> answer : running) {
            answers.add(answer.get(30, TimeUnit.SECONDS));
        }
        answers.sort(Comparator.comparingInt(Response::statusCode));
        return answers;
    }
}
