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

import java.util.List;
import java.util.Locale;
import java.util.Optional;

import static ai.kumbuka.documents.contract.MoveCalls.address;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The read of a former address (REA-0001 A1; the concept of sections,
 * declarations and edges, section 13), on REST and on MCP, against the running
 * service and PostgreSQL under the real roles, with the platform's read
 * contract staged (C22.3): REST answers 308 with the path of the current
 * address and the query of the call under {@code Location}, and both surfaces
 * answer the redirect -- the former address, {@code current_address} as its
 * one field, no conflict token, and the read of the current address under
 * {@code next} -- for every {@code include}, with or without {@code after};
 * the rule of resolution: an object before a redirect, an exact section
 * redirect before the redirect of its document, which a section address under
 * no document follows; a redirect to an address where nothing stands answered
 * all the same; a redirect of another scope or tenant never read. No call of
 * this step moves a document, so the tests lay the redirects down as the
 * superuser; those of other scopes and of the other tenant are removed after
 * their test, since the schema guards count the rows of the other tenant.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
class FormerAddressReadIT {

    @Test
    void a_former_document_address_answers_the_redirect_for_every_include_on_rest() {
        formerDocument(Surface.REST);
    }

    @Test
    void a_former_document_address_answers_the_redirect_for_every_include_on_mcp() {
        formerDocument(Surface.MCP);
    }

    private static void formerDocument(Surface surface) {
        String former = "moved-from-" + name(surface);
        String current = "moved-to-" + name(surface);
        SectionCalls.document(former);
        SectionCalls.laid(former, "intro", "Intro", "Body");
        MoveCalls.move(former, current);

        for (String include : List.of("meta", "outline", "fulldocument", "refs")) {
            MoveCalls.Answer answer = MoveCalls.read(surface, former, include, Optional.empty());
            redirect(surface, answer, former, current, "include=" + include);
        }
        MoveCalls.Answer body = MoveCalls.read(surface, former + "/intro", "body", Optional.empty());
        redirect(surface, body, former + "/intro", current + "/intro", "include=body");
        assertThat(SectionCalls.section(current, "intro").getString("fields.slug")).isEqualTo("intro");
    }

    @Test
    void a_cursor_on_a_former_address_is_not_held_against_the_redirect_and_travels_in_the_location_on_rest() {
        cursor(Surface.REST);
    }

    @Test
    void a_cursor_on_a_former_address_is_not_held_against_the_redirect_on_mcp() {
        cursor(Surface.MCP);
    }

    /**
     * A cursor of the document's full document -- five bodies of 64 KiB, more
     * than one page holds --, read on its former address after the move.
     */
    private static void cursor(Surface surface) {
        String former = "moved-paged-" + name(surface);
        String current = "moved-paged-to-" + name(surface);
        SectionCalls.document(former);
        for (int i = 0; i < 5; i++) {
            SectionCalls.laid(former, "big-" + i, "Big " + i, String.valueOf((char) ('a' + i)).repeat(65_536));
        }
        String cursor = OutlineCalls.page(surface, former, "fulldocument", Optional.empty())
            .getString("fields.next_cursor");
        assertThat(cursor).as("a second page of the full document").isNotBlank();
        MoveCalls.move(former, current);

        MoveCalls.Answer answer = MoveCalls.read(surface, former, "fulldocument", Optional.of(cursor));

        redirect(surface, answer, former, current, "after a cursor");
        if (surface == Surface.REST) {
            assertThat(answer.location().orElseThrow()).as("the query travels with the location")
                .startsWith("/api/" + SectionCalls.SCOPE + "/default/" + current + "?")
                .contains("include=fulldocument").contains("after=");
        }
    }

    @Test
    void a_section_address_follows_its_own_redirect_before_that_of_its_document_on_rest() {
        sections(Surface.REST);
    }

    @Test
    void a_section_address_follows_its_own_redirect_before_that_of_its_document_on_mcp() {
        sections(Surface.MCP);
    }

    /** Rule 1c: under no document, the exact redirect of the section, else its document's, extended by its slug. */
    private static void sections(Surface surface) {
        String former = "moved-sections-" + name(surface);
        MoveCalls.redirect(former, "moved-sections-doc-" + name(surface));
        MoveCalls.redirect(former + "/kept", "moved-sections-own-" + name(surface) + "/elsewhere");

        redirect(surface, MoveCalls.read(surface, former + "/kept", "meta", Optional.empty()), former + "/kept",
            "moved-sections-own-" + name(surface) + "/elsewhere", "the exact redirect of the section");
        redirect(surface, MoveCalls.read(surface, former + "/other", "body", Optional.empty()), former + "/other",
            "moved-sections-doc-" + name(surface) + "/other", "the redirect of the document");
    }

    @Test
    void an_object_goes_before_a_redirect_of_its_address_on_rest() {
        objectFirst(Surface.REST);
    }

    @Test
    void an_object_goes_before_a_redirect_of_its_address_on_mcp() {
        objectFirst(Surface.MCP);
    }

