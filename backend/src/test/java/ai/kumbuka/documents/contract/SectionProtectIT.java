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
import org.junit.jupiter.api.Test;

import java.util.Locale;
import java.util.Map;

import static ai.kumbuka.documents.contract.LifecycleCalls.answered;
import static ai.kumbuka.documents.contract.LifecycleCalls.curate;
import static ai.kumbuka.documents.contract.LifecycleCalls.protect;
import static ai.kumbuka.documents.contract.LifecycleCalls.sectionRow;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The protect of a section on REST and on MCP, against the running service and
 * PostgreSQL under the real roles, with the platform's read contract staged
 * (C22.3; REA-0001 S10, A3): a protect sets the protection, moves the time and
 * the token and not the version; a second protect moves nothing and answers
 * the section as it stands; a protected section takes no write, no remove and
 * no curate ({@code TRANSITION_REFUSED}); an archived section takes a protect;
 * a section of a document in the trash takes none. Each refusal is shown to
 * have written nothing by the rows compared before and after.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
class SectionProtectIT {

    @Test
    void a_protect_sets_the_protection_once_and_freezes_the_section_on_rest() {
        protects(Surface.REST);
    }

    @Test
    void a_protect_sets_the_protection_once_and_freezes_the_section_on_mcp() {
        protects(Surface.MCP);
    }

    private static void protects(Surface surface) {
        String document = "protect-" + name(surface);
        SectionCalls.document(document);
        String token = SectionCalls.laid(document, "intro", "Intro", "Body").getString("conflict_token");
        String documentRow = LifecycleCalls.documentRow(document);
        String path = document + "/intro";

        MoveCalls.Answer protectedOnce = answered(surface, protect(surface, path, token));
        assertThat(protectedOnce.body().getString("address")).isEqualTo(MoveCalls.address(path));
        assertThat(protectedOnce.body().getBoolean("fields.protected")).isTrue();
        assertThat(protectedOnce.body().getLong("fields.version")).as("the version counts the content").isEqualTo(1);
        String moved = protectedOnce.body().getString("conflict_token");
        assertThat(moved).as("the token moves").isNotEqualTo(token);
        String row = sectionRow(document, "intro");
        assertThat(row).startsWith("active|-|-|true|live|1|");

        MoveCalls.Answer again = answered(surface, protect(surface, path, moved));
        assertThat(again.body().getString("conflict_token")).as("a second protect moves nothing").isEqualTo(moved);
        assertThat(again.body().getBoolean("fields.protected")).isTrue();
        assertThat(sectionRow(document, "intro")).isEqualTo(row);

        transition(surface, MoveCalls.write(surface, path, moved, Map.of("body", "Changed")), "write");
        transition(surface, MoveCalls.remove(surface, path, moved), "remove");
        transition(surface, curate(surface, path, moved, Map.of("availability", "inactive")), "curate");
        assertThat(sectionRow(document, "intro")).as("no refused call wrote the section").isEqualTo(row);
        assertThat(LifecycleCalls.documentRow(document)).as("the document is not touched").isEqualTo(documentRow);
    }

    @Test
    void an_archived_section_takes_a_protect_and_a_section_of_a_document_in_the_trash_does_not_on_rest() {
        state(Surface.REST);
    }

    @Test
    void an_archived_section_takes_a_protect_and_a_section_of_a_document_in_the_trash_does_not_on_mcp() {
        state(Surface.MCP);
    }

    private static void state(Surface surface) {
        String document = "protect-state-" + name(surface);
        SectionCalls.document(document);
        String archived = SectionCalls.laid(document, "archived", "Archived", "Body").getString("conflict_token");
        String kept = SectionCalls.laid(document, "kept", "Kept", "Body").getString("conflict_token");
        archived = answered(surface, curate(surface, document + "/archived", archived,
            Map.of("availability", "archived"))).body().getString("conflict_token");

        MoveCalls.Answer narrowed = answered(surface, protect(surface, document + "/archived", archived));
        assertThat(narrowed.body().getBoolean("fields.protected")).as("protecting is a narrowing act").isTrue();
        assertThat(narrowed.body().getString("fields.availability")).isEqualTo("archived");

        SectionCalls.trash(document);
        String before = sectionRow(document, "kept");
        transition(surface, protect(surface, document + "/kept", kept), "protect");
        assertThat(sectionRow(document, "kept")).as("the section of the document in the trash is untouched")
            .isEqualTo(before);
    }

    @Test
    void a_protect_takes_no_fields_and_names_a_section() {
        String document = "protect-form";
        SectionCalls.document(document);
        String token = SectionCalls.laid(document, "intro", "Intro", "Body").getString("conflict_token");
        String before = sectionRow(document, "intro");

        MoveCalls.Answer fields = MoveCalls.rest(SectionCalls.json().header("If-Match", "\"" + token + "\"")
            .body(SectionCalls.text(Map.of("fields", Map.of("protected", true))))
            .post(SectionCalls.FOLDER + "/" + document + "/intro:protect"));
        MoveCalls.refused(Surface.REST, fields, "ARGUMENT_UNKNOWN", 400);
        MoveCalls.Answer tool = MoveCalls.mcp("documents_protect", Map.of("address", MoveCalls.address(document
            + "/intro"), "conflict_token", token, "fields", Map.of("protected", true)));
        MoveCalls.refused(Surface.MCP, tool, "ARGUMENT_UNKNOWN", 400);
        MoveCalls.Answer onDocument = MoveCalls.mcp("documents_protect", Map.of("address",
            MoveCalls.address(document), "conflict_token", token));
        MoveCalls.refused(Surface.MCP, onDocument, "ADDRESS_TRUNCATED", 405);
        assertThat(onDocument.body().getList("data.accepts")).containsExactly("documents_read", "documents_edit",
            "documents_trash", "documents_tag_attach", "documents_tag_detach", "documents_derive", "documents_raise");
        MoveCalls.Answer tokenless = protect(Surface.REST, document + "/intro", null);
        MoveCalls.refused(Surface.REST, tokenless, "CONFLICT_TOKEN_MISSING", 428);

        assertThat(sectionRow(document, "intro")).as("nothing protected").isEqualTo(before);
    }

    /** That {@code answer} refuses {@code verb} with {@code TRANSITION_REFUSED}. */
    private static void transition(Surface surface, MoveCalls.Answer answer, String verb) {
        MoveCalls.refused(surface, answer, "TRANSITION_REFUSED", 409);
        assertThat(answer.body().getString("data.attempted")).as(answer.raw())
            .isEqualTo(surface == Surface.REST ? verb : "documents_" + verb);
    }

    private static String name(Surface surface) {
        return surface.name().toLowerCase(Locale.ROOT);
    }
}
