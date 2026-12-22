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

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The two calls of the document, create and read, on REST and on MCP, against
 * the running service and PostgreSQL under the real roles, with the platform's
 * read contract staged (C22.3): the answer in the envelope of the contract
 * (C6.1), the same document on both surfaces, and the address of a first
 * document still answering it after a second create on it was refused.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
class DocumentVerbsIT {

    private static final String FOLDER = "/api/" + DatabaseResource.VISIBLE + "/default";

    @Test
    void a_document_created_on_rest_is_read_on_rest_and_on_mcp() {
        Response created = given().contentType("application/json").header("Idempotency-Key", "verbs-1")
            .body(body("verbs-guide", "The guide")).post(FOLDER);

        assertThat(created.statusCode()).as(created.asString()).isEqualTo(201);
        JsonPath answer = created.jsonPath();
        assertThat(answer.getString("address")).isEqualTo("documents://probe-documents/default/verbs-guide");
        assertThat(answer.getString("fields.title")).isEqualTo("The guide");
        assertThat(answer.getString("fields.purpose")).isEqualTo("A guide to begin with.");
        assertThat(answer.getString("fields.language")).isEqualTo("en");
        assertThat(answer.getString("fields.existence")).isEqualTo("live");
        assertThat(answer.getLong("fields.version")).isEqualTo(1);
        assertThat(answer.getMap("fields")).doesNotContainKey("summary");
        assertThat(answer.getString("conflict_token")).isNotBlank();
        assertThat(created.header("ETag")).isEqualTo("\"" + answer.getString("conflict_token") + "\"");
        assertThat(answer.getList("next.call")).containsExactly("read");

        Response read = given().queryParam("include", "meta").get(FOLDER + "/verbs-guide");
        assertThat(read.statusCode()).as(read.asString()).isEqualTo(200);
        assertThat(read.jsonPath().getString("address")).isEqualTo(answer.getString("address"));
        assertThat(read.jsonPath().getString("conflict_token")).isEqualTo(answer.getString("conflict_token"));
        assertThat(read.jsonPath().getMap("fields")).isEqualTo(answer.getMap("fields"));

        Response tool = mcp("documents_read", "{\"address\":\"" + answer.getString("address")
            + "\",\"include\":\"meta\"}");
        assertThat(tool.jsonPath().getBoolean("result.isError")).as(tool.asString()).isFalse();
        assertThat(tool.jsonPath().getString("result.structuredContent.address"))
            .isEqualTo(answer.getString("address"));
        assertThat(tool.jsonPath().getList("result.structuredContent.next.call")).containsExactly("documents_read");

        Response repeated = given().contentType("application/json").header("Idempotency-Key", "verbs-1")
            .body(body("verbs-guide", "The guide")).post(FOLDER);
        assertThat(repeated.statusCode()).as("a repeated key answers the first result (C10.4): " + repeated.asString())
            .isEqualTo(201);
        assertThat(repeated.jsonPath().getString("conflict_token")).isEqualTo(answer.getString("conflict_token"));
    }

    @Test
    void a_document_created_on_mcp_is_read_on_rest() {
        Response created = mcp("documents_create", "{\"scope\":\"" + DatabaseResource.VISIBLE + "\",\"folder\":"
            + "\"default\",\"slug\":\"verbs-tool\",\"fields\":{\"title\":\"Made by a tool\",\"purpose\":\"p\","
            + "\"language\":\"de-CH\"}}");

        assertThat(created.jsonPath().getBoolean("result.isError")).as(created.asString()).isFalse();
        assertThat(created.jsonPath().getString("result.structuredContent.address"))
            .isEqualTo("documents://probe-documents/default/verbs-tool");
        Response read = given().queryParam("include", "meta").get(FOLDER + "/verbs-tool");
        assertThat(read.statusCode()).as(read.asString()).isEqualTo(200);
        assertThat(read.jsonPath().getString("fields.language")).isEqualTo("de-CH");
    }

    @Test
    void an_occupied_address_is_refused_and_still_answers_its_first_document() {
        Response first = given().contentType("application/json").body(body("verbs-occupied", "First")).post(FOLDER);
        assertThat(first.statusCode()).as(first.asString()).isEqualTo(201);

        Response second = given().contentType("application/json").body(body("verbs-occupied", "Second"))
            .post(FOLDER);
        assertThat(second.statusCode()).as(second.asString()).isEqualTo(409);
        assertThat(second.jsonPath().getString("reason")).isEqualTo("ADDRESS_OCCUPIED");
        assertThat(second.jsonPath().getList("data.next.call")).as("the read of the document at the address")
            .containsExactly("read");
        assertThat(second.jsonPath().getString("data.attempted")).isEqualTo("create");

        Response read = given().queryParam("include", "meta").get(FOLDER + "/verbs-occupied");
        assertThat(read.jsonPath().getString("fields.title")).as("the first address answers the first document")
            .isEqualTo("First");
        assertThat(read.jsonPath().getString("conflict_token")).isEqualTo(first.jsonPath().getString("conflict_token"));
        assertThat(DatabaseResource.asRuntime(DatabaseResource.TENANT, DatabaseResource.WRITER,
            "SELECT count(*) FROM document WHERE slug = 'verbs-occupied'"))
            .as("one document at the address, never a numbered second").isEqualTo(1);
    }