    private static void objectFirst(Surface surface) {
        String standing = "moved-standing-" + name(surface);
        SectionCalls.document(standing);
        SectionCalls.laid(standing, "intro", "Intro", "Body");
        MoveCalls.redirect(standing, "moved-elsewhere-" + name(surface));
        MoveCalls.redirect(standing + "/intro", "moved-elsewhere-" + name(surface) + "/intro");

        MoveCalls.Answer document = MoveCalls.read(surface, standing, "meta", Optional.empty());
        assertThat(document.refused()).as(document.raw()).isFalse();
        assertThat(document.status()).as(document.raw()).isEqualTo(200);
        assertThat(document.body().getString("address")).isEqualTo(address(standing));
        assertThat(document.body().getString("conflict_token")).isNotBlank();
        MoveCalls.Answer section = MoveCalls.read(surface, standing + "/intro", "body", Optional.empty());
        assertThat(section.status()).as(section.raw()).isEqualTo(200);
        assertThat(section.body().getString("fields.body")).isEqualTo("Body");
    }

    @Test
    void a_redirect_to_an_address_where_nothing_stands_is_answered_all_the_same_on_rest() {
        nowhere(Surface.REST);
    }

    @Test
    void a_redirect_to_an_address_where_nothing_stands_is_answered_all_the_same_on_mcp() {
        nowhere(Surface.MCP);
    }

    private static void nowhere(Surface surface) {
        String former = "moved-nowhere-" + name(surface);
        String current = "moved-nowhere-to-" + name(surface);
        MoveCalls.redirect(former, current);

        redirect(surface, MoveCalls.read(surface, former, "meta", Optional.empty()), former, current,
            "nothing stands at the current address");
        MoveCalls.Answer there = MoveCalls.read(surface, current, "meta", Optional.empty());
        MoveCalls.refused(surface, there, "NOT_FOUND", 404);
    }

    @Test
    void a_redirect_of_another_scope_or_tenant_or_of_an_invisible_scope_is_never_read_on_rest() {
        foreign(Surface.REST);
    }

    @Test
    void a_redirect_of_another_scope_or_tenant_or_of_an_invisible_scope_is_never_read_on_mcp() {
        foreign(Surface.MCP);
    }

    /**
     * The same former address in the locked scope, which the writer sees, and
     * in the scope of the other tenant; and a redirect of the private scope of
     * the second member, which the writer does not see.
     */
    private static void foreign(Surface surface) {
        String former = "default/moved-foreign-" + name(surface);
        MoveCalls.redirect(DatabaseResource.TENANT, DatabaseResource.LOCKED_ID, former, "default/there");
        MoveCalls.redirect(DatabaseResource.OTHER_TENANT, DatabaseResource.OTHER_ID, former, "default/there");
        MoveCalls.redirect(DatabaseResource.TENANT, DatabaseResource.PRIVATE_ID, former, "default/there");
        try {
            MoveCalls.refused(surface, MoveCalls.read(surface, "moved-foreign-" + name(surface), "meta",
                Optional.empty()), "NOT_FOUND", 404);
            MoveCalls.refused(surface, MoveCalls.readIn(surface, DatabaseResource.PRIVATE, "moved-foreign-"
                + name(surface), "meta", Optional.empty()), "NOT_FOUND", 404);
            redirect(surface, MoveCalls.readIn(surface, DatabaseResource.LOCKED, "moved-foreign-" + name(surface),
                "meta", Optional.empty()), DatabaseResource.LOCKED, "moved-foreign-" + name(surface), "there",
                "the redirect of the locked scope in its own scope");
        } finally {
            MoveCalls.removeRedirects(former);
        }
    }

    /** That {@code answer} is the redirect from {@code former} to {@code current} in the folder default. */
    private static void redirect(Surface surface, MoveCalls.Answer answer, String former, String current,
                                 String why) {
        redirect(surface, answer, SectionCalls.SCOPE, former, current, why);
    }

    /**
     * That {@code answer} is the redirect from {@code former} to {@code current}
     * in the folder default of {@code scope}: on REST 308 with the path of the
     * current address under {@code Location}; on both surfaces the former
     * address, {@code current_address} as the one field, no conflict token, and
     * the read of the current address under {@code next}.
     */
    private static void redirect(Surface surface, MoveCalls.Answer answer, String scope, String former,
                                 String current, String why) {
        String currentAddress = "documents://" + scope + "/default/" + current;
        assertThat(answer.refused()).as(why + ": " + answer.raw()).isFalse();
        if (surface == Surface.REST) {
            assertThat(answer.status()).as(why + ": " + answer.raw()).isEqualTo(308);
            assertThat(answer.location()).as(why).isPresent();
            assertThat(answer.location().get()).as(why).startsWith("/api/" + scope + "/default/" + current + "?");
        } else {
            assertThat(answer.location()).as(why).isEmpty();
        }
        assertThat(answer.body().getString("address")).as(why)
            .isEqualTo("documents://" + scope + "/default/" + former);
        assertThat(answer.body().getMap("fields")).as(why).containsOnlyKeys("current_address");
        assertThat(answer.body().getString("fields.current_address")).as(why).isEqualTo(currentAddress);
        assertThat(answer.body().getMap("$")).as(why).doesNotContainKey("conflict_token");
        String read = surface == Surface.REST ? "read" : "documents_read";
        assertThat(MoveCalls.next(answer.body(), "next")).as(why).containsExactly(read + " " + currentAddress);
    }

    private static String name(Surface surface) {
        return surface.name().toLowerCase(Locale.ROOT);
    }
}
