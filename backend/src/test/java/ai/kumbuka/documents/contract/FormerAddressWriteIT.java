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
import java.util.Optional;

import static ai.kumbuka.documents.contract.MoveCalls.address;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The calls that change on a former address (REA-0001 S4, A1, A3), on REST and
 * on MCP, against the running service and PostgreSQL under the real roles,
 * with the platform's read contract staged (C22.3): write, remove and edit are
 * refused with {@code ADDRESS_MOVED}, 409, {@code data} carrying
 * {@code attempted} and the read of the current address under {@code next}
 * and nothing else, and nothing in the store changes -- neither the document,
 * the sections, nor the edges and attachment references of the scope, which
 * a write of the body sent, naming a document and an attachment, would lay
 * down; a free section address a
 * redirect holds is never laid down; a reader is refused
 * {@code SCOPE_READ_ONLY} and a locked scope {@code SCOPE_LOCKED} before the
 * redirect is a reason; a create on a slug a redirect or a document in the
 * trash holds is refused with {@code ADDRESS_OCCUPIED} and the read of the
 * address under {@code next}. No call of this step moves a document, so the
 * tests lay the redirect down as the superuser, and the trash as the migrator,
 * past the verb trash.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
class FormerAddressWriteIT {

    @Test
    void write_remove_and_edit_on_a_former_address_are_refused_with_address_moved_and_change_nothing_on_rest() {
        refusedOnFormer(Surface.REST);
    }

    @Test
    void write_remove_and_edit_on_a_former_address_are_refused_with_address_moved_and_change_nothing_on_mcp() {
        refusedOnFormer(Surface.MCP);
    }

    private static void refusedOnFormer(Surface surface) {
        String former = "moving-" + name(surface);
        String current = "moving-to-" + name(surface);
        SectionCalls.document(former);
        String section = SectionCalls.laid(former, "intro", "Intro", "Body").getString("conflict_token");
        String document = SectionCalls.head(former).getString("conflict_token");
        MoveCalls.move(former, current);
        String stored = SectionCalls.storedDocument(current);
        String storedSection = SectionCalls.storedSection(current, "intro");
        long sections = sections();
        String references = references();

        moved(surface, MoveCalls.write(surface, former + "/intro", section, Map.of("title", "Changed", "body",
            referring(current))), current + "/intro", "write");
        moved(surface, MoveCalls.write(surface, former + "/fresh", null, Map.of("title", "Fresh", "body",
            referring(current))), current + "/fresh", "write");
        moved(surface, MoveCalls.remove(surface, former + "/intro", section), current + "/intro", "remove");
        moved(surface, MoveCalls.edit(surface, former, document, Map.of("title", "Changed")), current, "edit");

        assertThat(SectionCalls.storedDocument(current)).as("the document is untouched").isEqualTo(stored);
        assertThat(SectionCalls.storedSection(current, "intro")).as("the section is untouched")
            .isEqualTo(storedSection);
        assertThat(sections()).as("no section laid down or removed").isEqualTo(sections);
        assertThat(references()).as("no edge and no attachment reference laid down or removed")
            .isEqualTo(references);
        assertThat(SectionCalls.count("SELECT count(*) FROM document WHERE folder = 'default' AND slug = '" + former
            + "'")).as("no document at the former address").isZero();
    }

    @Test
    void a_write_on_a_free_section_address_a_redirect_holds_lays_nothing_down_on_rest() {
        heldSection(Surface.REST);
    }

    @Test
    void a_write_on_a_free_section_address_a_redirect_holds_lays_nothing_down_on_mcp() {
        heldSection(Surface.MCP);
    }

    /** A section moved out of a document that stands: its former address is free, and held by the redirect. */
    private static void heldSection(Surface surface) {
        String document = "moving-held-" + name(surface);
        SectionCalls.document(document);
        SectionCalls.laid(document, "kept", "Kept", "Body");
        MoveCalls.redirect(document + "/gone", document + "/kept");
        long sections = sections();
        String stored = SectionCalls.storedDocument(document);
        String references = references();

        moved(surface, MoveCalls.write(surface, document + "/gone", null, Map.of("title", "Again", "body",
            referring(document))), document + "/kept", "write");

        assertThat(SectionCalls.storedSection(document, "gone")).as("no section at the held address").isEmpty();
        assertThat(sections()).isEqualTo(sections);
        assertThat(references()).as("no edge and no attachment reference laid down")
            .isEqualTo(references);
        assertThat(SectionCalls.storedDocument(document)).as("the outline is untouched").isEqualTo(stored);
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.READER,
        augmentors = CallerPermissions.class)
    void a_reader_is_refused_scope_read_only_on_a_former_address_on_rest() {
        reader(Surface.REST);
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.READER,
        augmentors = CallerPermissions.class)
    void a_reader_is_refused_scope_read_only_on_a_former_address_on_mcp() {
        reader(Surface.MCP);
    }

    /** As a reader, who writes nothing: the redirect is laid down as the superuser. */
    private static void reader(Surface surface) {
        String former = "moving-reader-" + name(surface);
        MoveCalls.redirect(former, "moving-reader-to-" + name(surface));
        String token = "2026-12-21T06:00:00Z";

        for (MoveCalls.Answer answer : new MoveCalls.Answer[] {
                MoveCalls.write(surface, former + "/intro", null, Map.of("title", "T", "body", "B")),
                MoveCalls.remove(surface, former + "/intro", token),
                MoveCalls.edit(surface, former, token, Map.of("title", "T"))}) {
            MoveCalls.refused(surface, answer, "SCOPE_READ_ONLY", 403);
        }
    }

