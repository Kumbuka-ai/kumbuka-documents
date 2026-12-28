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
import ai.kumbuka.documents.domain.OutlineCursor;
import ai.kumbuka.documents.domain.Projection;
import ai.kumbuka.documents.platform.CallerPermissions;
import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import io.quarkus.test.security.TestSecurity;
import io.restassured.path.json.JsonPath;
import io.restassured.response.Response;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static ai.kumbuka.documents.contract.OutlineCalls.Surface;
import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The cursor of the outline and the full document on REST and on MCP
 * (REA-0001 S8 and section 6, ADR-0049), against the running service and
 * PostgreSQL under the real roles, with the platform's read contract staged
 * (C22.3): a text not of the cursor's form is {@code CURSOR_MALFORMED} and
 * never given back; a cursor of another tenant, folder, document or view, or
 * of a query, is {@code CURSOR_FOREIGN}, decided before the scope as a query
 * decides it, and a cursor of another document at the same address once the
 * document is resolved -- a cursor of the form, written here with the
 * bindings of the read, is read like one the service handed out; a section
 * laid down, a section removed before or after the page, a new order or an
 * edit of the document's fields between two pages answers
 * {@code CONFLICT_TOKEN_STALE} with the document as it stands, while a write
 * in place of a section leaves the cursor valid. The argument {@code after}
 * goes with outline, fulldocument and refs alone, outline and fulldocument with
 * a document address alone, meta and body read as they did, refs is read on a
 * document address, and include stays required.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
class DocumentOutlineCursorIT {

    private static final int HARD_BOUND = 65_536;

    @Test
    void an_unreadable_cursor_is_malformed_and_never_given_back_on_rest() {
        malformed(Surface.REST);
    }

    @Test
    void an_unreadable_cursor_is_malformed_and_never_given_back_on_mcp() {
        malformed(Surface.MCP);
    }

    private static void malformed(Surface surface) {
        String document = paged("cursor-malformed-" + name(surface));
        for (String include : List.of("outline", "fulldocument")) {
            OutlineCalls.Answer answer = OutlineCalls.read(surface, document, include, Optional.of("not-a-cursor"));
            assertThat(answer.reason()).as(answer.raw()).isEqualTo("CURSOR_MALFORMED");
            assertThat(answer.offenders()).containsExactly("after");
            assertThat(answer.raw()).doesNotContain("not-a-cursor");
            statusOnRest(surface, answer, 400);
        }
    }

    @Test
    void a_cursor_of_another_document_view_or_query_is_foreign_on_rest() {
        foreign(Surface.REST);
    }

    @Test
    void a_cursor_of_another_document_view_or_query_is_foreign_on_mcp() {
        foreign(Surface.MCP);
    }

    private static void foreign(Surface surface) {
        String document = paged("cursor-foreign-" + name(surface));
        String other = paged("cursor-foreign-other-" + name(surface));
        String cursor = cursor(surface, document, "fulldocument");

        foreign(surface, OutlineCalls.read(surface, other, "fulldocument", Optional.of(cursor)), "another document");
        foreign(surface, OutlineCalls.read(surface, document, "outline", Optional.of(cursor)), "another view");
        Response listed = given().queryParam("target", "document").queryParam("page_size", 1)
            .get(SectionCalls.FOLDER);
        String query = listed.jsonPath().getString("next_cursor");
        assertThat(query).as(listed.asString()).isNotBlank();
        foreign(surface, OutlineCalls.read(surface, document, "fulldocument", Optional.of(query)), "a query");
        foreign(surface, OutlineCalls.readIn(surface, "no-such-scope", "default", document, "fulldocument",
            Optional.of(cursor)), "a scope nobody sees: decided before the scope, as a query decides it (C1.3)");
        foreign(surface, OutlineCalls.readIn(surface, DatabaseResource.LOCKED, "default", document, "fulldocument",
            Optional.of(cursor)), "another scope");
    }

    @Test
    void a_cursor_of_another_tenant_or_folder_is_foreign_on_rest() {
        foreignTenantOrFolder(Surface.REST);
    }

    @Test
    void a_cursor_of_another_tenant_or_folder_is_foreign_on_mcp() {
        foreignTenantOrFolder(Surface.MCP);
    }

