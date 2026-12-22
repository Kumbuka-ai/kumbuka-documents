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
import io.restassured.response.Response;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static ai.kumbuka.documents.contract.LifecycleCalls.documentRow;
import static ai.kumbuka.documents.contract.LifecycleCalls.sectionRow;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@code tag_attach} and {@code tag_detach} on REST and on MCP, against the
 * running service and PostgreSQL under the real roles, with the platform's two
 * read contracts staged (C22.3; ADR-0054, REA-0001 A2): a tag the scope
 * declares attached to a document and to a section, each for itself and
 * neither inheriting from the other; a repeat writes nothing; a detach deletes
 * the one row and a repeat of it writes nothing; neither call moves the
 * version, the time or the conflict token of the document or the section
 * (ADR-0054 C16) or spends a row of the idempotency register; the answer is
 * the object as a read with {@code include=meta} shows it, under its
 * {@code ETag}; a withdrawn tag stays readable and is detached like any other
 * (ADR-0054 C12, C13); two attaches of one token at the same moment both
 * answer and lay down one row; and the remove of a section and the emptying of
 * the trash take the attachments the verb laid down with them.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
class TaggingIT {

    private static final int ROUNDS = 6;
    private static final ExecutorService CALLERS = Executors.newFixedThreadPool(2);

    @AfterAll
    static void stopTheCallers() {
        CALLERS.shutdownNow();
    }

    @Test
    void attach_and_detach_on_a_document_and_a_section_on_both_surfaces() {
        TagCalls.declared("tagging-alpha", "tagging-zeta");
        for (Surface surface : Surface.values()) {
            String document = "tagging-" + surface.name().toLowerCase();
            String section = document + "/intro";
            SectionCalls.document(document);
            SectionCalls.laid(document, "intro", "Intro", "Body.");
            String documentBefore = documentRow(document);
            String sectionBefore = sectionRow(document, "intro");
            long keys = TagCalls.keys();

            MoveCalls.Answer first = TagCalls.tagged(surface, TagCalls.attach(surface, document, "tagging-zeta"),
                List.of("tagging-zeta"));
            MoveCalls.Answer second = TagCalls.tagged(surface, TagCalls.attach(surface, document, "tagging-alpha"),
                List.of("tagging-alpha", "tagging-zeta"));
            assertThat(second.body().getString("address")).isEqualTo(MoveCalls.address(document));
            assertThat(second.body().getMap("fields")).as("the answer is the document as a read shows it")
                .isEqualTo(MoveCalls.read(surface, document, "meta", Optional.empty()).body()
                    .getMap("fields"));
            assertThat(second.body().getString("conflict_token")).as("the token of the document stays")
                .isEqualTo(first.body().getString("conflict_token"));
            TagCalls.tagged(surface, TagCalls.attach(surface, document, "tagging-alpha"),
                List.of("tagging-alpha", "tagging-zeta"));
            assertThat(TagCalls.onDocument(document)).as("a repeat writes nothing").isEqualTo(2);

            MoveCalls.Answer onSection = TagCalls.tagged(surface, TagCalls.attach(surface, section, "tagging-zeta"),
                List.of("tagging-zeta"));
            assertThat(onSection.body().getString("address")).isEqualTo(MoveCalls.address(section));
            assertThat(onSection.body().getString("fields.body")).as("the answer reads the section as meta does")
                .isNull();
            assertThat(TagCalls.onSection(document, "intro")).isEqualTo(1);
            assertThat(SectionCalls.head(document).getList("fields.tags")).as("the document takes nothing of its "
                + "section").containsExactly("tagging-alpha", "tagging-zeta");
            assertThat(SectionCalls.section(document, "intro").getList("fields.tags")).as("the section takes "
                + "nothing of its document").containsExactly("tagging-zeta");

            TagCalls.tagged(surface, TagCalls.detach(surface, document, "tagging-alpha"), List.of("tagging-zeta"));
            String afterDetach = TagCalls.attachments();
            TagCalls.tagged(surface, TagCalls.detach(surface, document, "tagging-alpha"), List.of("tagging-zeta"));
            assertThat(TagCalls.attachments()).as("a detach of a tag the object lacks writes nothing")
                .isEqualTo(afterDetach);
            TagCalls.tagged(surface, TagCalls.detach(surface, section, "tagging-zeta"), List.of());
            assertThat(TagCalls.onSection(document, "intro")).isZero();
            assertThat(SectionCalls.head(document).getList("fields.tags")).as("the detach from the section leaves "
                + "the document's tag").containsExactly("tagging-zeta");

            assertThat(documentRow(document)).as("version, time and token of the document stay")
                .isEqualTo(documentBefore);
            assertThat(sectionRow(document, "intro")).as("version, time and token of the section stay")
                .isEqualTo(sectionBefore);
            assertThat(TagCalls.keys()).as("no row of the idempotency register").isEqualTo(keys);
        }
    }

