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
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static ai.kumbuka.documents.contract.SectionCalls.document;
import static ai.kumbuka.documents.contract.SectionCalls.edit;
import static ai.kumbuka.documents.contract.SectionCalls.head;
import static ai.kumbuka.documents.contract.SectionCalls.laid;
import static ai.kumbuka.documents.contract.SectionCalls.mcp;
import static ai.kumbuka.documents.contract.SectionCalls.section;
import static ai.kumbuka.documents.contract.SectionCalls.storedDocument;
import static ai.kumbuka.documents.contract.SectionCalls.storedSection;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The order of the sections as a field of edit, on REST and on MCP, against
 * the running service and PostgreSQL under the real roles (C22.3; REA-0001 S6,
 * the sections concept, section 8): a permutation of the slugs places the
 * sections in one transaction and is an effective edit of the document; a
 * list that is no permutation is refused; the order that stands moves
 * nothing; and no section moves its version, its time or its token with its
 * place, each asserted in the store.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
class SectionOrderIT {

    private static final List<String> SLUGS = List.of("first", "second", "third");

    @Test
    void a_permutation_places_the_sections_and_raises_the_version_of_the_document_and_touches_no_section() {
        String token = outline("order-new");
        List<String> before = stored("order-new");

        Response edited = edit("order-new", token, Map.of("order", List.of("third", "first", "second")));

        assertThat(edited.statusCode()).as(edited.asString()).isEqualTo(200);
        assertThat(edited.jsonPath().getLong("fields.version")).as("the rule of an effective edit").isEqualTo(2);
        assertThat(edited.jsonPath().getString("conflict_token")).isNotEqualTo(token);
        assertThat(ordinal("order-new", "third")).isLessThan(ordinal("order-new", "first"));
        assertThat(ordinal("order-new", "first")).isLessThan(ordinal("order-new", "second"));
        List<String> after = stored("order-new");
        for (int i = 0; i < SLUGS.size(); i++) {
            assertThat(withoutOrdinal(after.get(i))).as(SLUGS.get(i) + ": version, time and token of the section")
                .isEqualTo(withoutOrdinal(before.get(i)));
        }
    }

    @Test
    void the_order_that_stands_moves_nothing() {
        String token = outline("order-same");
        List<String> sections = stored("order-same");
        String document = storedDocument("order-same");

        Response edited = edit("order-same", token, Map.of("order", SLUGS));

        assertThat(edited.statusCode()).as(edited.asString()).isEqualTo(200);
        assertThat(edited.jsonPath().getString("conflict_token")).isEqualTo(token);
        assertThat(storedDocument("order-same")).as("version, time and token of the document").isEqualTo(document);
        assertThat(stored("order-same")).as("version, time, token and ordinal of every section").isEqualTo(sections);
    }

    @Test
    void a_list_that_is_no_permutation_of_the_sections_is_refused_and_moves_nothing() {
        String token = outline("order-wrong");
        List<String> sections = stored("order-wrong");
        String document = storedDocument("order-wrong");

        for (List<String> wrong : List.of(List.of("first", "second"), List.of("first", "second", "second"),
                List.of("first", "second", "fourth"), List.of("first", "second", "third", "fourth"))) {
            Response refused = edit("order-wrong", token, Map.of("order", wrong));
            assertThat(refused.statusCode()).as(wrong + ": " + refused.asString()).isEqualTo(400);
            assertThat(refused.jsonPath().getString("reason")).isEqualTo("ARGUMENT_INVALID");
            assertThat(refused.jsonPath().getList("data.offenders")).containsExactly("fields.order");
        }
        Response tool = mcp("documents_edit", Map.of("address", "documents://" + SectionCalls.SCOPE
            + "/default/order-wrong", "conflict_token", token, "fields", Map.of("order", List.of("first"))));
        assertThat(tool.jsonPath().getString("result.structuredContent.reason")).isEqualTo("ARGUMENT_INVALID");
        assertThat(storedDocument("order-wrong")).isEqualTo(document);
        assertThat(stored("order-wrong")).isEqualTo(sections);
    }

    @Test
    void an_order_on_mcp_together_with_a_title_is_one_effective_edit() {
        String token = outline("order-tool");

        Response edited = mcp("documents_edit", Map.of("address", "documents://" + SectionCalls.SCOPE
            + "/default/order-tool", "conflict_token", token, "fields", Map.of("title", "Reordered", "order",
            List.of("second", "third", "first"))));

        assertThat(edited.jsonPath().getBoolean("result.isError")).as(edited.asString()).isFalse();
        assertThat(edited.jsonPath().getLong("result.structuredContent.fields.version")).isEqualTo(2);
        assertThat(head("order-tool").getString("fields.title")).isEqualTo("Reordered");
        assertThat(ordinal("order-tool", "second")).isLessThan(ordinal("order-tool", "third"));
        assertThat(ordinal("order-tool", "third")).isLessThan(ordinal("order-tool", "first"));
    }

    /** A document with the three sections, and the conflict token of the document after the last of them. */
    private static String outline(String slug) {
        document(slug);
        for (String section : SLUGS) {
            laid(slug, section, section, "Body of " + section + ".");
        }
        return head(slug).getString("conflict_token");
    }

    private static long ordinal(String document, String section) {
        return section(document, section).getLong("fields.ordinal");
    }

    /** Version, time, token and ordinal of the three sections in the store, in the order of {@link #SLUGS}. */
    private static List<String> stored(String document) {
        return SLUGS.stream().map(section -> storedSection(document, section)).toList();
    }

    private static String withoutOrdinal(String stored) {
        return stored.substring(0, stored.lastIndexOf('|'));
    }
}