    /**
     * The service of a test serves one tenant and one folder, so the cursors of
     * another tenant and of another folder are written here in the form the
     * service writes, beside the one that differs from them in nothing but that
     * binding and is read.
     */
    private static void foreignTenantOrFolder(Surface surface) {
        String document = paged("cursor-foreign-bound-" + name(surface));
        String handedOut = cursor(surface, document, "fulldocument");
        UUID id = UUID.fromString(DatabaseResource.textAsRuntime(DatabaseResource.TENANT, DatabaseResource.WRITER,
            "SELECT id::text FROM document WHERE slug = '" + document + "' AND folder = 'default'"));
        Instant token = Instant.parse(SectionCalls.head(document).getString("conflict_token"));
        OutlineCursor own = new OutlineCursor(UUID.fromString(DatabaseResource.TENANT), SectionCalls.SCOPE, "default",
            document, id, Projection.FULLDOCUMENT, token, 4, "big-3");
        OutlineCalls.Answer read = OutlineCalls.read(surface, document, "fulldocument", Optional.of(own.write()));
        assertThat(read.refused()).as("the cursor with the bindings of the read is read: " + read.raw()).isFalse();
        assertThat(read.body().getList("fields.sections.slug")).containsExactly("big-4");

        OutlineCursor otherTenant = new OutlineCursor(UUID.fromString(DatabaseResource.OTHER_TENANT),
            SectionCalls.SCOPE, "default", document, id, Projection.FULLDOCUMENT, token, 4, "big-3");
        foreign(surface, OutlineCalls.read(surface, document, "fulldocument", Optional.of(otherTenant.write())),
            "another tenant");
        OutlineCursor otherFolder = new OutlineCursor(UUID.fromString(DatabaseResource.TENANT), SectionCalls.SCOPE,
            "reports", document, id, Projection.FULLDOCUMENT, token, 4, "big-3");
        foreign(surface, OutlineCalls.read(surface, document, "fulldocument", Optional.of(otherFolder.write())),
            "a cursor of another folder on this one");
        foreign(surface, OutlineCalls.readIn(surface, SectionCalls.SCOPE, "reports", document, "fulldocument",
            Optional.of(handedOut)), "this cursor on another folder, decided before the folder");
    }

    @Test
    void a_cursor_of_a_document_that_stood_at_the_same_address_before_is_foreign() {
        String document = paged("cursor-replaced");
        String cursor = cursor(Surface.REST, document, "fulldocument");
        DatabaseResource.execute("DELETE FROM documents.document WHERE slug = '" + document
            + "' AND folder = 'default' AND tenant_id = '" + DatabaseResource.TENANT + "'");
        paged(document);

        for (Surface surface : Surface.values()) {
            foreign(surface, OutlineCalls.read(surface, document, "fulldocument", Optional.of(cursor)),
                "another identity at the same address");
        }
    }

    @Test
    void a_write_in_place_between_two_pages_leaves_the_cursor_valid_and_shows_the_new_version_on_rest() {
        inPlace(Surface.REST);
    }

    @Test
    void a_write_in_place_between_two_pages_leaves_the_cursor_valid_and_shows_the_new_version_on_mcp() {
        inPlace(Surface.MCP);
    }

    private static void inPlace(Surface surface) {
        String document = paged("cursor-in-place-" + name(surface));
        String token = SectionCalls.head(document).getString("conflict_token");
        String cursor = cursor(surface, document, "fulldocument");
        String section = SectionCalls.section(document, "big-4").getString("conflict_token");
        Response written = SectionCalls.write(document, "big-4", section, Map.of("body", "z".repeat(HARD_BOUND)));
        assertThat(written.statusCode()).as(written.asString()).isEqualTo(200);
        assertThat(SectionCalls.head(document).getString("conflict_token")).as("the document's token stays")
            .isEqualTo(token);

        JsonPath second = OutlineCalls.page(surface, document, "fulldocument", Optional.of(cursor));

        assertThat(second.getList("fields.sections.slug")).containsExactly("big-4");
        assertThat(second.getLong("fields.sections[0].version")).isEqualTo(2);
        assertThat(second.getString("fields.sections[0].body")).isEqualTo("z".repeat(HARD_BOUND));
        assertThat(second.getLong("fields.remaining")).isZero();
    }

    @Test
    void a_section_laid_down_between_two_pages_makes_the_cursor_stale_on_rest() {
        String document = paged("cursor-laid-rest");
        String cursor = cursor(Surface.REST, document, "fulldocument");
        SectionCalls.laid(document, "late", "Late", "Late body");

        stale(Surface.REST, document, "fulldocument", cursor);
    }

    @Test
    void a_section_laid_down_between_two_pages_makes_the_cursor_stale_on_mcp() {
        String document = paged("cursor-laid-mcp");
        String cursor = cursor(Surface.MCP, document, "fulldocument");
        SectionCalls.laid(document, "late", "Late", "Late body");

        stale(Surface.MCP, document, "fulldocument", cursor);
    }

    @Test
    void a_section_removed_between_two_pages_makes_the_cursor_stale_on_rest() {
        removed(Surface.REST);
    }