    @Test
    void a_locked_scope_is_refused_scope_locked_on_a_former_address_on_rest() {
        locked(Surface.REST);
    }

    @Test
    void a_locked_scope_is_refused_scope_locked_on_a_former_address_on_mcp() {
        locked(Surface.MCP);
    }

    private static void locked(Surface surface) {
        String former = "moving-locked-" + name(surface);
        MoveCalls.redirect(DatabaseResource.TENANT, DatabaseResource.LOCKED_ID, "default/" + former,
            "default/moving-locked-to");
        MoveCalls.Answer answer = MoveCalls.writeIn(surface, DatabaseResource.LOCKED, former + "/intro", null,
            Map.of("title", "T", "body", "B"));
        MoveCalls.refused(surface, answer, "SCOPE_LOCKED", 409);
    }

    @Test
    void a_create_on_a_slug_a_redirect_or_a_document_in_the_trash_holds_is_refused_as_occupied_on_rest() {
        occupied(Surface.REST);
    }

    @Test
    void a_create_on_a_slug_a_redirect_or_a_document_in_the_trash_holds_is_refused_as_occupied_on_mcp() {
        occupied(Surface.MCP);
    }

    private static void occupied(Surface surface) {
        String held = "moving-occupied-" + name(surface);
        String trashed = "moving-trashed-" + name(surface);
        MoveCalls.redirect(held, "moving-occupied-to-" + name(surface));
        SectionCalls.document(trashed);
        SectionCalls.trash(trashed);
        String read = surface == Surface.REST ? "read" : "documents_read";

        for (String slug : new String[] {held, trashed}) {
            MoveCalls.Answer answer = MoveCalls.create(surface, slug);
            MoveCalls.refused(surface, answer, "ADDRESS_OCCUPIED", 409);
            assertThat(MoveCalls.next(answer.body(), "data.next")).as("the read of the address " + slug)
                .containsExactly(read);
        }
        assertThat(SectionCalls.count("SELECT count(*) FROM document WHERE folder = 'default' AND slug = '" + held
            + "'")).as("no document laid down on the address the redirect holds").isZero();
        MoveCalls.Answer redirect = MoveCalls.read(surface, held, "meta", Optional.empty());
        assertThat(redirect.body().getString("fields.current_address"))
            .as("the read under next leads on: " + redirect.raw()).isEqualTo(address("moving-occupied-to-"
                + name(surface)));
    }

    /**
     * That {@code answer} refuses the call {@code verb} with
     * {@code ADDRESS_MOVED}, 409 on REST, {@code data} carrying the call as
     * {@code attempted} and the read of {@code current} under {@code next},
     * and no other member.
     */
    private static void moved(Surface surface, MoveCalls.Answer answer, String current, String verb) {
        MoveCalls.refused(surface, answer, "ADDRESS_MOVED", 409);
        String read = surface == Surface.REST ? "read" : "documents_read";
        assertThat(answer.body().getMap("data")).as(answer.raw()).containsOnlyKeys("attempted", "next");
        assertThat(answer.body().getString("data.attempted")).as(answer.raw())
            .isEqualTo(surface == Surface.REST ? verb : "documents_" + verb);
        assertThat(MoveCalls.next(answer.body(), "data.next")).containsExactly(read + " " + address(current));
        assertThat(answer.body().getString("message")).as("the message names no address").doesNotContain("://");
    }

    /**
     * A body that names the document {@code document} of this scope and an
     * object of the attachment store, so that a write that went through would
     * lay down an edge and an attachment reference.
     */
    private static String referring(String document) {
        return "See " + address(document) + " and ![x](/attachments/" + SectionCalls.SCOPE + "/image/"
            + "a1".repeat(32) + ").";
    }

    /**
     * The edges and the attachment references of the scope the tests write in,
     * as the runtime role reads them: their counts and their identities, each
     * set in order. Fails loudly where the store answers nothing.
     */
    private static String references() {
        String rows = DatabaseResource.textAsRuntime(DatabaseResource.TENANT, DatabaseResource.WRITER,
            "SELECT (SELECT count(*) FROM edge WHERE scope_id = '" + DatabaseResource.VISIBLE_ID + "') || '|' || "
                + "(SELECT count(*) FROM attachment_reference WHERE scope_id = '" + DatabaseResource.VISIBLE_ID
                + "') || '|' || coalesce((SELECT string_agg(id::text, ',' ORDER BY id) FROM edge WHERE scope_id = '"
                + DatabaseResource.VISIBLE_ID + "'), '') || '|' || coalesce((SELECT string_agg(id::text, ',' "
                + "ORDER BY id) FROM attachment_reference WHERE scope_id = '" + DatabaseResource.VISIBLE_ID
                + "'), '')");
        assertThat(rows).as("the edges and attachment references of the scope, as the store answers them")
            .matches("\\d+\\|\\d+\\|.*");
        return rows;
    }

    private static long sections() {
        return SectionCalls.count("SELECT count(*) FROM section");
    }

    private static String name(Surface surface) {
        return surface.name().toLowerCase(Locale.ROOT);
    }
}
