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
import io.restassured.specification.RequestSpecification;
import org.junit.jupiter.api.Test;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The edit of a document on REST and on MCP, against the running service and
 * PostgreSQL under the real roles, with the platform's read contract staged
 * (C22.3): the three outcomes of a write (REA-0001 S6) -- an effective change
 * raises the version and moves the time and the token, a change of nothing
 * moves none of them, a stale token changes nothing and is answered with what
 * holds (DEC-0041) -- the token required on both surfaces (C10.3), null as
 * absence (C7.4), the fields an edit does not change (REA-0001 S4, S6), and a
 * repeated idempotency key (C10.4).
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
class DocumentEditIT {

    private static final String FOLDER = "/api/" + DatabaseResource.VISIBLE + "/default";

    @Test
    void an_effective_edit_raises_the_version_and_moves_the_time_and_the_token() {
        JsonPath before = created("edit-effective");

        Response edited = edit("edit-effective", before.getString("conflict_token"),
            "{\"fields\":{\"title\":\"The new title\"}}");

        assertThat(edited.statusCode()).as(edited.asString()).isEqualTo(200);
        JsonPath after = edited.jsonPath();
        assertThat(after.getLong("fields.version")).isEqualTo(2);
        assertThat(after.getString("fields.title")).isEqualTo("The new title");
        assertThat(after.getString("fields.purpose")).as("a field left out stays").isEqualTo("A guide to begin with.");
        assertThat(after.getString("fields.updated_at")).isNotEqualTo(before.getString("fields.updated_at"));
        assertThat(after.getString("conflict_token")).isNotEqualTo(before.getString("conflict_token"));
        assertThat(after.getString("fields.created_at")).isEqualTo(before.getString("fields.created_at"));
        assertThat(edited.header("ETag")).isEqualTo("\"" + after.getString("conflict_token") + "\"");
        assertThat(read("edit-effective").getMap("fields")).isEqualTo(after.getMap("fields"));
        assertThat(DatabaseResource.asRuntime(DatabaseResource.TENANT, DatabaseResource.WRITER,
            "SELECT version FROM document WHERE slug = 'edit-effective'")).as("the version in the store").isEqualTo(2);
    }

    @Test
    void an_edit_on_mcp_sets_the_summary_and_the_document_reads_the_same_on_rest() {
        JsonPath before = created("edit-tool");

        Response edited = mcp("documents_edit", "{\"address\":\"documents://" + DatabaseResource.VISIBLE
            + "/default/edit-tool\",\"conflict_token\":\"" + before.getString("conflict_token") + "\",\"fields\":"
            + "{\"summary\":\"In short\"}}");

        assertThat(edited.jsonPath().getBoolean("result.isError")).as(edited.asString()).isFalse();
        assertThat(edited.jsonPath().getString("result.structuredContent.fields.summary")).isEqualTo("In short");
        assertThat(edited.jsonPath().getList("result.structuredContent.next.call")).containsExactly("documents_read");
        assertThat(read("edit-tool").getString("fields.summary")).isEqualTo("In short");
        assertThat(read("edit-tool").getLong("fields.version")).isEqualTo(2);
    }

    @Test
    void an_edit_that_changes_nothing_moves_neither_the_version_nor_the_time_nor_the_token() {
        JsonPath before = created("edit-nothing");
        String storedBefore = stored("edit-nothing");

        Response edited = edit("edit-nothing", before.getString("conflict_token"),
            "{\"fields\":{\"title\":\"The guide\",\"purpose\":\"A guide to begin with.\"}}");

        assertThat(edited.statusCode()).as(edited.asString()).isEqualTo(200);
        JsonPath after = read("edit-nothing");
        assertThat(after.getLong("fields.version")).isEqualTo(before.getLong("fields.version")).isEqualTo(1);
        assertThat(after.getString("fields.updated_at")).isEqualTo(before.getString("fields.updated_at"));
        assertThat(after.getString("conflict_token")).isEqualTo(before.getString("conflict_token"));
        assertThat(edited.jsonPath().getString("conflict_token")).isEqualTo(before.getString("conflict_token"));
        assertThat(stored("edit-nothing")).as("version, time and token in the store").isEqualTo(storedBefore);
    }

