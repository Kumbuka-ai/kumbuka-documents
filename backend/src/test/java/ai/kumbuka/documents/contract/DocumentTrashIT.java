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
import io.restassured.path.json.JsonPath;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import static ai.kumbuka.documents.contract.LifecycleCalls.answered;
import static ai.kumbuka.documents.contract.LifecycleCalls.curate;
import static ai.kumbuka.documents.contract.LifecycleCalls.documentRow;
import static ai.kumbuka.documents.contract.LifecycleCalls.hanging;
import static ai.kumbuka.documents.contract.LifecycleCalls.protect;
import static ai.kumbuka.documents.contract.LifecycleCalls.trash;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The trash of a document on REST and on MCP, against the running service and
 * PostgreSQL under the real roles, with the platform's read contract staged
 * (C22.3; REA-0001 S10, A3, A5; the sections concept, section 13, "The
 * trash"): the document's existence becomes {@code trashed}, its
 * {@code trashed_by} the subject of the caller and its {@code trashed_at}
 * set, its time and its token move and its version stays; the read reports
 * both members, which a live document lacks (C7.2); its address stays
 * occupied for a create; a second trash, and a write, an edit, a remove, a
 * curate and a protect after it, are refused with {@code TRANSITION_REFUSED};
 * and no row of its sections, its edges, its attachment references or the
 * redirects of the scope is changed or deleted, compared by count and by
 * identity before and after.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
class DocumentTrashIT {

    @Test
    void a_trash_moves_the_document_into_the_trash_and_keeps_every_row_that_hangs_on_it_on_rest() {
        trashes(Surface.REST);
    }

    @Test
    void a_trash_moves_the_document_into_the_trash_and_keeps_every_row_that_hangs_on_it_on_mcp() {
        trashes(Surface.MCP);
    }

    private static void trashes(Surface surface) {
        String document = "trash-" + name(surface);
        String target = "trash-target-" + name(surface);
        SectionCalls.document(target);
        SectionCalls.document(document);
        SectionCalls.laid(document, "intro", "Intro", "See " + MoveCalls.address(target) + " and ![x](/attachments/"
            + SectionCalls.SCOPE + "/image/" + "c3".repeat(32) + ").");
        SectionCalls.laid(document, "usage", "Usage", "Body");
        MoveCalls.redirect(document + "-former", document);
        JsonPath head = SectionCalls.head(document);
        String token = head.getString("conflict_token");
        assertThat(head.getMap("fields")).as("a live document carries no member of the trash (C7.2)")
            .doesNotContainKeys("trashed_by", "trashed_at");
        String hanging = hanging(document);
        assertThat(hanging).as("two sections, an edge and an attachment reference hang on the document")
            .startsWith("2:").contains("|1:");
        Instant before = Instant.now();

        MoveCalls.Answer trashed = answered(surface, trash(surface, document, token));

        assertThat(trashed.body().getString("address")).isEqualTo(MoveCalls.address(document));
        assertThat(trashed.body().getString("fields.existence")).isEqualTo("trashed");
        assertThat(trashed.body().getString("fields.trashed_by")).as("the subject of the caller")
            .isEqualTo(DatabaseResource.WRITER);
        assertThat(Instant.parse(trashed.body().getString("fields.trashed_at"))).as("the time of the service clock")
            .isAfterOrEqualTo(before.minusSeconds(60)).isBeforeOrEqualTo(Instant.now().plusSeconds(60));
        assertThat(trashed.body().getLong("fields.version")).as("the version counts the content").isEqualTo(1);
        assertThat(trashed.body().getString("conflict_token")).as("the token moves").isNotEqualTo(token);
        assertThat(trashed.body().getString("fields.updated_at")).isNotEqualTo(head.getString("fields.updated_at"));
        assertThat(documentRow(document)).startsWith("trashed|" + DatabaseResource.WRITER + "|");

        JsonPath read = SectionCalls.head(document);
        assertThat(read.getString("fields.existence")).isEqualTo("trashed");
        assertThat(read.getString("fields.trashed_by")).isEqualTo(DatabaseResource.WRITER);
        assertThat(read.getString("fields.trashed_at")).isEqualTo(trashed.body().getString("fields.trashed_at"));
        assertThat(SectionCalls.section(document, "intro").getString("fields.existence"))
            .as("its section reports the state of its document").isEqualTo("trashed");
        assertThat(hanging(document)).as("no section, edge, attachment reference or redirect changed")
            .isEqualTo(hanging);
    }

    @Test
    void the_address_of_a_document_in_the_trash_stays_occupied_on_rest() {
        occupied(Surface.REST);
    }

    @Test
    void the_address_of_a_document_in_the_trash_stays_occupied_on_mcp() {
        occupied(Surface.MCP);
    }

    private static void occupied(Surface surface) {
        String document = "trash-occupied-" + name(surface);
        String token = SectionCalls.document(document).getString("conflict_token");
        answered(surface, trash(surface, document, token));
        long documents = SectionCalls.count("SELECT count(*) FROM document WHERE slug = '" + document + "'");

        MoveCalls.Answer create = MoveCalls.create(surface, document);

        MoveCalls.refused(surface, create, "ADDRESS_OCCUPIED", 409);
        assertThat(SectionCalls.count("SELECT count(*) FROM document WHERE slug = '" + document + "'"))
            .as("no document is laid down on the address").isEqualTo(documents).isEqualTo(1);
    }

    @Test
    void a_document_in_the_trash_takes_no_second_trash_and_no_write_of_any_kind_on_rest() {
        frozen(Surface.REST);
    }

    @Test
    void a_document_in_the_trash_takes_no_second_trash_and_no_write_of_any_kind_on_mcp() {
        frozen(Surface.MCP);
    }

    private static void frozen(Surface surface) {
        String document = "trash-frozen-" + name(surface);
        SectionCalls.document(document);
        String section = SectionCalls.laid(document, "intro", "Intro", "Body").getString("conflict_token");
        String token = SectionCalls.head(document).getString("conflict_token");
        String current = answered(surface, trash(surface, document, token)).body().getString("conflict_token");
        String row = documentRow(document);
        String hanging = hanging(document);
        String path = document + "/intro";

        transition(surface, trash(surface, document, current), "trash");
        transition(surface, MoveCalls.edit(surface, document, current, Map.of("title", "Changed")), "edit");
        transition(surface, MoveCalls.write(surface, path, section, Map.of("body", "Changed")), "write");
        transition(surface, MoveCalls.write(surface, document + "/fresh", null, Map.of("title", "T", "body", "B")),
            "write");
        transition(surface, MoveCalls.remove(surface, path, section), "remove");
        transition(surface, curate(surface, path, section, Map.of("availability", "inactive")), "curate");
        transition(surface, protect(surface, path, section), "protect");

        assertThat(documentRow(document)).as("the document is untouched").isEqualTo(row);
        assertThat(hanging(document)).as("no section laid down, changed or removed").isEqualTo(hanging);
    }

    @Test
    void a_trash_takes_no_fields_and_names_a_document() {
        String document = "trash-form";
        SectionCalls.document(document);
        SectionCalls.laid(document, "intro", "Intro", "Body");
        String token = SectionCalls.head(document).getString("conflict_token");
        String row = documentRow(document);

        MoveCalls.Answer fields = MoveCalls.rest(SectionCalls.json().header("If-Match", "\"" + token + "\"")
            .body(SectionCalls.text(Map.of("fields", Map.of("existence", "trashed"))))
            .post(SectionCalls.FOLDER + "/" + document + ":trash"));
        MoveCalls.refused(Surface.REST, fields, "ARGUMENT_UNKNOWN", 400);
        MoveCalls.Answer onSection = MoveCalls.mcp("documents_trash", Map.of("address",
            MoveCalls.address(document + "/intro"), "conflict_token", token));
        MoveCalls.refused(Surface.MCP, onSection, "VERB_NOT_CARRIED", 405);
        assertThat(onSection.body().getList("data.accepts")).containsExactly("documents_read", "documents_write",
            "documents_remove", "documents_curate", "documents_protect", "documents_tag_attach",
            "documents_tag_detach", "documents_derive");
        MoveCalls.Answer onSectionPath = MoveCalls.rest(SectionCalls.json().header("If-Match", "\"" + token + "\"")
            .post(SectionCalls.FOLDER + "/" + document + "/intro:trash"));
        MoveCalls.refused(Surface.REST, onSectionPath, "VERB_NOT_CARRIED", 405);
        MoveCalls.Answer tokenless = trash(Surface.MCP, document, null);
        MoveCalls.refused(Surface.MCP, tokenless, "CONFLICT_TOKEN_MISSING", 428);
        MoveCalls.Answer absent = trash(Surface.REST, "trash-absent", token);
        MoveCalls.refused(Surface.REST, absent, "NOT_FOUND", 404);

        assertThat(documentRow(document)).as("nothing moved into the trash").isEqualTo(row);
        assertThat(MoveCalls.read(Surface.REST, document, "meta", Optional.empty()).body()
            .getString("fields.existence")).isEqualTo("live");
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
