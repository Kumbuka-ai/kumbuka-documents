/*
 * Copyright (c) 2027 JBAConsult - Architekturberatung Johannes Bayer-Albert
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
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A write within the bounds of the service that names more distinct
 * addresses of its own scope than PostgreSQL binds parameters in one
 * statement, 65,535: seventy fields of type {@code ref} with {@code acyclic},
 * each of 1,000 elements, 69,931 distinct addresses, one of them a document
 * that stands and every other a path where nothing stands. The check binds
 * each set as one parameter, so the create is answered as the rules demand,
 * laid down with its 70,000 edges, on REST and on MCP, and never with
 * {@code UNEXPECTED_FAILURE}; against the real database under the runtime
 * role.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
@OidcSecurity(claims = @Claim(key = "azp", value = WithoutRealm.CONSOLE))
class ReferenceFieldManyAddressesIT {

    private static final String SCOPE = "ref-many-addresses";
    private static final int FIELDS = 70;
    private static final int ELEMENTS = 1000;

    @Test
    void a_write_of_more_distinct_addresses_than_a_statement_binds_parameters_is_answered_as_the_rules_demand() {
        StringBuilder fields = new StringBuilder("{");
        for (int field = 0; field < FIELDS; field++) {
            fields.append(field == 0 ? "" : ",").append("\"f").append(field)
                .append("\":{\"type\":\"ref\",\"many\":true,\"acyclic\":true}");
        }
        String scopeId = ReferenceCalls.ready(SCOPE, "wide", fields.append("}").toString());
        ValueCalls.created(Surface.REST, SCOPE, ReferenceCalls.PEOPLE, "target", null);
        for (Surface surface : Surface.values()) {
            String s = surface.name().toLowerCase();
            Set<String> distinct = new HashSet<>();
            StringBuilder values = new StringBuilder("{");
            for (int field = 0; field < FIELDS; field++) {
                List<String> elements = new ArrayList<>();
                elements.add(ReferenceCalls.address(SCOPE, "people/target"));
                for (int element = 1; element < ELEMENTS; element++) {
                    elements.add(ReferenceCalls.address(SCOPE, "people/none-" + s + "-" + field + "-" + element));
                }
                distinct.addAll(elements);
                values.append(field == 0 ? "" : ",").append("\"f").append(field).append("\":[\"")
                    .append(String.join("\",\"", elements)).append("\"]");
            }
            assertThat(distinct).as("more distinct addresses than a statement binds parameters")
                .hasSize(69_931).hasSizeGreaterThan(65_535);

            MoveCalls.Answer created = ValueCalls.create(surface, SCOPE, "wide", "wide-" + s, values.append("}")
                .toString());

            assertThat(created.refused()).as(surface + ": " + created.raw().substring(0, Math.min(2000,
                created.raw().length()))).isFalse();
            if (surface == Surface.REST) {
                assertThat(created.status()).isEqualTo(201);
            }
            assertThat(DatabaseResource.countPastPolicies("SELECT count(*) FROM documents.edge e JOIN "
                + "documents.document d ON d.id = e.document_id WHERE d.scope_id = '" + scopeId + "' AND d.slug = "
                + "'wide-" + s + "'")).as(surface + ": every edge laid down").isEqualTo((long) FIELDS * ELEMENTS);
        }
    }
}