    @Test
    void an_edit_without_its_conflict_token_is_refused_on_both_surfaces() {
        created("edit-tokenless");

        Response rest = json().body("{\"fields\":{\"title\":\"New\"}}").patch(FOLDER + "/edit-tokenless");
        assertThat(rest.statusCode()).as(rest.asString()).isEqualTo(428);
        assertThat(rest.jsonPath().getString("reason")).isEqualTo("CONFLICT_TOKEN_MISSING");
        Response tool = mcp("documents_edit", "{\"address\":\"documents://" + DatabaseResource.VISIBLE
            + "/default/edit-tokenless\",\"fields\":{\"title\":\"New\"}}");
        assertThat(tool.jsonPath().getString("result.structuredContent.reason")).as(tool.asString())
            .isEqualTo("CONFLICT_TOKEN_MISSING");
        assertThat(read("edit-tokenless").getLong("fields.version")).isEqualTo(1);
    }

    @Test
    void an_edit_with_a_stale_token_changes_nothing_and_is_answered_with_what_holds() {
        JsonPath first = created("edit-stale");
        String read = first.getString("conflict_token");
        Response won = edit("edit-stale", read, "{\"fields\":{\"title\":\"Won\"}}");
        assertThat(won.statusCode()).as(won.asString()).isEqualTo(200);

        Response stale = edit("edit-stale", read, "{\"fields\":{\"title\":\"Lost\"}}");

        assertThat(stale.statusCode()).as(stale.asString()).isEqualTo(412);
        JsonPath refused = stale.jsonPath();
        assertThat(refused.getString("reason")).isEqualTo("CONFLICT_TOKEN_STALE");
        assertThat(refused.getString("data.attempted")).isEqualTo("edit");
        assertThat(refused.getString("data.address")).isEqualTo("documents://probe-documents/default/edit-stale");
        assertThat(refused.getString("data.conflict_token")).isEqualTo(won.jsonPath().getString("conflict_token"));
        assertThat(refused.getString("data.fields.title")).isEqualTo("Won");
        assertThat(refused.getString("data.service")).isEqualTo("documents");
        assertThat(refused.getList("data.next.call")).containsExactly("read");
        assertThat(read("edit-stale").getString("fields.title")).isEqualTo("Won");
        assertThat(read("edit-stale").getLong("fields.version")).isEqualTo(2);
    }

    @Test
    void a_null_summary_removes_nothing() {
        JsonPath first = created("edit-null");
        Response summed = edit("edit-null", first.getString("conflict_token"), "{\"fields\":{\"summary\":\"Kept\"}}");
        assertThat(summed.statusCode()).as(summed.asString()).isEqualTo(200);

        Response edited = edit("edit-null", summed.jsonPath().getString("conflict_token"),
            "{\"fields\":{\"title\":\"Retitled\",\"summary\":null}}");

        assertThat(edited.statusCode()).as(edited.asString()).isEqualTo(200);
        assertThat(read("edit-null").getString("fields.summary")).as("null is absent (C7.4)").isEqualTo("Kept");
        assertThat(read("edit-null").getString("fields.title")).isEqualTo("Retitled");
    }

    @Test
    void the_language_and_the_slug_are_no_arguments_of_an_edit_and_an_edit_names_at_least_one_field() {
        String token = created("edit-frozen").getString("conflict_token");

        Response language = edit("edit-frozen", token, "{\"fields\":{\"language\":\"de\"}}");
        assertThat(language.statusCode()).as(language.asString()).isEqualTo(400);
        assertThat(language.jsonPath().getString("reason")).isEqualTo("ARGUMENT_UNKNOWN");
        assertThat(language.jsonPath().getList("data.accepts"))
            .containsExactly("fields.title", "fields.purpose", "fields.summary", "fields.order");
        Response slug = edit("edit-frozen", token, "{\"slug\":\"renamed\",\"fields\":{\"title\":\"t\"}}");
        assertThat(slug.statusCode()).as(slug.asString()).isEqualTo(400);
        assertThat(slug.jsonPath().getString("reason")).isEqualTo("ARGUMENT_UNKNOWN");
        Response empty = edit("edit-frozen", token, "{\"fields\":{}}");
        assertThat(empty.statusCode()).as(empty.asString()).isEqualTo(400);
        assertThat(empty.jsonPath().getString("reason")).isEqualTo("ARGUMENT_MISSING");
        assertThat(empty.jsonPath().getList("data.offenders")).containsExactly("fields");
        assertThat(read("edit-frozen").getLong("fields.version")).isEqualTo(1);
        assertThat(read("edit-frozen").getString("fields.language")).isEqualTo("en");
    }