    @Test
    void the_rest_answer_carries_the_conflict_token_as_its_etag_and_reads_no_header_of_a_write() {
        TagCalls.declared("tagging-etag");
        SectionCalls.document("tagging-etag");
        String token = SectionCalls.head("tagging-etag").getString("conflict_token");
        Response attached = SectionCalls.json().header("If-Match", "\"2020-01-01T00:00:00Z\"")
            .header("Idempotency-Key", "tagging-etag-key").body("{\"tag\":\"tagging-etag\"}")
            .post(SectionCalls.FOLDER + "/tagging-etag:tag_attach");

        assertThat(attached.statusCode()).as("a stale If-Match is not read: " + attached.asString()).isEqualTo(200);
        assertThat(attached.header("ETag")).isEqualTo("\"" + token + "\"");
        assertThat(attached.jsonPath().getString("conflict_token")).isEqualTo(token);
        assertThat(SectionCalls.count("SELECT count(*) FROM idempotency_key WHERE key = 'tagging-etag-key'"))
            .as("an Idempotency-Key sent along is not spent").isZero();
        Response detached = SectionCalls.json().header("Idempotency-Key", "tagging-etag-key")
            .body("{\"tag\":\"tagging-etag\"}").post(SectionCalls.FOLDER + "/tagging-etag:tag_detach");
        assertThat(detached.statusCode()).as(detached.asString()).isEqualTo(200);
        assertThat(detached.header("ETag")).isEqualTo("\"" + token + "\"");
        assertThat(detached.jsonPath().getList("fields.tags")).isEmpty();
    }

    @Test
    void a_withdrawn_tag_stays_readable_and_is_detached_like_any_other() {
        TagCalls.declared("tagging-fading");
        SectionCalls.document("tagging-fading");
        SectionCalls.laid("tagging-fading", "intro", "Intro", "Body.");
        for (String path : List.of("tagging-fading", "tagging-fading/intro")) {
            TagCalls.tagged(Surface.REST, TagCalls.attach(Surface.REST, path, "tagging-fading"),
                List.of("tagging-fading"));
        }
        DatabaseResource.declare(DatabaseResource.VISIBLE_ID, "tagging-fading", "withdrawn");

        assertThat(SectionCalls.head("tagging-fading").getList("fields.tags")).as("read like any other")
            .containsExactly("tagging-fading");
        assertThat(SectionCalls.section("tagging-fading", "intro").getList("fields.tags"))
            .containsExactly("tagging-fading");
        TagCalls.tagged(Surface.MCP, TagCalls.detach(Surface.MCP, "tagging-fading", "tagging-fading"), List.of());
        TagCalls.tagged(Surface.REST, TagCalls.detach(Surface.REST, "tagging-fading/intro", "tagging-fading"),
            List.of());
        assertThat(TagCalls.onDocument("tagging-fading") + TagCalls.onSection("tagging-fading", "intro")).isZero();
    }

    @Test
    void an_inactive_and_an_expired_section_take_a_tag() {
        TagCalls.declared("tagging-quiet");
        SectionCalls.document("tagging-quiet");
        for (String section : List.of("inactive", "expired")) {
            SectionCalls.laid("tagging-quiet", section, "Part", "Body.");
        }
        SectionCalls.freeze("tagging-quiet", "inactive", "availability = 'inactive'");
        SectionCalls.freeze("tagging-quiet", "expired", "valid_until = '2020-01-01T00:00:00Z'");
        assertThat(SectionCalls.section("tagging-quiet", "expired").getString("fields.availability"))
            .isEqualTo("expired");
        for (String section : List.of("inactive", "expired")) {
            TagCalls.tagged(Surface.REST, TagCalls.attach(Surface.REST, "tagging-quiet/" + section, "tagging-quiet"),
                List.of("tagging-quiet"));
            TagCalls.tagged(Surface.MCP, TagCalls.detach(Surface.MCP, "tagging-quiet/" + section, "tagging-quiet"),
                List.of());
        }
    }

