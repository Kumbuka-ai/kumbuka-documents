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
import ai.kumbuka.documents.surface.AddressProduction;
import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import io.quarkus.test.security.TestSecurity;
import io.restassured.response.Response;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import static ai.kumbuka.documents.contract.EdgeCalls.OWN;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The edges and the attachment references a write derives from a section body
 * (REA-0001 S7, D1, A3), on REST and on MCP, against the running service and
 * PostgreSQL under the real roles, with the platform's read contract staged
 * (C22.3): an address in a code block yields an edge; an address of this scope
 * whose target does not stand is stored unresolved and the write goes through,
 * and reads as resolved once the target stands, with no write in between; the
 * punctuation that ends a sentence is no part of an address, and an address
 * into another scope is stored cross-service-unchecked; a malformed address of
 * every known scheme and a path into the attachments of another scope refuse
 * the write with {@code REFERENCE_MALFORMED} and its position, and the section
 * stays as it stood; a scheme outside the list yields nothing; an attachment
 * path into the own scope yields one reference per object, which a write
 * without it removes, and a remove takes edges and references with it; a write
 * that leaves the body as it stands leaves the rows as they are. The addresses
 * of the other services are built from the constants of the production code
 * and invented parts.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
class SectionEdgesIT {

    @Test
    void an_address_in_a_fenced_and_in_an_inline_code_block_yields_an_edge_on_rest() {
        codeBlock(Surface.REST);
    }

    @Test
    void an_address_in_a_fenced_and_in_an_inline_code_block_yields_an_edge_on_mcp() {
        codeBlock(Surface.MCP);
    }

    private static void codeBlock(Surface surface) {
        String document = "edges-code-" + name(surface);
        SectionCalls.document(document);

        EdgeCalls.written(surface, document, "intro", null, Map.of("title", "Intro", "body",
            "An example:\n\n```\n" + OWN + document + "/usage\n```\n\nAnd `" + OWN + document + "` inline."));

        assertThat(EdgeCalls.stored(document, "intro")).containsExactly(OWN + document + " resolved prose",
            OWN + document + "/usage unresolved prose");
    }

    @Test
    void an_edge_to_an_absent_target_is_stored_unresolved_and_reads_resolved_once_the_target_stands_on_rest() {
        laterResolved(Surface.REST);
    }

    @Test
    void an_edge_to_an_absent_target_is_stored_unresolved_and_reads_resolved_once_the_target_stands_on_mcp() {
        laterResolved(Surface.MCP);
    }

    private static void laterResolved(Surface surface) {
        String document = "edges-later-" + name(surface);
        String target = "edges-later-target-" + name(surface);
        SectionCalls.document(document);

        EdgeCalls.written(surface, document, "intro", null, Map.of("title", "Intro", "body",
            "See " + OWN + target + "/part."));

        assertThat(EdgeCalls.stored(document, "intro")).containsExactly(OWN + target + "/part unresolved prose");
        String edge = "outgoing " + OWN + document + "/intro " + OWN + target + "/part prose ";
        assertThat(EdgeCalls.walk(surface, document, Optional.of("intro"))).containsExactly(edge + "unresolved");
        SectionCalls.document(target);
        SectionCalls.laid(target, "part", "Part", "Body");
        assertThat(EdgeCalls.walk(surface, document, Optional.of("intro"))).as("computed on the read")
            .containsExactly(edge + "resolved");
        assertThat(EdgeCalls.stored(document, "intro")).as("no write in between, no row changed")
            .containsExactly(OWN + target + "/part unresolved prose");
    }

    @Test
    void the_punctuation_at_the_end_is_cut_and_an_address_into_another_scope_is_cross_service_unchecked_on_rest() {
        punctuation(Surface.REST);
    }

    @Test
    void the_punctuation_at_the_end_is_cut_and_an_address_into_another_scope_is_cross_service_unchecked_on_mcp() {
        punctuation(Surface.MCP);
    }