    @Test
    void a_section_removed_between_two_pages_makes_the_cursor_stale_on_mcp() {
        removed(Surface.MCP);
    }

    private static void removed(Surface surface) {
        String document = paged("cursor-removed-" + name(surface));
        String cursor = cursor(surface, document, "fulldocument");
        String token = SectionCalls.section(document, "big-0").getString("conflict_token");
        Response removed = SectionCalls.remove(document, "big-0", token);
        assertThat(removed.statusCode()).as(removed.asString()).isEqualTo(200);

        stale(surface, document, "fulldocument", cursor);
    }

    @Test
    void the_order_edited_between_two_pages_of_the_outline_makes_the_cursor_stale_on_rest() {
        reordered(Surface.REST);
    }

    @Test
    void the_order_edited_between_two_pages_of_the_outline_makes_the_cursor_stale_on_mcp() {
        reordered(Surface.MCP);
    }

    private static void reordered(Surface surface) {
        String document = "cursor-order-" + name(surface);
        SectionCalls.document(document);
        List<String> order = new ArrayList<>();
        for (int i = 0; i <= 100; i++) {
            String slug = String.format("p%03d", i);
            SectionCalls.laid(document, slug, "Part " + i, "Body " + i);
            order.add(0, slug);
        }
        JsonPath first = OutlineCalls.page(surface, document, "outline", Optional.empty());
        assertThat(first.getLong("fields.remaining")).isEqualTo(1);
        Response edited = SectionCalls.edit(document, first.getString("conflict_token"), Map.of("order", order));
        assertThat(edited.statusCode()).as(edited.asString()).isEqualTo(200);

        stale(surface, document, "outline", first.getString("fields.next_cursor"));
    }

    @Test
    void the_fields_of_the_document_edited_between_two_pages_make_the_cursor_stale_on_rest() {
        edited(Surface.REST);
    }

    @Test
    void the_fields_of_the_document_edited_between_two_pages_make_the_cursor_stale_on_mcp() {
        edited(Surface.MCP);
    }

    private static void edited(Surface surface) {
        String document = paged("cursor-edited-" + name(surface));
        String cursor = cursor(surface, document, "fulldocument");
        Response edited = SectionCalls.edit(document, SectionCalls.head(document).getString("conflict_token"),
            Map.of("title", "Edited"));
        assertThat(edited.statusCode()).as(edited.asString()).isEqualTo(200);

        JsonPath refused = stale(surface, document, "fulldocument", cursor);
        assertThat(refused.getString("data.fields.title")).isEqualTo("Edited");
    }

    @Test
    void a_section_not_yet_handed_out_removed_between_two_pages_makes_the_cursor_stale_on_rest() {
        removedAhead(Surface.REST);
    }

    @Test
    void a_section_not_yet_handed_out_removed_between_two_pages_makes_the_cursor_stale_on_mcp() {
        removedAhead(Surface.MCP);
    }

    private static void removedAhead(Surface surface) {
        String document = paged("cursor-removed-ahead-" + name(surface));
        String cursor = cursor(surface, document, "fulldocument");
        String token = SectionCalls.section(document, "big-4").getString("conflict_token");
        Response removed = SectionCalls.remove(document, "big-4", token);
        assertThat(removed.statusCode()).as(removed.asString()).isEqualTo(200);

        stale(surface, document, "fulldocument", cursor);
    }

    @Test
    void after_goes_with_outline_fulldocument_and_refs_alone_and_refs_is_read_on_rest() {
        afterAlone(Surface.REST);
    }

    @Test
    void after_goes_with_outline_fulldocument_and_refs_alone_and_refs_is_read_on_mcp() {
        afterAlone(Surface.MCP);
    }

