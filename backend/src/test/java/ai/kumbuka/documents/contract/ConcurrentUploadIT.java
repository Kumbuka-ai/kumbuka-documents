/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.contract;

import ai.kumbuka.documents.DatabaseResource;
import ai.kumbuka.documents.ObjectStoreResource;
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
import java.util.function.Supplier;

import static ai.kumbuka.documents.contract.AttachmentCalls.bucket;
import static ai.kumbuka.documents.contract.AttachmentCalls.png;
import static ai.kumbuka.documents.contract.AttachmentCalls.sha256;
import static ai.kumbuka.documents.contract.AttachmentCalls.uploaded;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Two uploads of the same bytes started at the same moment into a scope whose
 * bucket does not stand yet, against SeaweedFS and PostgreSQL under the
 * runtime role (REA-0001 S11): both lay the bucket down, which is no failure
 * for the second, and one object stands -- one upload is answered {@code 201},
 * the other {@code 200} with the same object, and the metadata of the object
 * are those of the upload answered {@code 201}. Each round runs in a scope of
 * its own, the two calls released together by a barrier; which interleaving a
 * round takes is the scheduler's, and every one of them must end so.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@WithTestResource(ObjectStoreResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
class ConcurrentUploadIT {

    private static final int ROUNDS = 3;
    private static final ExecutorService CALLERS = Executors.newFixedThreadPool(2);

    @AfterAll
    static void stopTheCallers() {
        CALLERS.shutdownNow();
    }

    @Test
    void two_uploads_of_the_same_bytes_into_a_new_bucket_leave_one_object() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            String scope = "upload-race-" + round;
            String scopeId = DatabaseResource.scope(scope);
            byte[] bytes = png("race " + round);
            String key = "image/" + sha256(bytes);
            String first = "first-" + round + ".png";
            String second = "second-" + round + ".png";

            List<Response> answers = together(() -> uploaded(scope, bytes, "image/png", first),
                () -> uploaded(scope, bytes, "image/png", second));

            String described = answers.get(0).statusCode() + " " + answers.get(0).asString() + " / "
                + answers.get(1).statusCode() + " " + answers.get(1).asString();
            assertThat(answers.get(0).statusCode()).as(described).isEqualTo(200);
            assertThat(answers.get(1).statusCode()).as(described).isEqualTo(201);
            String path = answers.get(1).jsonPath().getString("path");
            assertThat(answers.get(0).jsonPath().getString("path")).as("the same object").isEqualTo(path);
            assertThat(ObjectStoreResource.keys(bucket(scopeId))).containsExactly(key);
            String laidDown = path.substring(path.lastIndexOf('/') + 1);
            assertThat(laidDown).isIn(first, second);
            assertThat(ObjectStoreResource.head(bucket(scopeId), key).orElseThrow().metadata())
                .as("the metadata of the upload answered 201").containsEntry("file-name", laidDown);
        }
    }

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
            answers.add(answer.get(60, TimeUnit.SECONDS));
        }
        answers.sort(Comparator.comparingInt(Response::statusCode));
        return answers;
    }
}