    private static void punctuation(Surface surface) {
        String document = "edges-stop-" + name(surface);
        SectionCalls.document(document);
        String memory = AddressProduction.MEMORY + "://example/thing/1";

        EdgeCalls.written(surface, document, "intro", null, Map.of("title", "Intro", "body",
            "siehe documents://s/f/d. Und " + memory + "!"));

        assertThat(EdgeCalls.stored(document, "intro")).containsExactly("documents://s/f/d cross-service-unchecked "
            + "prose", memory + " cross-service-unchecked prose");
    }

    @Test
    void a_path_into_the_attachments_of_another_scope_is_refused_with_its_position_and_changes_nothing_on_rest() {
        foreignAttachment(Surface.REST);
    }

    @Test
    void a_path_into_the_attachments_of_another_scope_is_refused_with_its_position_and_changes_nothing_on_mcp() {
        foreignAttachment(Surface.MCP);
    }

    private static void foreignAttachment(Surface surface) {
        String document = "edges-foreign-" + name(surface);
        SectionCalls.document(document);
        String token = SectionCalls.laid(document, "intro", "Intro", "Body " + OWN + document + ".")
            .getString("conflict_token");
        String section = SectionCalls.storedSection(document, "intro");
        List<String> edges = EdgeCalls.stored(document, "intro");

        OutlineCalls.Answer refused = EdgeCalls.write(surface, document, "intro", token, Map.of("body",
            "First line\n  ![x](/attachments/" + DatabaseResource.PRIVATE + "/image/" + "e0".repeat(32) + ")"));

        malformed(surface, refused, "attachments", 2, 8);
        assertThat(SectionCalls.storedSection(document, "intro")).as("the section as it stood").isEqualTo(section);
        assertThat(SectionCalls.read(document, "intro", "body").jsonPath().getString("fields.body"))
            .isEqualTo("Body " + OWN + document + ".");
        assertThat(EdgeCalls.stored(document, "intro")).as("its edges as they stood").isEqualTo(edges);
        assertThat(EdgeCalls.references(document, "intro")).isEmpty();
    }

    @Test
    void a_malformed_address_of_every_known_scheme_is_refused_and_another_scheme_yields_nothing_on_rest() {
        malformedSchemes(Surface.REST);
    }

    @Test
    void a_malformed_address_of_every_known_scheme_is_refused_and_another_scheme_yields_nothing_on_mcp() {
        malformedSchemes(Surface.MCP);
    }

    private static void malformedSchemes(Surface surface) {
        String document = "edges-malformed-" + name(surface);
        SectionCalls.document(document);
        Map<String, String> malformed = Map.of(
            "documents://" + SectionCalls.SCOPE + "/default", "documents",
            OWN + "Upper", "documents",
            AddressProduction.MEMORY + "://example/thing", AddressProduction.MEMORY,
            AddressProduction.WORKLIST + "://example/thing//1", AddressProduction.WORKLIST,
            AddressProduction.DISPATCH + "://example/thing/" + "1".repeat(1100), AddressProduction.DISPATCH,
            OWN + "d".repeat(1100), "documents");

        malformed.forEach((address, kind) -> {
            OutlineCalls.Answer refused = EdgeCalls.write(surface, document, "intro", null, Map.of("title", "Intro",
                "body", "See " + address));
            malformed(surface, refused, kind, 1, 5);
        });
        assertThat(SectionCalls.read(document, "intro", "meta").statusCode()).as("nothing laid down")
            .isEqualTo(404);

        EdgeCalls.written(surface, document, "intro", null, Map.of("title", "Intro", "body",
            "Documents://s/f/d DOCUMENTS://s/f/d ftp://s/f/d xdocuments://s/f/d"));
        assertThat(EdgeCalls.stored(document, "intro")).as("no address of a known scheme").isEmpty();
    }

    @Test
    void an_attachment_path_into_the_own_scope_is_one_reference_which_a_write_and_a_remove_take_away_on_rest() {
        attachments(Surface.REST, "e1".repeat(32));
    }

