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
import ai.kumbuka.documents.contract.QueryCalls.Way;
import ai.kumbuka.documents.platform.CallerPermissions;
import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A time of day the service stores at the millisecond is compared with a
 * literal finer than a millisecond in the order of time, never rounded:
 * against the running service and PostgreSQL under the runtime role, a stored
 * {@code 12:00:00.000} is not equal to {@code 12:00:00.000000001} nor to
 * {@code 12:00:00.0005}, is not after them and is before them, and is equal to
 * {@code 12:00:00.000}, on every way in. The expected matches are written out
 * here.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
@OidcSecurity(claims = @Claim(key = "azp", value = WithoutRealm.CONSOLE))
class QueryValueTimeIT {

    private static final String SCOPE = "query-values-time";
    private static final String FOLDER = "ledger";

    private static boolean laid;

    private static synchronized void ready() {
        if (laid) {
            return;
        }
        DatabaseResource.scope(SCOPE);
        ValueCalls.declared(SCOPE, FOLDER, "{\"clock\":{\"type\":\"time\"}}");
        ValueCalls.created(Surface.REST, SCOPE, FOLDER, "noon", "{\"clock\":\"12:00:00\"}");
        ValueCalls.created(Surface.REST, SCOPE, FOLDER, "eleven", "{\"clock\":\"11:00:00\"}");
        laid = true;
    }

    @Test
    void a_literal_finer_than_the_millisecond_orders_right_after_it_and_never_equals_it() {
        ready();
        Map<String, List<String>> expected = new LinkedHashMap<>();
        expected.put("values/clock eq 12:00:00.000000001", List.of());
        expected.put("values/clock gt 12:00:00.000000001", List.of());
        expected.put("values/clock lt 12:00:00.000000001", List.of("ledger/eleven", "ledger/noon"));
        expected.put("values/clock eq 12:00:00.0005", List.of());
        expected.put("values/clock gt 12:00:00.0005", List.of());
        expected.put("values/clock lt 12:00:00.0005", List.of("ledger/eleven", "ledger/noon"));
        expected.put("values/clock eq 12:00:00.000", List.of("ledger/noon"));
        expected.put("values/clock eq 12:00:00", List.of("ledger/noon"));
        expected.put("values/clock ge 12:00:00.000", List.of("ledger/noon"));
        expected.put("values/clock in (12:00:00.000000001, 11:00:00)", List.of("ledger/eleven"));
        expected.forEach((filter, paths) -> {
            for (Way way : Way.values()) {
                assertThat(QueryCalls.paths(QueryCalls.page(way, SCOPE, FOLDER, Map.of("filter", filter))))
                    .as(way + ": " + filter).containsExactlyElementsOf(paths);
            }
        });
    }
}
