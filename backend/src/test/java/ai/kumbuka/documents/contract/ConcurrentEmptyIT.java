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
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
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

import static ai.kumbuka.documents.contract.AdministrationCalls.empty;
import static ai.kumbuka.documents.contract.AdministrationCalls.trashed;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Two emptyings of the trash with overlapping lists in opposite orders,
 * started at the same moment, against PostgreSQL under the runtime role
 * (REA-0001 S12, C11.1): the documents are locked in one fixed order whatever
 * the order of the call, so the two never wait for each other in a circle.
 * Each round ends without a deadlock and without {@code UNEXPECTED_FAILURE}:
 * one deletes its list, the other finds a document of its list gone and is
 * answered {@code NOT_FOUND} and deletes none of its own. Several rounds, the
 * two calls released together by a barrier.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
@OidcSecurity(claims = @Claim(key = "azp", value = WithoutRealm.CONSOLE))
class ConcurrentEmptyIT {

    private static final int ROUNDS = 6;
    private static final ExecutorService CALLERS = Executors.newFixedThreadPool(2);

    @AfterAll
    static void stopTheCallers() {
        CALLERS.shutdownNow();
    }

    @Test
    void two_emptyings_of_overlapping_lists_in_opposite_orders_end_without_a_deadlock() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            String a = "race-empty-a-" + round;
            String b = "race-empty-b-" + round;
            String c = "race-empty-c-" + round;
            String d = "race-empty-d-" + round;
            for (String document : List.of(a, b, c, d)) {
                trashed(document);
            }

            List<MoveCalls.Answer> answers = together(List.of(a, b, c), List.of(d, c, b));

            String described = answers.get(0).status() + " " + answers.get(0).raw() + " / "
                + answers.get(1).status() + " " + answers.get(1).raw();
            assertThat(answers.get(0).status()).as(described).isEqualTo(200);
            assertThat(answers.get(1).status()).as(described).isEqualTo(404);
            assertThat(answers.get(1).reason()).as(described).isEqualTo("NOT_FOUND");
            List<String> deleted = answers.get(0).body().getList("addresses");
            List<String> kept = deleted.contains(MoveCalls.address(a)) ? List.of(d) : List.of(a);
            for (String document : List.of(a, b, c, d)) {
                long standing = SectionCalls.count("SELECT count(*) FROM document WHERE slug = '" + document + "'");
                assertThat(standing).as(document + " after " + described).isEqualTo(kept.contains(document) ? 1 : 0);
            }
        }
    }

    /** The answers of two emptyings, released together, the success first. */
    private static List<MoveCalls.Answer> together(List<String> one, List<String> other) throws Exception {
        CyclicBarrier start = new CyclicBarrier(2);
        List<Future<MoveCalls.Answer>> running = new ArrayList<>();
        for (List<String> list : List.of(one, other)) {
            running.add(CALLERS.submit(() -> {
                start.await(10, TimeUnit.SECONDS);
                return empty(list);
            }));
        }
        List<MoveCalls.Answer> answers = new ArrayList<>();
        for (Future<MoveCalls.Answer> answer : running) {
            answers.add(answer.get(60, TimeUnit.SECONDS));
        }
        answers.sort(Comparator.comparingInt(MoveCalls.Answer::status));
        return answers;
    }
}
