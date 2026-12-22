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
import java.util.function.Supplier;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The machine-maintained fields of an object are read with a fixed number of
 * statements, whatever their number, measured and not claimed: the
 * statements the service prepares for one read with {@code include=meta} are
 * counted by Hibernate's statistics, enabled for the call alone, once with one
 * field on the object and once with two, on a document and on a section. The
 * count is the same; a statement per field would add one. Against the running
 * service and PostgreSQL under the real roles (C22.3).
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
class DeriveStatementCountIT {

    @Inject
    SessionFactory factory;

    @Test
    void a_read_reads_two_machine_fields_with_as_many_statements_as_one() {
        SectionCalls.document("counted-derived");
        SectionCalls.laid("counted-derived", "intro", "Intro", "Body.");
        for (String path : List.of("counted-derived", "counted-derived/intro")) {
            String read = SectionCalls.FOLDER + "/" + path;
            DeriveCalls.derived(Surface.REST, DeriveCalls.derive(Surface.REST, path,
                DeriveCalls.fields("summary", "One field."), 1));
            long one = counted(() -> given().queryParam("include", "meta").get(read));
            assertThat(given().queryParam("include", "meta").get(read).jsonPath().getMap("fields.derived"))
                .as(path + " with one field").hasSize(1);

            DeriveCalls.derived(Surface.REST, DeriveCalls.derive(Surface.REST, path,
                DeriveCalls.fields("tag_suggestions", List.of("counted-one", "counted-two")), 1));
            long two = counted(() -> given().queryParam("include", "meta").get(read));
            assertThat(given().queryParam("include", "meta").get(read).jsonPath().getMap("fields.derived"))
                .as(path + " with two fields").hasSize(2);

            assertThat(two).as("the statements of a read of " + path + " with two fields and with one")
                .isEqualTo(one);
        }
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
}
