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
import jakarta.inject.Inject;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.Test;

import java.util.function.Supplier;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * A page of the catalogue of a scope ({@code digest}, REA-0001 S8) is read
 * with a fixed number of statements, whatever the number of its documents,
 * measured and not claimed, as {@code TagStatementCountIT} measures a page of
 * a query: the statements the service prepares for one call are counted by
 * Hibernate's statistics, enabled for the call alone, and the first page of
 * a scope is read once with one tagged document and once with twenty, and a
 * page after the first once with one and once with twenty. The counts are
 * the same; a statement per document -- for its tags, its rest or anything
 * else -- would add nineteen. Against the running service and PostgreSQL
 * under the real roles (C22.3).
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
class DigestStatementCountIT {

    @Inject
    SessionFactory factory;

    @Test
    void a_page_of_the_catalogue_is_read_with_as_many_statements_for_twenty_documents_as_for_one() {
        long[] first = new long[2];
        long[] later = new long[2];
        int[] sizes = {1, 20};
        for (int run = 0; run < 2; run++) {
            int documents = sizes[run];
            String scope = "digest-counted-" + documents;
            String scopeId = DatabaseResource.scope(scope);
            seeded(scopeId, documents);
            first[run] = counted(() -> given().post("/api/" + scope + ":digest"));
            Response page = given().post("/api/" + scope + ":digest");
            assertThat(page.jsonPath().getList("documents.findAll { it.fields.tags == ['counted'] }"))
                .as("every document of the page carries its tag: " + page.asString()).hasSize(documents);
            String after = DigestCalls.cursor(DatabaseResource.TENANT, scope, "aaa");
            later[run] = counted(() -> given().contentType("application/json").body("{\"after\":\"" + after + "\"}")
                .post("/api/" + scope + ":digest"));
        }
        assertThat(first[1]).as("the statements of a first page of twenty documents and of one").isEqualTo(first[0]);
        assertThat(later[1]).as("the statements of a later page of twenty documents and of one").isEqualTo(later[0]);
        assertThat(later[0]).as("a later page reads no row of the folders").isEqualTo(first[0] - 1);
    }

    /** The statements the service prepares for {@code call}, which must answer 200. */
    private long counted(Supplier<Response> call) {
        Statistics statistics = factory.getStatistics();
        boolean enabled = statistics.isStatisticsEnabled();
        statistics.setStatisticsEnabled(true);
        statistics.clear();
        try {
            Response answer = call.get();
            assertThat(answer.statusCode()).as(answer.asString()).isEqualTo(200);
            long prepared = statistics.getPrepareStatementCount();
            assertThat(prepared).as("the statistics measured the call; zero would mean they did not").isPositive();
            return prepared;
        } finally {
            statistics.setStatisticsEnabled(enabled);
        }
    }

    /** {@code documents} live documents in the scope {@code scopeId}, each with the tag counted, past every policy. */
    private static void seeded(String scopeId, int documents) {
        DatabaseResource.execute("INSERT INTO documents.document (id, tenant_id, scope_id, folder, slug, title, "
            + "purpose, language, existence, version, conflict_token, created_at, updated_at) SELECT "
            + "gen_random_uuid(), '" + DatabaseResource.TENANT + "', '" + scopeId + "', 'default', 'counted-' || "
            + "lpad(n::text, 3, '0'), 't', 'p', 'en', 'live', 1, now(), now(), now() FROM generate_series(1, "
            + documents + ") n",
            "INSERT INTO documents.tag_attachment (id, tenant_id, scope_id, document_id, section_id, token, "
                + "created_at) SELECT gen_random_uuid(), d.tenant_id, d.scope_id, d.id, NULL, 'counted', now() "
                + "FROM documents.document d WHERE d.scope_id = '" + scopeId + "'");
    }
}
