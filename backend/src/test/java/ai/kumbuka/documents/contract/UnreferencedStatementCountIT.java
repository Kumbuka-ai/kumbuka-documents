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
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.function.Supplier;

import static ai.kumbuka.documents.contract.AttachmentCalls.bucket;
import static ai.kumbuka.documents.contract.AttachmentCalls.sha256;
import static ai.kumbuka.documents.contract.AttachmentCalls.unreferenced;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The query of the unreferenced objects reads the reference index with a
 * fixed number of statements per listing of the store, whatever the number of
 * its objects, measured and not claimed, as {@code DigestStatementCountIT}
 * measures a page of the catalogue: the statements the service prepares for
 * one call are counted by Hibernate's statistics, enabled for the call alone,
 * and a bucket of one object and a bucket of twenty, half of them named by a
 * section, are each read in one listing. The counts are the same; a statement
 * per object would add nineteen. An erasure prepares as many statements for
 * an object that sections name as for one no section names. Against the
 * running service, PostgreSQL under the real roles and SeaweedFS.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@WithTestResource(ObjectStoreResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
@OidcSecurity(claims = @Claim(key = "azp", value = WithoutRealm.CONSOLE))
class UnreferencedStatementCountIT {

    @Inject
    SessionFactory factory;

    @Test
    void a_listing_of_twenty_objects_is_matched_with_as_many_statements_as_a_listing_of_one() {
        long[] counted = new long[2];
        int[] sizes = {1, 20};
        for (int run = 0; run < 2; run++) {
            int objects = sizes[run];
            String scope = "unref-counted-" + objects;
            String scopeId = DatabaseResource.scope(scope);
            ExpandCalls.document(scope, "namer");
            StringBuilder body = new StringBuilder("Named:");
            for (int at = 0; at < objects; at++) {
                byte[] bytes = ("counted " + objects + " " + at).getBytes(StandardCharsets.US_ASCII);
                ObjectStoreResource.lay(bucket(scopeId), "file/" + sha256(bytes), bytes, "text/plain");
                if (at % 2 == 1) {
                    body.append(" ![").append(at).append("](/attachments/").append(scope).append("/file/")
                        .append(sha256(bytes)).append(')');
                }
            }
            ExpandCalls.section(scope, "namer", "intro", body.toString());
            Response page = unreferenced(scope, Map.of("page_size", 200));
            assertThat(page.jsonPath().getList("objects")).as(page.asString()).hasSize((objects + 1) / 2);
            counted[run] = counted(() -> unreferenced(scope, Map.of("page_size", 200)));
        }
        assertThat(counted[1]).as("the statements of a listing of twenty objects and of one").isEqualTo(counted[0]);
    }

    @Test
    void an_erasure_prepares_as_many_statements_for_a_named_object_as_for_one_no_section_names() {
        String scope = "erase-counted";
        String scopeId = DatabaseResource.scope(scope);
        byte[] named = "erase counted named".getBytes(StandardCharsets.US_ASCII);
        byte[] free = "erase counted free".getBytes(StandardCharsets.US_ASCII);
        ObjectStoreResource.lay(bucket(scopeId), "file/" + sha256(named), named, "text/plain");
        ObjectStoreResource.lay(bucket(scopeId), "file/" + sha256(free), free, "text/plain");
        ExpandCalls.document(scope, "namer");
        ExpandCalls.section(scope, "namer", "intro", "See ![it](/attachments/" + scope + "/file/" + sha256(named)
            + ").");

        long refused = counted(() -> AttachmentCalls.erased(scope, "file", sha256(named)), 409);
        long erased = counted(() -> AttachmentCalls.erased(scope, "file", sha256(free)), 200);

        assertThat(erased).as("the statements of an erasure and of a refused one").isEqualTo(refused);
    }

    /** The statements the service prepares for {@code call}, which must answer 200. */
    private long counted(Supplier<Response> call) {
        return counted(call, 200);
    }

    /** The statements the service prepares for {@code call}, which must answer {@code status}. */
    private long counted(Supplier<Response> call, int status) {
        Statistics statistics = factory.getStatistics();
        boolean enabled = statistics.isStatisticsEnabled();
        statistics.setStatisticsEnabled(true);
        statistics.clear();
        try {
            Response answer = call.get();
            assertThat(answer.statusCode()).as(answer.asString()).isEqualTo(status);
            long prepared = statistics.getPrepareStatementCount();
            assertThat(prepared).as("the statistics measured the call; zero would mean they did not").isPositive();
            return prepared;
        } finally {
            statistics.setStatisticsEnabled(enabled);
        }
    }
}