    private static void afterAlone(Surface surface) {
        String document = paged("cursor-after-" + name(surface));
        String cursor = cursor(surface, document, "fulldocument");

        invalid(surface, OutlineCalls.read(surface, document, "meta", Optional.of(cursor)), "after", "meta");
        invalid(surface, OutlineCalls.readSection(surface, document, "big-0", "meta",
            Optional.of(cursor)), "after", "meta on a section");
        invalid(surface, OutlineCalls.readSection(surface, document, "big-0", "body",
            Optional.of(cursor)), "after", "body on a section");
        for (String include : List.of("outline", "fulldocument")) {
            invalid(surface, OutlineCalls.readSection(surface, document, "big-0", include,
                Optional.empty()), "include", include + " on a section");
        }
        invalid(surface, OutlineCalls.read(surface, document, "body", Optional.empty()), "include",
            "body on a document");
        OutlineCalls.Answer refs = OutlineCalls.read(surface, document, "refs", Optional.empty());
        assertThat(refs.refused()).as("refs is read on a document address: " + refs.raw()).isFalse();
        assertThat(refs.body().getList("fields.edges")).as("a document whose sections name nothing has no edge")
            .isEmpty();
        assertThat(refs.body().getLong("fields.remaining")).isZero();
        OutlineCalls.Answer meta = OutlineCalls.read(surface, document, "meta", Optional.empty());
        assertThat(meta.refused()).as(meta.raw()).isFalse();
        assertThat(meta.body().getMap("fields").keySet()).as("meta reads the fields of the document, the platform "
                + "fields creator and contributor among them, and the values of a document without a schema version")
            .containsExactlyInAnyOrder("title", "purpose", "language", "existence", "version", "created_at",
                "updated_at", "creator", "contributor", "tags", "values");
        OutlineCalls.Answer body = OutlineCalls.readSection(surface, document, "big-0", "body",
            Optional.empty());
        assertThat(body.body().getString("fields.body")).hasSize(HARD_BOUND);
    }

    @Test
    void include_stays_required_for_a_read_of_a_document_on_rest() {
        includeRequired(Surface.REST);
    }

    @Test
    void include_stays_required_for_a_read_of_a_document_on_mcp() {
        includeRequired(Surface.MCP);
    }

    private static void includeRequired(Surface surface) {
        OutlineCalls.Answer missing = OutlineCalls.readWithoutInclude(surface,
            paged("cursor-include-" + name(surface)));
        assertThat(missing.refused()).as(missing.raw()).isTrue();
        assertThat(missing.reason()).as(missing.raw()).isEqualTo("ARGUMENT_MISSING");
        assertThat(missing.offenders()).containsExactly("include");
        statusOnRest(surface, missing, 400);
    }

    /** Lays down {@code slug} with five sections of 65536 bytes, two pages of the full document; answers its slug. */
    private static String paged(String slug) {
        SectionCalls.document(slug);
        for (int i = 0; i < 5; i++) {
            SectionCalls.laid(slug, "big-" + i, "Big " + i, String.valueOf((char) ('a' + i)).repeat(HARD_BOUND));
        }
        return slug;
    }

    /** The cursor of the second page of {@code include} of {@code document}. */
    private static String cursor(Surface surface, String document, String include) {
        JsonPath first = OutlineCalls.page(surface, document, include, Optional.empty());
        String cursor = first.getString("fields.next_cursor");
        assertThat(cursor).as("a second page follows").isNotBlank();
        return cursor;
    }

    /** That the read after {@code cursor} is refused as stale with the document as it stands; answers the refusal. */
    private static JsonPath stale(Surface surface, String document, String include, String cursor) {
        OutlineCalls.Answer answer = OutlineCalls.read(surface, document, include, Optional.of(cursor));
        assertThat(answer.refused()).as(answer.raw()).isTrue();
        assertThat(answer.reason()).as(answer.raw()).isEqualTo("CONFLICT_TOKEN_STALE");
        assertThat(answer.offenders()).as("a stale token names no argument").isNull();
        statusOnRest(surface, answer, 412);
        JsonPath standing = SectionCalls.head(document);
        assertThat(answer.body().getString("data.address")).isEqualTo(standing.getString("address"));
        assertThat(answer.body().getString("data.conflict_token")).isEqualTo(standing.getString("conflict_token"));
        assertThat(answer.body().getMap("data.fields")).as("the document as read with meta answers it")
            .isEqualTo(standing.getMap("fields"));
        return answer.body();
    }

    private static void foreign(Surface surface, OutlineCalls.Answer answer, String why) {
        assertThat(answer.refused()).as(why + ": " + answer.raw()).isTrue();
        assertThat(answer.reason()).as(why + ": " + answer.raw()).isEqualTo("CURSOR_FOREIGN");
        assertThat(answer.offenders()).as(why).containsExactly("after");
        statusOnRest(surface, answer, 400);
    }

    private static void invalid(Surface surface, OutlineCalls.Answer answer, String offender, String why) {
        assertThat(answer.reason()).as(why + ": " + answer.raw()).isEqualTo("ARGUMENT_INVALID");
        assertThat(answer.offenders()).as(why).containsExactly(offender);
        statusOnRest(surface, answer, 400);
    }

    private static void statusOnRest(Surface surface, OutlineCalls.Answer answer, int status) {
        if (surface == Surface.REST) {
            assertThat(answer.status()).as(answer.raw()).isEqualTo(status);
        }
    }

    private static String name(Surface surface) {
        return surface.name().toLowerCase(Locale.ROOT);
    }
}