    @Test
    void an_attachment_path_into_the_own_scope_is_one_reference_which_a_write_and_a_remove_take_away_on_mcp() {
        attachments(Surface.MCP, "e2".repeat(32));
    }

    private static void attachments(Surface surface, String digest) {
        String document = "edges-attach-" + name(surface);
        SectionCalls.document(document);
        String path = "/attachments/" + SectionCalls.SCOPE + "/image/" + digest;

        String token = EdgeCalls.written(surface, document, "intro", null, Map.of("title", "Intro", "body",
            "![a](" + path + ") and ![b](" + path + "/name.png)"));
        assertThat(EdgeCalls.references(document, "intro")).as("one reference per object")
            .containsExactly("image " + digest);

        token = EdgeCalls.written(surface, document, "intro", token, Map.of("body", "No picture."));
        assertThat(EdgeCalls.references(document, "intro")).as("a write without the path removes it").isEmpty();

        token = EdgeCalls.written(surface, document, "intro", token, Map.of("body", "![a](" + path + ") of "
            + OWN + document + "/gone-target"));
        assertThat(EdgeCalls.count("attachment_reference", "sha256", digest)).isEqualTo(1);
        assertThat(EdgeCalls.count("edge", "target_address", OWN + document + "/gone-target")).isEqualTo(1);
        Response removed = SectionCalls.remove(document, "intro", token);
        assertThat(removed.statusCode()).as(removed.asString()).isEqualTo(200);
        assertThat(EdgeCalls.count("attachment_reference", "sha256", digest)).as("taken with the section")
            .isZero();
        assertThat(EdgeCalls.count("edge", "target_address", OWN + document + "/gone-target"))
            .as("taken with the section").isZero();
    }

    @Test
    void a_write_that_leaves_the_body_as_it_stands_leaves_the_rows_and_one_that_changes_it_replaces_them_on_rest() {
        unchanged(Surface.REST);
    }

    @Test
    void a_write_that_leaves_the_body_as_it_stands_leaves_the_rows_and_one_that_changes_it_replaces_them_on_mcp() {
        unchanged(Surface.MCP);
    }

    private static void unchanged(Surface surface) {
        String document = "edges-same-" + name(surface);
        SectionCalls.document(document);
        String body = "See " + OWN + document + " and " + OWN + document + "/other.";
        String token = EdgeCalls.written(surface, document, "intro", null, Map.of("title", "Intro", "body", body));
        List<String> identities = EdgeCalls.storedIdentities(document, "intro");
        assertThat(identities).hasSize(2);

        token = EdgeCalls.written(surface, document, "intro", token, Map.of("title", "Intro", "body", body));
        assertThat(EdgeCalls.storedIdentities(document, "intro")).as("the same body").isEqualTo(identities);
        token = EdgeCalls.written(surface, document, "intro", token, Map.of("title", "Another title"));
        assertThat(EdgeCalls.storedIdentities(document, "intro")).as("the title alone").isEqualTo(identities);

        EdgeCalls.written(surface, document, "intro", token, Map.of("body", body + " More."));
        assertThat(EdgeCalls.storedIdentities(document, "intro")).as("another body replaces the rows")
            .hasSize(2).doesNotContainAnyElementsOf(identities);
    }

    /** That {@code answer} is REFERENCE_MALFORMED on the body, its message naming the kind, the line and the column. */
    private static void malformed(Surface surface, OutlineCalls.Answer answer, String kind, int line, int column) {
        assertThat(answer.refused()).as(answer.raw()).isTrue();
        assertThat(answer.reason()).as(answer.raw()).isEqualTo("REFERENCE_MALFORMED");
        assertThat(answer.offenders()).containsExactly("fields.body");
        assertThat(answer.body().getString("message")).isEqualTo("The body holds a malformed reference of the kind "
            + kind + ", beginning at line " + line + ", column " + column + ".");
        if (surface == Surface.REST) {
            assertThat(answer.status()).as(answer.raw()).isEqualTo(400);
        }
    }

    private static String name(Surface surface) {
        return surface.name().toLowerCase(Locale.ROOT);
    }
}