    @Test
    void a_key_repeated_with_a_line_break_moved_from_the_title_to_the_purpose_is_refused() {
        Response first = given().contentType("application/json").header("Idempotency-Key", "verbs-moved")
            .body("{\"slug\":\"verbs-moved\",\"fields\":{\"title\":\"Notes\\nfor\",\"purpose\":\"the team\","
                + "\"language\":\"en\"}}").post(FOLDER);
        assertThat(first.statusCode()).as(first.asString()).isEqualTo(201);

        Response second = given().contentType("application/json").header("Idempotency-Key", "verbs-moved")
            .body("{\"slug\":\"verbs-moved\",\"fields\":{\"title\":\"Notes\",\"purpose\":\"for\\nthe team\","
                + "\"language\":\"en\"}}").post(FOLDER);
        assertThat(second.statusCode()).as("other arguments under one key (C10.4): " + second.asString())
            .isEqualTo(409);
        assertThat(second.jsonPath().getString("reason")).isEqualTo("IDEMPOTENCY_KEY_REUSED");
    }

    @Test
    void a_missing_folder_is_refused_and_never_given_the_default() {
        Response refused = mcp("documents_create", "{\"scope\":\"" + DatabaseResource.VISIBLE + "\",\"slug\":"
            + "\"verbs-nofolder\",\"fields\":{\"title\":\"t\",\"purpose\":\"p\",\"language\":\"en\"}}");

        assertThat(refused.jsonPath().getString("result.structuredContent.reason")).as(refused.asString())
            .isEqualTo("ARGUMENT_MISSING");
        assertThat(refused.jsonPath().getList("result.structuredContent.data.offenders")).containsExactly("folder");
    }

    @Test
    void a_reserved_or_undeclared_folder_takes_no_document() {
        for (String folder : new String[] {"trash", "reports"}) {
            Response refused = given().contentType("application/json").body(body("verbs-" + folder, "t"))
                .post("/api/" + DatabaseResource.VISIBLE + "/" + folder);
            assertThat(refused.statusCode()).as(folder + ": " + refused.asString()).isEqualTo(422);
            assertThat(refused.jsonPath().getString("reason")).isEqualTo("SELECTOR_UNDECLARED");
        }
        // The path of the folder admin is the administration surface's (C3.5): no create reaches it.
        Response admin = given().contentType("application/json").body(body("verbs-admin", "t"))
            .post("/api/" + DatabaseResource.VISIBLE + "/admin");
        assertThat(admin.statusCode()).as(admin.asString()).isEqualTo(404);
        assertThat(admin.jsonPath().getString("reason")).isEqualTo("NOT_FOUND");
    }

    @Test
    void a_scope_the_caller_does_not_see_answers_not_found_on_create_and_read() {
        for (String scope : new String[] {DatabaseResource.PRIVATE, DatabaseResource.OTHER, "no-such-scope"}) {
            Response create = given().contentType("application/json").body(body("verbs-hidden", "t"))
                .post("/api/" + scope + "/default");
            assertThat(create.statusCode()).as(scope + ": " + create.asString()).isEqualTo(404);
            assertThat(create.asString()).doesNotContain("data");
            Response read = given().queryParam("include", "meta").get("/api/" + scope + "/default/verbs-hidden");
            assertThat(read.statusCode()).as(scope + ": " + read.asString()).isEqualTo(404);
            assertThat(read.asString()).as("NOT_FOUND is the same for every cause (C8.4)").isEqualTo(create.asString());
        }
    }

    @Test
    void a_truncated_address_is_refused_on_read() {
        Response refused = mcp("documents_read", "{\"address\":\"documents://" + DatabaseResource.VISIBLE
            + "/default\",\"include\":\"meta\"}");

        assertThat(refused.jsonPath().getString("result.structuredContent.reason")).as(refused.asString())
            .isEqualTo("ADDRESS_TRUNCATED");
        assertThat(refused.jsonPath().getList("result.structuredContent.data.accepts"))
            .containsExactly("documents_create", "documents_query");
    }

    private static Response mcp(String tool, String arguments) {
        return given().contentType("application/json").body("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":"
            + "\"tools/call\",\"params\":{\"name\":\"" + tool + "\",\"arguments\":" + arguments + "}}").post("/mcp");
    }

    private static String body(String slug, String title) {
        return "{\"slug\":\"" + slug + "\",\"fields\":{\"title\":\"" + title + "\",\"purpose\":"
            + "\"A guide to begin with.\",\"language\":\"en\"}}";
    }
}
