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
import io.restassured.path.json.JsonPath;
import io.restassured.response.Response;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static ai.kumbuka.documents.contract.SectionCalls.address;
import static ai.kumbuka.documents.contract.SectionCalls.count;
import static ai.kumbuka.documents.contract.SectionCalls.document;
import static ai.kumbuka.documents.contract.SectionCalls.freeze;
import static ai.kumbuka.documents.contract.SectionCalls.head;
import static ai.kumbuka.documents.contract.SectionCalls.laid;
import static ai.kumbuka.documents.contract.SectionCalls.mcp;
import static ai.kumbuka.documents.contract.SectionCalls.read;
import static ai.kumbuka.documents.contract.SectionCalls.section;
import static ai.kumbuka.documents.contract.SectionCalls.storedDocument;
import static ai.kumbuka.documents.contract.SectionCalls.storedSection;
import static ai.kumbuka.documents.contract.SectionCalls.trash;
import static ai.kumbuka.documents.contract.SectionCalls.write;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The write of a section and the read of one, on REST and on MCP, against the
 * running service and PostgreSQL under the real roles, with the platform's
 * read contract staged (C22.3; REA-0001 S6, D7): a write on a free address
 * lays the section down at the end of the outline and moves the time and the
 * token of the document and not its version; a write in place has three
 * outcomes, each asserted on the version, the time and the token of the
 * section and of the document, in the answer and in the store; the bound of
 * the body and its Markdown; the conflict token; the locks of the trash, the
 * archive and the protection; the read with include meta and body; and the
 * edge a write lays down for an address in its body, and no attachment
 * reference for a link outside the form of an attachment path (the edges in
 * full are SectionEdgesIT's).
 *
 * <p>The tests set the trash, the archive and the protection as the migrator
 * bound to the tenant ({@code SectionCalls.trash}, {@code SectionCalls.freeze}),
 * past the verbs that set them, so that each test holds the write alone.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
class SectionWriteIT {

    @Test
    void a_write_on_a_free_address_lays_the_section_down_at_the_end_and_touches_the_document_but_not_its_version() {
        JsonPath before = document("write-free", "de");

        Response first = SectionCalls.write("write-free", "intro", null, Map.of("title", "Intro", "body",
            "Some *text*."));

        assertThat(first.statusCode()).as(first.asString()).isEqualTo(201);
        assertThat(first.header("Location")).isEqualTo(SectionCalls.FOLDER + "/write-free/intro");
        JsonPath laid = first.jsonPath();
        assertThat(laid.getString("address")).isEqualTo(address("write-free", "intro"));
        assertThat(laid.getString("fields.slug")).isEqualTo("intro");
        assertThat(laid.getString("fields.title")).isEqualTo("Intro");
        assertThat(laid.getLong("fields.ordinal")).isEqualTo(1);
        assertThat(laid.getLong("fields.size")).isEqualTo(12);
        assertThat(laid.getString("fields.language_effective")).as("the language of the document").isEqualTo("de");
        assertThat(laid.getString("fields.availability")).isEqualTo("active");
        assertThat(laid.getBoolean("fields.protected")).isFalse();
        assertThat(laid.getLong("fields.version")).isEqualTo(1);
        assertThat(laid.getMap("fields")).doesNotContainKeys("body", "valid_from", "valid_until");
        assertThat(first.header("ETag")).isEqualTo("\"" + laid.getString("conflict_token") + "\"");
        assertThat(laid.getList("next.call")).containsExactly("read");

        JsonPath after = head("write-free");
        assertThat(after.getLong("fields.version")).as("the version of the document stays").isEqualTo(1);
        assertThat(after.getString("fields.updated_at")).as("the time of the document moves")
            .isNotEqualTo(before.getString("fields.updated_at"));
        assertThat(after.getString("conflict_token")).as("the token of the document moves")
            .isNotEqualTo(before.getString("conflict_token"));

        JsonPath second = laid("write-free", "usage", "Usage", "More.");
        assertThat(second.getLong("fields.ordinal")).as("appended after the highest ordinal").isEqualTo(2);
        assertThat(section("write-free", "intro").getMap("fields")).isEqualTo(laid.getMap("fields"));
    }

    @Test
    void a_write_in_place_that_changes_nothing_moves_nothing_on_the_section_and_the_document() {
        document("write-nothing");
        String token = laid("write-nothing", "intro", "Intro", "Body").getString("conflict_token");
        String section = storedSection("write-nothing", "intro");
        String document = storedDocument("write-nothing");

        Response written = SectionCalls.write("write-nothing", "intro", token, Map.of("title", "Intro", "body",
            "Body"));

        assertThat(written.statusCode()).as(written.asString()).isEqualTo(200);
        assertThat(written.jsonPath().getLong("fields.version")).isEqualTo(1);
        assertThat(written.jsonPath().getString("conflict_token")).as("the token of the section").isEqualTo(token);
        assertThat(storedSection("write-nothing", "intro")).as("version, time and token of the section")
            .isEqualTo(section);
        assertThat(storedDocument("write-nothing")).as("version, time and token of the document").isEqualTo(document);
    }

    @Test
    void a_changed_body_moves_the_version_the_time_and_the_token_of_the_section_and_nothing_of_the_document() {
        document("write-body");
        JsonPath before = laid("write-body", "intro", "Intro", "Body");
        String document = storedDocument("write-body");

        Response written = SectionCalls.write("write-body", "intro", before.getString("conflict_token"),
            Map.of("body", "Another body"));

        assertThat(written.statusCode()).as(written.asString()).isEqualTo(200);
        JsonPath after = written.jsonPath();
        assertThat(after.getLong("fields.version")).as("version").isEqualTo(2);
        assertThat(after.getString("fields.updated_at")).as("time").isNotEqualTo(before.getString("fields.updated_at"));
        assertThat(after.getString("conflict_token")).as("token").isNotEqualTo(before.getString("conflict_token"));
        assertThat(after.getString("fields.title")).as("a field left out stays").isEqualTo("Intro");
        assertThat(read("write-body", "intro", "body").jsonPath().getString("fields.body")).isEqualTo("Another body");
        assertThat(storedDocument("write-body")).as("the document is untouched").isEqualTo(document);
    }

    @Test
    void a_changed_title_alone_moves_the_time_and_the_token_of_the_section_and_not_its_version() {
        document("write-title");
        JsonPath before = laid("write-title", "intro", "Intro", "Body");
        String document = storedDocument("write-title");

        Response written = SectionCalls.write("write-title", "intro", before.getString("conflict_token"),
            Map.of("title", "Another title"));

        assertThat(written.statusCode()).as(written.asString()).isEqualTo(200);
        JsonPath after = written.jsonPath();
        assertThat(after.getLong("fields.version")).as("version").isEqualTo(1);
        assertThat(after.getString("fields.updated_at")).as("time").isNotEqualTo(before.getString("fields.updated_at"));
        assertThat(after.getString("conflict_token")).as("token").isNotEqualTo(before.getString("conflict_token"));
        assertThat(after.getString("fields.title")).isEqualTo("Another title");
        assertThat(storedDocument("write-title")).as("the document is untouched").isEqualTo(document);
    }

    @Test
    void a_write_on_mcp_lays_down_and_writes_in_place_and_reads_the_same_on_rest() {
        document("write-tool");

        Response laid = mcp("documents_write", Map.of("address", address("write-tool", "intro"), "fields",
            Map.of("title", "Intro", "body", "Body")));
        assertThat(laid.jsonPath().getBoolean("result.isError")).as(laid.asString()).isFalse();
        assertThat(laid.jsonPath().getString("result.structuredContent.address"))
            .isEqualTo(address("write-tool", "intro"));
        assertThat(laid.jsonPath().getList("result.structuredContent.next.call")).containsExactly("documents_read");

        Response written = mcp("documents_write", Map.of("address", address("write-tool", "intro"), "conflict_token",
            laid.jsonPath().getString("result.structuredContent.conflict_token"), "fields",
            Map.of("body", "Changed")));
        assertThat(written.jsonPath().getBoolean("result.isError")).as(written.asString()).isFalse();
        assertThat(written.jsonPath().getLong("result.structuredContent.fields.version")).isEqualTo(2);

        Response tool = mcp("documents_read", Map.of("address", address("write-tool", "intro"), "include", "body"));
        assertThat(tool.jsonPath().getString("result.structuredContent.fields.body")).isEqualTo("Changed");
        assertThat(read("write-tool", "intro", "body").jsonPath().getMap("fields"))
            .isEqualTo(tool.jsonPath().getMap("result.structuredContent.fields"));
    }

    @Test
    void a_free_address_needs_title_and_body_and_a_token_sent_to_it_is_stale_and_lays_nothing_down() {
        document("write-needs");

        Response missing = SectionCalls.write("write-needs", "intro", null, Map.of("title", "Intro"));
        assertThat(missing.statusCode()).as(missing.asString()).isEqualTo(400);
        assertThat(missing.jsonPath().getString("reason")).isEqualTo("ARGUMENT_MISSING");
        assertThat(missing.jsonPath().getList("data.offenders")).containsExactly("fields.body");

        Response stale = SectionCalls.write("write-needs", "intro", "2026-12-14T06:00:00Z", Map.of("title", "Intro",
            "body", "Body"));
        assertThat(stale.statusCode()).as(stale.asString()).isEqualTo(412);
        assertThat(stale.jsonPath().getString("reason")).isEqualTo("CONFLICT_TOKEN_STALE");
        assertThat(stale.jsonPath().getString("data.address")).as("no section stands to answer with").isNull();

        Response tool = mcp("documents_write", Map.of("address", address("write-needs", "intro"), "conflict_token",
            "2026-12-14T06:00:00Z", "fields", Map.of("title", "Intro", "body", "Body")));
        assertThat(tool.jsonPath().getString("result.structuredContent.reason")).as(tool.asString())
            .isEqualTo("CONFLICT_TOKEN_STALE");
        assertThat(read("write-needs", "intro", "meta").statusCode()).as("nothing laid down").isEqualTo(404);
    }

    @Test
    void a_write_in_place_needs_its_token_and_a_stale_one_is_answered_with_the_section_as_it_stands() {
        document("write-token");
        String read = laid("write-token", "intro", "Intro", "Body").getString("conflict_token");
        Response won = SectionCalls.write("write-token", "intro", read, Map.of("body", "Won"));
        assertThat(won.statusCode()).as(won.asString()).isEqualTo(200);

        Response tokenless = SectionCalls.write("write-token", "intro", null, Map.of("body", "Lost"));
        assertThat(tokenless.statusCode()).as(tokenless.asString()).isEqualTo(428);
        assertThat(tokenless.jsonPath().getString("reason")).isEqualTo("CONFLICT_TOKEN_MISSING");

        Response stale = SectionCalls.write("write-token", "intro", read, Map.of("body", "Lost"));
        assertThat(stale.statusCode()).as(stale.asString()).isEqualTo(412);
        JsonPath refused = stale.jsonPath();
        assertThat(refused.getString("reason")).isEqualTo("CONFLICT_TOKEN_STALE");
        assertThat(refused.getString("data.attempted")).isEqualTo("write");
        assertThat(refused.getString("data.address")).isEqualTo(address("write-token", "intro"));
        assertThat(refused.getString("data.conflict_token")).isEqualTo(won.jsonPath().getString("conflict_token"));
        assertThat(refused.getLong("data.fields.version")).isEqualTo(2);
        assertThat(refused.getList("data.next.call")).containsExactly("read");
        assertThat(read("write-token", "intro", "body").jsonPath().getString("fields.body")).isEqualTo("Won");
    }

    @Test
    void a_body_of_65537_bytes_is_refused_and_one_of_65536_bytes_is_taken_whole() {
        document("write-size");
        String atTheBound = "ä".repeat(32_768);
        assertThat(atTheBound.getBytes(StandardCharsets.UTF_8)).hasSize(65_536);

        Response over = SectionCalls.write("write-size", "big", null, Map.of("title", "Big", "body",
            atTheBound + "a"));
        assertThat(over.statusCode()).as(over.asString()).isEqualTo(400);
        assertThat(over.jsonPath().getString("reason")).isEqualTo("BODY_OVERSIZE");
        assertThat(over.jsonPath().getList("data.offenders")).containsExactly("fields.body");
        assertThat(over.jsonPath().getString("message")).contains("65536");
        assertThat(read("write-size", "big", "meta").statusCode()).as("neither cut nor split: nothing laid down")
            .isEqualTo(404);
        assertThat(count("SELECT count(*) FROM section s JOIN document d ON d.id = s.document_id WHERE d.slug = "
            + "'write-size'")).isZero();

        Response tool = mcp("documents_write", Map.of("address", address("write-size", "big"), "fields",
            Map.of("title", "Big", "body", atTheBound + "a")));
        assertThat(tool.jsonPath().getString("result.structuredContent.reason")).isEqualTo("BODY_OVERSIZE");

        Response taken = SectionCalls.write("write-size", "big", null, Map.of("title", "Big", "body", atTheBound));
        assertThat(taken.statusCode()).as(taken.asString()).isEqualTo(201);
        assertThat(taken.jsonPath().getLong("fields.size")).isEqualTo(65_536);
        assertThat(read("write-size", "big", "body").jsonPath().getString("fields.body")).isEqualTo(atTheBound);
    }

    @Test
    void a_body_with_an_html_block_inline_html_or_a_control_character_is_refused_naming_the_violation() {
        document("write-markdown");
        Map<String, String> bodies = Map.of(
            "<div>\nA block.\n</div>\n", "The body holds a block of raw HTML, which a section does not take.",
            "Some <span>inline</span> HTML.", "The body holds raw HTML within a line, which a section does not take.",
            "A bell \u0007 here.", "The body holds a control character other than tab, line feed and carriage "
                + "return.");
        for (Map.Entry<String, String> body : bodies.entrySet()) {
            Response refused = SectionCalls.write("write-markdown", "intro", null, Map.of("title", "Intro", "body",
                body.getKey()));
            assertThat(refused.statusCode()).as(refused.asString()).isEqualTo(400);
            assertThat(refused.jsonPath().getString("reason")).isEqualTo("BODY_MALFORMED");
            assertThat(refused.jsonPath().getList("data.offenders")).containsExactly("fields.body");
            assertThat(refused.jsonPath().getString("message")).isEqualTo(body.getValue());
        }
        Response tool = mcp("documents_write", Map.of("address", address("write-markdown", "intro"), "fields",
            Map.of("title", "Intro", "body", "<script>x()</script>\n")));
        assertThat(tool.jsonPath().getString("result.structuredContent.reason")).isEqualTo("BODY_MALFORMED");
        assertThat(read("write-markdown", "intro", "meta").statusCode()).as("nothing laid down").isEqualTo(404);

        Response markdown = SectionCalls.write("write-markdown", "intro", null, Map.of("title", "Intro", "body",
            "# A table\r\n\r\n| a | b |\n|---|---|\n| 1 | 2 |\n\n\tcode and a < b\n"));
        assertThat(markdown.statusCode()).as(markdown.asString()).isEqualTo(201);
    }

    @Test
    void a_trashed_document_an_archived_and_a_protected_section_take_no_write_on_either_surface() {
        document("write-frozen");
        String token = laid("write-frozen", "intro", "Intro", "Body").getString("conflict_token");

        freeze("write-frozen", "intro", "availability = 'archived'");
        refusedTransition(SectionCalls.write("write-frozen", "intro", token, Map.of("body", "x")));
        freeze("write-frozen", "intro", "availability = 'active', protected = true");
        refusedTransition(SectionCalls.write("write-frozen", "intro", token, Map.of("body", "x")));
        Response tool = mcp("documents_write", Map.of("address", address("write-frozen", "intro"), "conflict_token",
            token, "fields", Map.of("body", "x")));
        assertThat(tool.jsonPath().getString("result.structuredContent.reason")).isEqualTo("TRANSITION_REFUSED");
        freeze("write-frozen", "intro", "protected = false");
        trash("write-frozen");
        refusedTransition(SectionCalls.write("write-frozen", "intro", token, Map.of("body", "x")));
        refusedTransition(SectionCalls.write("write-frozen", "other", null, Map.of("title", "t", "body", "b")));

        assertThat(count("SELECT s.version FROM section s JOIN document d ON d.id = s.document_id WHERE d.slug = "
            + "'write-frozen' AND s.slug = 'intro'")).as("nothing written").isEqualTo(1);
        assertThat(count("SELECT count(*) FROM section s JOIN document d ON d.id = s.document_id WHERE d.slug = "
            + "'write-frozen'")).as("nothing laid down").isEqualTo(1);
    }

    @Test
    void a_write_lays_down_an_edge_for_an_address_and_no_attachment_reference_for_a_link_of_another_form() {
        document("write-links");
        laid("write-links", "intro", "Intro", "See [the guide](documents://probe-documents/default/write-free) and "
            + "![a picture](attachment://sha256/" + "a".repeat(64) + ").");

        assertThat(count("SELECT count(*) FROM edge e JOIN section s ON s.id = e.section_id JOIN document d ON "
            + "d.id = s.document_id WHERE d.slug = 'write-links' AND e.target_address = "
            + "'documents://probe-documents/default/write-free'")).as("the address in the body").isEqualTo(1);
        assertThat(count("SELECT count(*) FROM edge e JOIN section s ON s.id = e.section_id JOIN document d ON "
            + "d.id = s.document_id WHERE d.slug = 'write-links'")).as("and no other").isEqualTo(1);
        assertThat(count("SELECT count(*) FROM attachment_reference r JOIN section s ON s.id = r.section_id JOIN "
            + "document d ON d.id = s.document_id WHERE d.slug = 'write-links'")).isZero();
    }

    @Test
    void a_repeated_idempotency_key_answers_the_first_write() {
        document("write-repeat");
        Response first = SectionCalls.json().header("Idempotency-Key", "write-repeat-1")
            .body(SectionCalls.text(Map.of("fields", Map.of("title", "Once", "body", "Body"))))
            .put(SectionCalls.FOLDER + "/write-repeat/intro");
        assertThat(first.statusCode()).as(first.asString()).isEqualTo(201);

        Response repeated = SectionCalls.json().header("Idempotency-Key", "write-repeat-1")
            .body(SectionCalls.text(Map.of("fields", Map.of("title", "Once", "body", "Body"))))
            .put(SectionCalls.FOLDER + "/write-repeat/intro");
        assertThat(repeated.statusCode()).as("the repeat answers the first result (C10.4): " + repeated.asString())
            .isEqualTo(201);
        assertThat(repeated.jsonPath().getString("conflict_token"))
            .isEqualTo(first.jsonPath().getString("conflict_token"));

        Response other = SectionCalls.json().header("Idempotency-Key", "write-repeat-1")
            .body(SectionCalls.text(Map.of("fields", Map.of("title", "Twice", "body", "Body"))))
            .put(SectionCalls.FOLDER + "/write-repeat/intro");
        assertThat(other.statusCode()).as(other.asString()).isEqualTo(409);
        assertThat(other.jsonPath().getString("reason")).isEqualTo("IDEMPOTENCY_KEY_REUSED");
    }

    @Test
    void a_section_is_read_with_meta_and_with_body_and_an_absent_one_is_not_found() {
        document("write-read");
        laid("write-read", "intro", "Intro", "Body");

        JsonPath meta = section("write-read", "intro");
        assertThat(meta.getMap("fields").keySet()).containsExactlyInAnyOrder("slug", "title", "ordinal", "size",
            "language_effective", "availability", "protected", "existence", "version", "created_at", "updated_at",
            "creator", "contributor", "tags", "values");
        assertThat(meta.getMap("fields.values")).as("a section of a document without a schema version holds none")
            .isEmpty();
        assertThat(meta.getString("conflict_token")).isNotBlank();
        JsonPath body = read("write-read", "intro", "body").jsonPath();
        assertThat(body.getString("fields.body")).isEqualTo("Body");
        assertThat(body.getString("conflict_token")).isEqualTo(meta.getString("conflict_token"));

        Response absent = read("write-read", "absent", "meta");
        assertThat(absent.statusCode()).as(absent.asString()).isEqualTo(404);
        assertThat(absent.jsonPath().getString("reason")).isEqualTo("NOT_FOUND");
        assertThat(read("write-absent-document", "intro", "meta").statusCode()).isEqualTo(404);
        Response documentBody = read("write-read", null, "body");
        assertThat(documentBody.statusCode()).as("a document is read with meta alone in this step: "
            + documentBody.asString()).isEqualTo(400);
        assertThat(documentBody.jsonPath().getList("data.offenders")).containsExactly("include");
        for (String include : List.of("outline", "fulldocument")) {
            Response whole = read("write-read", null, include);
            assertThat(whole.statusCode()).as("a document is read as its " + include + ": " + whole.asString())
                .isEqualTo(200);
            assertThat(whole.jsonPath().getList("fields.sections.slug")).as(include).containsExactly("intro");
            Response onSection = read("write-read", "intro", include);
            assertThat(onSection.statusCode()).as("a section is not read as its " + include + ": "
                + onSection.asString()).isEqualTo(400);
            assertThat(onSection.jsonPath().getList("data.offenders")).as(include).containsExactly("include");
        }
    }

    @Test
    void the_address_of_a_write_names_a_section_on_mcp_and_rest() {
        document("write-address");
        Response truncated = mcp("documents_write", Map.of("address", "documents://" + SectionCalls.SCOPE
            + "/default/write-address", "fields", Map.of("title", "t", "body", "b")));
        assertThat(truncated.jsonPath().getString("result.structuredContent.reason")).isEqualTo("ADDRESS_TRUNCATED");
        assertThat(truncated.jsonPath().getList("result.structuredContent.data.accepts"))
            .containsExactly("documents_read", "documents_edit", "documents_trash", "documents_tag_attach",
                "documents_tag_detach", "documents_derive", "documents_raise");
        Response put = SectionCalls.json().body(SectionCalls.text(Map.of("fields", Map.of("title", "t"))))
            .put(SectionCalls.FOLDER + "/write-address");
        assertThat(put.statusCode()).as("a document path carries no write: " + put.asString()).isEqualTo(405);
        Response patch = SectionCalls.json().body(SectionCalls.text(Map.of("fields", Map.of("title", "t"))))
            .patch(SectionCalls.FOLDER + "/write-address/intro");
        assertThat(patch.statusCode()).as(patch.asString()).isEqualTo(405);
        assertThat(patch.header("Allow")).isEqualTo("GET, PUT, POST");
        assertThat(patch.jsonPath().getList("data.accepts")).containsExactly("read", "write", "remove", "curate",
            "protect", "tag_attach", "tag_detach", "derive");
        assertThat(SectionCalls.write("write-absent", "intro", null, Map.of("title", "t", "body", "b")).statusCode())
            .as("a section of an absent document").isEqualTo(404);
    }

    private static void refusedTransition(Response refused) {
        assertThat(refused.statusCode()).as(refused.asString()).isEqualTo(409);
        assertThat(refused.jsonPath().getString("reason")).isEqualTo("TRANSITION_REFUSED");
        assertThat(refused.jsonPath().getString("data.attempted")).isEqualTo("write");
    }
}
