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
import ai.kumbuka.documents.contract.QueryCalls.Way;
import ai.kumbuka.documents.platform.CallerPermissions;
import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A ring in the stock on the read path that follows edges over more than one
 * level, {@code expand} of {@code query}: a ring of three documents on a
 * field with {@code acyclic}, planted directly in the database under the
 * runtime role with an INSERT on {@code edge}, past the write and its cycle
 * check -- the ring two writes at the same moment can close, which neither
 * sees. The expansion in both directions over every level ends, shows each
 * object once per relation and the edge that closes the ring with its state
 * and without {@code object}, on every way of the query; the rule "each
 * object once per relation" of the expansion shows the ring, with no new
 * member. The trees are the order's literals.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
@OidcSecurity(claims = @Claim(key = "azp", value = WithoutRealm.CONSOLE))
class QueryExpandRingIT {

    private static final String SCOPE = "query-expand-ring";
    private static final String RING = "ring";
    private static final String OWN = ReferenceCalls.address(SCOPE, RING + "/");

    @Test
    @Timeout(120)
    void an_expansion_over_a_planted_ring_ends_and_shows_each_object_once_and_the_closing_edge_without_object() {
        String scopeId = DatabaseResource.scope(SCOPE);
        ValueCalls.declared(SCOPE, RING, "{\"next\":{\"type\":\"ref\",\"many\":true,\"acyclic\":true}}");
        for (String slug : List.of("a", "b", "c")) {
            ValueCalls.created(Surface.REST, SCOPE, RING, slug, null);
        }
        String next = CycleCalls.definition(scopeId, RING, "next");
        CycleCalls.plantAll(scopeId, SCOPE, next, RING, List.of(new String[] {"a", OWN + "b"},
            new String[] {"b", OWN + "c"}, new String[] {"c", OWN + "a"}));
        assertThat(ReferenceCalls.stored(scopeId, RING, "c", null)).as("the ring stands in the store")
            .containsExactly(OWN + "a field next resolved");

        Map<String, List<String>> expected = new LinkedHashMap<>();
        expected.put("outgoing(levels=4)", List.of(
            "a",
            "  outgoing remaining=0",
            "    a > b resolved = b",
            "      outgoing remaining=0",
            "        b > c resolved = c",
            "          outgoing remaining=0",
            "            c > a resolved"));
        expected.put("incoming(levels=4)", List.of(
            "a",
            "  incoming remaining=0",
            "    c > a resolved = c",
            "      incoming remaining=0",
            "        b > c resolved = b",
            "          incoming remaining=0",
            "            a > b resolved"));
        for (Way way : Way.values()) {
            expected.forEach((expand, tree) -> {
                Map<String, Object> arguments = new LinkedHashMap<>();
                arguments.put("filter", "slug eq 'a'");
                arguments.put("expand", expand);
                assertThat(ExpandCalls.tree(QueryCalls.page(way, SCOPE, RING, arguments), OWN))
                    .as(way + " " + expand).containsExactlyElementsOf(tree);
            });
        }
    }
}
