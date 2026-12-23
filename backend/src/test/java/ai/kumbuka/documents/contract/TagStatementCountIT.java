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
import ai.kumbuka.documents.contract.OutlineCalls.Surface;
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

import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The tags of a page are read with a fixed number of statements, never with
 * one per row (ADR-0054 C9), measured and not claimed: the statements the
 * service prepares for one call are counted by Hibernate's statistics, enabled
 * for the call alone, and a page of a query that selects every member
 * ({@code select=*}, so that it reads the tags) and a page of the outline are
 * read once with two tagged rows and once with ten. The count is the same; a
 * statement per row would add eight. Against the running service and
 * PostgreSQL under the real roles (C22.3).
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
class TagStatementCountIT {

    private static final String TOKEN = "counted-tag";

    @Inject
    SessionFactory factory;

    @Test
    void a_page_of_query_reads_its_tags_with_as_many_statements_for_ten_rows_as_for_two() {
        TagCalls.declared(TOKEN);
        long two = 0;
        long ten = 0;
        for (int rows : new int[] {2, 10}) {
            String scope = rows == 2 ? DatabaseResource.LOCKED : DatabaseResource.ARCHIVED;
            String scopeId = rows == 2 ? DatabaseResource.LOCKED_ID : DatabaseResource.ARCHIVED_ID;
            DatabaseResource.declare(scopeId, TOKEN, "declared");
            for (int i = 0; i < rows; i++) {
                seeded(scopeId, "counted-" + rows + "-" + i);
            }
            long statements = counted(() -> given().queryParam("target", "document").queryParam("page_size", 50)
                .queryParam("select", "*").get("/api/" + scope + "/default"));
            Response page = given().queryParam("target", "document").queryParam("page_size", 50)
                .queryParam("select", "*").get("/api/" + scope + "/default");
            assertThat(page.jsonPath().getList("objects.findAll { it.fields.tags == ['" + TOKEN + "'] }"))
                .as("every row of the page carries its tag: " + page.asString()).hasSize(rows);
            if (rows == 2) {
                two = statements;
            } else {
                ten = statements;
            }
        }
        assertThat(ten).as("the statements of a page of ten rows and of two").isEqualTo(two);
    }

    @Test
    void a_page_of_the_outline_reads_its_tags_with_as_many_statements_for_ten_rows_as_for_two() {
        TagCalls.declared(TOKEN);
        long two = 0;
        long ten = 0;
        for (int rows : new int[] {2, 10}) {
            String document = "counted-outline-" + rows;
            SectionCalls.document(document);
            for (int i = 0; i < rows; i++) {
                SectionCalls.laid(document, "part-" + i, "Part " + i, "Body.");
                TagCalls.tagged(Surface.REST, TagCalls.attach(Surface.REST, document + "/part-" + i, TOKEN),
                    List.of(TOKEN));
            }
            for (String include : List.of("outline", "fulldocument")) {
                long statements = counted(() -> given().queryParam("include", include)
                    .get(SectionCalls.FOLDER + "/" + document));
                assertThat(OutlineCalls.page(Surface.REST, document, include, Optional.empty())
                    .getList("fields.sections.tags")).as(include).hasSize(rows).allMatch(List.of(TOKEN)::equals);
                if (include.equals("outline")) {
                    if (rows == 2) {
                        two = statements;
                    } else {
                        ten = statements;
                    }
                }
            }
        }
        assertThat(ten).as("the statements of an outline of ten rows and of two").isEqualTo(two);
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

    /**
     * A live document {@code slug} in the scope {@code scopeId}, which no call
     * of the writer may lay down -- the scope is locked or retired --, with the
     * tag {@value #TOKEN} attached, laid down past every policy.
     */
    private static void seeded(String scopeId, String slug) {
        DatabaseResource.execute("INSERT INTO documents.document (id, tenant_id, scope_id, folder, slug, title, "
            + "purpose, language, existence, version, conflict_token, created_at, updated_at) VALUES "
            + "(gen_random_uuid(), '" + DatabaseResource.TENANT + "', '" + scopeId + "', 'default', '" + slug
            + "', 't', 'p', 'en', 'live', 1, now(), now(), now()) ON CONFLICT DO NOTHING",
            "INSERT INTO documents.tag_attachment (id, tenant_id, scope_id, document_id, section_id, token, "
                + "created_at) SELECT gen_random_uuid(), d.tenant_id, d.scope_id, d.id, NULL, '" + TOKEN + "', "
                + "now() FROM documents.document d WHERE d.scope_id = '" + scopeId + "' AND d.slug = '" + slug
                + "' ON CONFLICT DO NOTHING");
    }
}