    @Test
    void two_attaches_of_one_token_at_the_same_moment_both_answer_and_lay_down_one_row() throws Exception {
        TagCalls.declared("tagging-race");
        for (int round = 0; round < ROUNDS; round++) {
            String document = "tagging-race-" + round;
            SectionCalls.document(document);
            SectionCalls.laid(document, "intro", "Intro", "Body.");
            for (String path : List.of(document, document + "/intro")) {
                List<MoveCalls.Answer> answers = together(path);
                for (MoveCalls.Answer answer : answers) {
                    assertThat(answer.refused()).as(path + ": " + answer.raw()).isFalse();
                    assertThat(answer.body().getList("fields.tags")).containsExactly("tagging-race");
                }
            }
            assertThat(TagCalls.onDocument(document)).as("one row on the document").isEqualTo(1);
            assertThat(TagCalls.onSection(document, "intro")).as("one row on the section").isEqualTo(1);
        }
    }

    @Test
    void the_remove_of_a_section_takes_the_attachments_the_verb_laid_down() {
        TagCalls.declared("tagging-removed");
        SectionCalls.document("tagging-removed");
        String token = SectionCalls.laid("tagging-removed", "intro", "Intro", "Body.").getString("conflict_token");
        TagCalls.tagged(Surface.REST, TagCalls.attach(Surface.REST, "tagging-removed/intro", "tagging-removed"),
            List.of("tagging-removed"));
        TagCalls.tagged(Surface.REST, TagCalls.attach(Surface.REST, "tagging-removed", "tagging-removed"),
            List.of("tagging-removed"));
        assertThat(TagCalls.onSection("tagging-removed", "intro")).isEqualTo(1);

        Response removed = SectionCalls.remove("tagging-removed", "intro", token);

        assertThat(removed.statusCode()).as(removed.asString()).isEqualTo(200);
        assertThat(removed.jsonPath().getList("fields.tags")).as("the answer is the document, with its own tag")
            .containsExactly("tagging-removed");
        assertThat(SectionCalls.count("SELECT count(*) FROM tag_attachment WHERE token = 'tagging-removed' AND "
            + "section_id IS NOT NULL")).as("the section took its attachment with it").isZero();
        assertThat(TagCalls.onDocument("tagging-removed")).as("the document keeps its own").isEqualTo(1);
        assertThat(SectionCalls.laid("tagging-removed", "intro", "Intro", "Again.").getList("fields.tags"))
            .as("a section laid down on the freed address carries nothing").isEmpty();
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER,
        augmentors = CallerPermissions.class)
    @OidcSecurity(claims = @Claim(key = "azp", value = WithoutRealm.CONSOLE))
    void the_emptying_of_the_trash_takes_the_attachments_the_verb_laid_down() {
        TagCalls.declared("tagging-emptied");
        SectionCalls.document("tagging-emptied");
        SectionCalls.laid("tagging-emptied", "intro", "Intro", "Body.");
        for (String path : List.of("tagging-emptied", "tagging-emptied/intro")) {
            TagCalls.tagged(Surface.MCP, TagCalls.attach(Surface.MCP, path, "tagging-emptied"),
                List.of("tagging-emptied"));
        }
        String id = AdministrationCalls.id("tagging-emptied");
        assertThat(AdministrationCalls.counted(id)).as("the document, its section and two attachments")
            .isEqualTo("1|1|2|0|0");
        LifecycleCalls.answered(Surface.REST, LifecycleCalls.trash(Surface.REST, "tagging-emptied",
            SectionCalls.head("tagging-emptied").getString("conflict_token")));
        assertThat(SectionCalls.head("tagging-emptied").getList("fields.tags")).as("a document in the trash "
            + "reads its tags").containsExactly("tagging-emptied");

        MoveCalls.Answer emptied = AdministrationCalls.empty(List.of("tagging-emptied"));

        assertThat(emptied.status()).as(emptied.raw()).isEqualTo(200);
        assertThat(AdministrationCalls.counted(id)).as("the emptying takes both attachments with the document")
            .isEqualTo("0|0|0|0|0");
        assertThat(SectionCalls.count("SELECT count(*) FROM tag_attachment WHERE token = 'tagging-emptied'"))
            .isZero();
    }

    /** The answers of two attaches of {@code tagging-race} on {@code path}, released together. */
    private static List<MoveCalls.Answer> together(String path) throws Exception {
        CyclicBarrier start = new CyclicBarrier(2);
        List<Future<MoveCalls.Answer>> running = new ArrayList<>();
        for (Surface surface : List.of(Surface.REST, Surface.MCP)) {
            running.add(CALLERS.submit(() -> {
                start.await(10, TimeUnit.SECONDS);
                return TagCalls.attach(surface, path, "tagging-race");
            }));
        }
        List<MoveCalls.Answer> answers = new ArrayList<>();
        for (Future<MoveCalls.Answer> answer : running) {
            answers.add(answer.get(30, TimeUnit.SECONDS));
        }
        return answers;
    }
}