    @Test
    void a_repeated_idempotency_key_answers_the_first_edit_and_changes_nothing_twice() {
        String token = created("edit-repeat").getString("conflict_token");
        Response first = json().header("If-Match", "\"" + token + "\"").header("Idempotency-Key", "edit-repeat-1")
            .body("{\"fields\":{\"title\":\"Once\"}}").patch(FOLDER + "/edit-repeat");
        assertThat(first.statusCode()).as(first.asString()).isEqualTo(200);

        Response repeated = json().header("If-Match", "\"" + token + "\"").header("Idempotency-Key", "edit-repeat-1")
            .body("{\"fields\":{\"title\":\"Once\"}}").patch(FOLDER + "/edit-repeat");
        assertThat(repeated.statusCode()).as("the repeat answers the first result (C10.4): " + repeated.asString())
            .isEqualTo(200);
        assertThat(repeated.jsonPath().getString("conflict_token")).isEqualTo(first.jsonPath().getString(
            "conflict_token"));
        assertThat(read("edit-repeat").getLong("fields.version")).isEqualTo(2);

        Response other = json().header("If-Match", "\"" + token + "\"").header("Idempotency-Key", "edit-repeat-1")
            .body("{\"fields\":{\"title\":\"Twice\"}}").patch(FOLDER + "/edit-repeat");
        assertThat(other.statusCode()).as(other.asString()).isEqualTo(409);
        assertThat(other.jsonPath().getString("reason")).isEqualTo("IDEMPOTENCY_KEY_REUSED");
    }

    @Test
    void an_absent_document_answers_not_found_and_a_section_address_and_put_carry_no_edit() {
        Response absent = edit("edit-absent", "2026-12-14T06:00:00Z", "{\"fields\":{\"title\":\"t\"}}");
        assertThat(absent.statusCode()).as(absent.asString()).isEqualTo(404);
        String token = created("edit-sections").getString("conflict_token");
        Response section = json().header("If-Match", "\"" + token + "\"").body("{\"fields\":{\"title\":\"t\"}}")
            .patch(FOLDER + "/edit-sections/intro");
        assertThat(section.statusCode()).as(section.asString()).isEqualTo(405);
        assertThat(section.jsonPath().getList("data.accepts")).containsExactly("read", "write", "remove", "curate",
            "protect", "tag_attach", "tag_detach", "derive");
        Response tool = mcp("documents_edit", "{\"address\":\"documents://" + DatabaseResource.VISIBLE
            + "/default/edit-sections/intro\",\"conflict_token\":\"" + token + "\",\"fields\":{\"title\":\"t\"}}");
        assertThat(tool.jsonPath().getString("result.structuredContent.reason")).as(tool.asString())
            .isEqualTo("VERB_NOT_CARRIED");
        assertThat(tool.jsonPath().getList("result.structuredContent.data.accepts"))
            .containsExactly("documents_read", "documents_write", "documents_remove", "documents_curate",
                "documents_protect", "documents_tag_attach", "documents_tag_detach", "documents_derive");
        Response put = json().body("{\"fields\":{\"title\":\"t\"}}").put(FOLDER + "/edit-sections");
        assertThat(put.statusCode()).as(put.asString()).isEqualTo(405);
        assertThat(put.header("Allow")).isEqualTo("GET, PATCH, POST");
        assertThat(put.jsonPath().getList("data.accepts")).containsExactly("read", "edit", "trash", "tag_attach",
            "tag_detach", "derive", "raise");
    }

    /** Lays down a document and answers the answer of its create. */
    private static JsonPath created(String slug) {
        Response created = json().body("{\"slug\":\"" + slug + "\",\"fields\":{\"title\":\"The guide\",\"purpose\":"
            + "\"A guide to begin with.\",\"language\":\"en\"}}").post(FOLDER);
        assertThat(created.statusCode()).as(created.asString()).isEqualTo(201);
        return created.jsonPath();
    }

    private static Response edit(String slug, String token, String body) {
        return json().header("If-Match", "\"" + token + "\"").body(body).patch(FOLDER + "/" + slug);
    }

    private static JsonPath read(String slug) {
        Response read = given().queryParam("include", "meta").get(FOLDER + "/" + slug);
        assertThat(read.statusCode()).as(read.asString()).isEqualTo(200);
        return read.jsonPath();
    }

    /** Version, time and token as the store holds them. */
    private static String stored(String slug) {
        String stored = DatabaseResource.textAsRuntime(DatabaseResource.TENANT, DatabaseResource.WRITER,
            "SELECT version || '|' || updated_at::text || '|' || conflict_token::text FROM document WHERE slug = '"
                + slug + "'");
        assertThat(stored).as("the document " + slug + " in the store").isNotEmpty();
        return stored;
    }

    private static Response mcp(String tool, String arguments) {
        return json().body("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{\"name\":\"" + tool
            + "\",\"arguments\":" + arguments + "}}").post("/mcp");
    }

    private static RequestSpecification json() {
        return given().contentType("application/json");
    }
}
