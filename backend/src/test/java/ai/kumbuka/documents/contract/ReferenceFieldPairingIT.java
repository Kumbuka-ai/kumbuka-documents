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
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import io.restassured.path.json.JsonPath;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static ai.kumbuka.documents.contract.ReferenceCalls.PEOPLE;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The inverse of a paired reference field, against the real database under
 * the runtime role, on REST and on MCP (the acceptance of the pairing in the
 * order): a document A that sets a paired field to a document B changes no
 * row of B -- its version, its {@code updated_at} and its conflict token,
 * measured before and after, stay, and no member arises under its
 * {@code values} --; {@code include=refs} on B shows the incoming line from A
 * with {@code field} and {@code inverse}, the outgoing line on A carries
 * {@code field} alone; and {@code expand=incoming} on a query that holds B
 * shows the same edge. The names, lines and states are the order's literals.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
@OidcSecurity(claims = @Claim(key = "azp", value = WithoutRealm.CONSOLE))
class ReferenceFieldPairingIT {

    private static final String SCOPE = "ref-pairing";
    private static final String FIELDS = "{\"owner\":{\"type\":\"ref\",\"target\":[\"people\"],\"inverse\":"
        + "\"owned\"}}";

    @Test
    void a_paired_reference_moves_nothing_at_its_target_and_its_inverse_is_read_there() {
        ReferenceCalls.ready(SCOPE, "reports", FIELDS);
        for (Surface surface : Surface.values()) {
            String slug = "ada-" + surface.name().toLowerCase();
            String b = ReferenceCalls.address(SCOPE, "people/" + slug);
            String a = ReferenceCalls.address(SCOPE, "reports/q-" + surface.name().toLowerCase());
            ValueCalls.created(surface, SCOPE, PEOPLE, slug, null);
            JsonPath before = ValueCalls.read(surface, SCOPE, PEOPLE, slug).body();

            ValueCalls.created(surface, SCOPE, "reports", "q-" + surface.name().toLowerCase(), "{\"owner\":\"" + b
                + "\"}");

            JsonPath after = ValueCalls.read(surface, SCOPE, PEOPLE, slug).body();
            assertThat(after.getLong("fields.version")).as(surface + ": the version of B").isEqualTo(
                before.getLong("fields.version"));
            assertThat(after.getString("fields.updated_at")).as(surface + ": updated_at of B")
                .isEqualTo(before.getString("fields.updated_at"));
            assertThat(after.getString("conflict_token")).as(surface + ": the conflict token of B")
                .isEqualTo(before.getString("conflict_token"));
            assertThat(after.getMap("fields.values")).as(surface + ": no member of the inverse under values")
                .isEmpty();

            assertThat(ReferenceCalls.walk(surface, SCOPE, "people/" + slug)).as(surface + ": include=refs on B")
                .containsExactly("incoming " + a + " " + b + " field owner owned resolved");
            assertThat(ReferenceCalls.walk(surface, SCOPE, "reports/q-" + surface.name().toLowerCase()))
                .as(surface + ": include=refs on A").containsExactly("outgoing " + a + " " + b
                    + " field owner - resolved");
            for (QueryCalls.Way way : QueryCalls.Way.values()) {
                JsonPath page = QueryCalls.page(way, SCOPE, PEOPLE, Map.of("filter", "slug eq '" + slug + "'",
                    "expand", "incoming"));
                List<Map<String, Object>> edges = page.getList("objects[0].expanded.incoming.edges");
                assertThat(edges).as(way + ": expand=incoming on a query that holds B: " + page.prettify())
                    .extracting(ReferenceCalls::line)
                    .containsExactly("incoming " + a + " " + b + " field owner owned resolved");
            }
        }
    }
}
