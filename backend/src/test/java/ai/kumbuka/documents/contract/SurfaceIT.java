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
import io.restassured.response.Response;
import org.junit.jupiter.api.Test;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The surfaces around the calls, against the running service: the MCP
 * protocol of C4 (initialize, ping, the tool list generated from the
 * declaration, the protocol errors, a notification), the literal paths of C3.2,
 * the routes the service does not carry (C3.3), the header
 * {@code Kumbuka-Surface} (C14.4), and the challenge to an anonymous call
 * (C15.4).
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
class SurfaceIT {

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    void the_mcp_protocol_answers_its_methods_and_lists_the_fourteen_tools() {
        Response initialized = rpc("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\"}");
        assertThat(initialized.jsonPath().getString("result.protocolVersion")).isEqualTo("2025-06-18");
        assertThat(initialized.jsonPath().getString("result.serverInfo.name")).isEqualTo("documents");
        assertThat(rpc("{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"ping\"}").jsonPath().getMap("result")).isEmpty();

        Response tools = rpc("{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"tools/list\"}");
        assertThat(tools.jsonPath().getList("result.tools.name")).containsExactly("documents_create", "documents_read",
            "documents_edit", "documents_query", "documents_write", "documents_remove", "documents_curate",
            "documents_protect", "documents_trash", "documents_tag_attach", "documents_tag_detach",
            "documents_digest", "documents_derive", "documents_raise");
        assertThat(tools.jsonPath().getList("result.tools[0].inputSchema.required"))
            .containsExactly("scope", "folder", "slug", "fields");
        assertThat(tools.jsonPath().getList("result.tools[1].inputSchema.properties.include.enum"))
            .containsExactly("meta", "body", "outline", "fulldocument", "refs");
        assertThat(tools.jsonPath().getList("result.tools[2].inputSchema.required")).containsExactly("address");
        assertThat(tools.jsonPath().getMap("result.tools[2].inputSchema.properties.fields.properties").keySet())
            .containsExactlyInAnyOrder("title", "purpose", "summary", "order");
        assertThat(tools.jsonPath().getString("result.tools[2].inputSchema.properties.fields.properties.order.type"))
            .isEqualTo("array");
        assertThat(tools.jsonPath().getString("result.tools[2].inputSchema.properties.fields.properties.order.items"
            + ".pattern")).isEqualTo("^[a-z][a-z0-9_-]*$");
        assertThat(tools.jsonPath().getList("result.tools[4].inputSchema.required")).containsExactly("address");
        assertThat(tools.jsonPath().getMap("result.tools[4].inputSchema.properties.fields.properties").keySet())
            .containsExactlyInAnyOrder("title", "body");
        assertThat(tools.jsonPath().getString("result.tools[4].inputSchema.properties.values.type"))
            .as("write takes the values of the section").isEqualTo("object");
        assertThat(tools.jsonPath().getList("result.tools[13].inputSchema.required")).containsExactly("address");
        assertThat(tools.jsonPath().getMap("result.tools[13].inputSchema.properties").keySet())
            .as("raise names no version and takes no fields")
            .containsExactlyInAnyOrder("address", "conflict_token", "idempotency_key", "values");
        assertThat(tools.jsonPath().getString("result.tools[13].inputSchema.properties.values.type"))
            .isEqualTo("object");
        assertThat(tools.jsonPath().getMap("result.tools[5].inputSchema.properties").keySet())
            .containsExactlyInAnyOrder("address", "conflict_token", "idempotency_key");
        assertThat(tools.jsonPath().getList("result.tools[3].inputSchema.required"))
            .containsExactly("scope", "folder", "target");
        assertThat(tools.jsonPath().getString("result.tools[3].inputSchema.properties.page_size.type"))
            .isEqualTo("integer");
        assertThat(tools.jsonPath().getList("result.tools[3].inputSchema.properties.sort.enum"))
            .containsExactly("slug", "created_at");

        assertThat(rpc("{\"jsonrpc\":\"2.0\",\"id\":4,\"method\":\"resources/list\"}").jsonPath().getInt("error.code"))
            .isEqualTo(-32601);
        assertThat(rpc("{\"jsonrpc\":").jsonPath().getInt("error.code")).isEqualTo(-32700);
        assertThat(rpc("[1]").jsonPath().getInt("error.code")).isEqualTo(-32600);
        assertThat(tools.jsonPath().getMap("result.tools[6].inputSchema.properties.fields.properties").keySet())
            .containsExactlyInAnyOrder("availability", "valid_from", "valid_until");
        assertThat(tools.jsonPath().getList("result.tools[6].inputSchema.properties.fields.properties.availability"
            + ".enum")).containsExactly("active", "inactive", "archived");
        assertThat(tools.jsonPath().getList("result.tools[6].inputSchema.properties.fields.properties.valid_from"
            + ".type")).as("a limit of the window takes null, which clears it").containsExactly("string", "null");
        assertThat(tools.jsonPath().getList("result.tools[6].inputSchema.required")).containsExactly("address");
        for (int tool : new int[] {7, 8}) {
            assertThat(tools.jsonPath().getMap("result.tools[" + tool + "].inputSchema.properties").keySet())
                .containsExactlyInAnyOrder("address", "conflict_token", "idempotency_key");
        }
        for (int tool : new int[] {9, 10}) {
            assertThat(tools.jsonPath().getMap("result.tools[" + tool + "].inputSchema.properties").keySet())
                .as("a tag attach and a tag detach take the address and the tag alone")
                .containsExactly("address", "tag");
            assertThat(tools.jsonPath().getList("result.tools[" + tool + "].inputSchema.required"))
                .containsExactly("address", "tag");
            assertThat(tools.jsonPath().getBoolean("result.tools[" + tool + "].inputSchema.additionalProperties"))
                .isFalse();
        }
        assertThat(tools.jsonPath().getMap("result.tools[11].inputSchema.properties").keySet())
            .as("a digest takes the scope, the page size and the cursor alone")
            .containsExactly("scope", "page_size", "after");
        assertThat(tools.jsonPath().getList("result.tools[11].inputSchema.required")).containsExactly("scope");
        assertThat(tools.jsonPath().getBoolean("result.tools[11].inputSchema.additionalProperties")).isFalse();
        assertThat(tools.jsonPath().getString("result.tools[11].inputSchema.properties.page_size.type"))
            .isEqualTo("integer");
        assertThat(tools.jsonPath().getMap("result.tools[12].inputSchema.properties").keySet())
            .as("a derive takes the address, the fields, the model, the node and the input version alone")
            .containsExactly("address", "model", "node", "input_version", "fields");
        assertThat(tools.jsonPath().getList("result.tools[12].inputSchema.required"))
            .containsExactly("address", "model", "input_version", "fields");
        assertThat(tools.jsonPath().getBoolean("result.tools[12].inputSchema.additionalProperties")).isFalse();
        assertThat(tools.jsonPath().getString("result.tools[12].inputSchema.properties.input_version.type"))
            .isEqualTo("integer");
        assertThat(tools.jsonPath().getMap("result.tools[12].inputSchema.properties.fields.properties").keySet())
            .containsExactly("summary", "tag_suggestions");
        assertThat(tools.jsonPath().getList("result.tools[12].inputSchema.properties.fields.properties.summary.type"))
            .as("null deletes a machine field").containsExactly("string", "null");
        assertThat(tools.jsonPath().getList("result.tools[12].inputSchema.properties.fields.properties"
            + ".tag_suggestions.type")).containsExactly("array", "null");
        assertThat(tools.jsonPath().getString("result.tools[12].inputSchema.properties.fields.properties"
            + ".tag_suggestions.items.pattern")).isEqualTo("^[a-z0-9][a-z0-9:-]{0,62}$");
        Response unknown = rpc("{\"jsonrpc\":\"2.0\",\"id\":5,\"method\":\"tools/call\",\"params\":{\"name\":"
            + "\"documents_restore\"}}");
        assertThat(unknown.jsonPath().getInt("error.code")).isEqualTo(-32602);
        assertThat(unknown.jsonPath().getList("error.data.accepts")).containsExactly("documents_create",
            "documents_read", "documents_edit", "documents_query", "documents_write", "documents_remove",
            "documents_curate", "documents_protect", "documents_trash", "documents_tag_attach",
            "documents_tag_detach", "documents_digest", "documents_derive", "documents_raise");
        Response notArguments = rpc("{\"jsonrpc\":\"2.0\",\"id\":6,\"method\":\"tools/call\",\"params\":{\"name\":"
            + "\"documents_read\",\"arguments\":7}}");
        assertThat(notArguments.jsonPath().getString("result.structuredContent.reason")).isEqualTo("PAYLOAD_MALFORMED");
        assertThat(rpc("{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}").statusCode()).isEqualTo(202);
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    void the_literal_paths_carry_their_get_alone() {
        Response whoami = given().get("/api/whoami");
        assertThat(whoami.statusCode()).as(whoami.asString()).isEqualTo(200);
        assertThat(whoami.asString()).contains(DatabaseResource.WRITER, DatabaseResource.TENANT);

        for (String path : new String[] {"/api/whoami", "/api/declaration"}) {
            for (Response refused : new Response[] {given().body("{}").post(path), given().body("{}").patch(path),
                    given().body("{}").put(path), given().delete(path)}) {
                assertThat(refused.statusCode()).as(path + ": " + refused.asString()).isEqualTo(405);
                assertThat(refused.header("Allow")).isEqualTo("GET");
            }
            for (Response refused : new Response[] {given().get(path + "/x"), given().body("{}").post(path + "/x"),
                    given().body("{}").patch(path + "/x"), given().body("{}").put(path + "/x"),
                    given().delete(path + "/x")}) {
                assertThat(refused.statusCode()).as(path + "/x: " + refused.asString()).isEqualTo(400);
                assertThat(refused.jsonPath().getString("reason")).isEqualTo("ADDRESS_MALFORMED");
            }
        }
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    void a_route_the_service_does_not_carry_names_what_it_does_carry() {
        String folder = "/api/" + DatabaseResource.VISIBLE + "/default";
        Response replace = given().body("{}").put(folder);
        assertThat(replace.statusCode()).as(replace.asString()).isEqualTo(405);
        assertThat(replace.header("Allow")).isEqualTo("POST, GET");
        assertThat(replace.jsonPath().getList("data.accepts")).containsExactly("create", "query");

        Response change = given().body("{}").put(folder + "/any");
        assertThat(change.statusCode()).as(change.asString()).isEqualTo(405);
        assertThat(change.header("Allow")).isEqualTo("GET, PATCH, POST");
        assertThat(change.jsonPath().getList("data.accepts")).containsExactly("read", "edit", "trash", "tag_attach",
            "tag_detach", "derive", "raise");
        Response folderTag = given().body("{\"tag\":\"x\"}").post(folder + ":tag_attach");
        assertThat(folderTag.statusCode()).as("a folder carries no tag_attach: " + folderTag.asString())
            .isEqualTo(405);
        assertThat(folderTag.header("Allow")).isEqualTo("POST, GET");
        assertThat(folderTag.jsonPath().getList("data.accepts")).containsExactly("create", "query");
        assertThat(given().get(folder + "/any:tag_attach").statusCode()).isEqualTo(405);
        assertThat(given().get(folder + "/any:derive").statusCode()).as("derive is carried by POST alone")
            .isEqualTo(405);
        Response folderDerive = given().body("{}").post(folder + ":derive");
        assertThat(folderDerive.statusCode()).as("a folder carries no derive: " + folderDerive.asString())
            .isEqualTo(405);
        assertThat(given().body("{}").post(folder + "/any:restore").statusCode()).isEqualTo(405);
        assertThat(given().get(folder + "/any:trash").statusCode()).isEqualTo(405);
        assertThat(given().delete(folder + "/any").statusCode()).isEqualTo(405);
        Response scope = given().get("/api/" + DatabaseResource.VISIBLE);
        assertThat(scope.statusCode()).as("a scope carries the digest alone: " + scope.asString()).isEqualTo(405);
        assertThat(scope.header("Allow")).isEqualTo("POST");
        assertThat(scope.jsonPath().getList("data.accepts")).containsExactly("digest");
        assertThat(given().get("/api/" + DatabaseResource.VISIBLE + "/default/a/b/c").statusCode()).isEqualTo(404);
        assertThat(given().queryParam("include", "meta").get(folder + "/any/section").statusCode()).isEqualTo(404);
        // A path below a section is no route: NOT_FOUND without data, before its arguments are read (C8.4).
        Response below = given().get(folder + "/any/section/more");
        assertThat(below.statusCode()).as(below.asString()).isEqualTo(404);
        assertThat(below.jsonPath().getString("reason")).isEqualTo("NOT_FOUND");
        assertThat(below.jsonPath().getMap("data")).isNull();
        assertThat(given().body("{}").put(folder + "/any/section/more").statusCode()).isEqualTo(404);
        Response section = given().body("{}").patch(folder + "/any/section");
        assertThat(section.statusCode()).as(section.asString()).isEqualTo(405);
        assertThat(section.header("Allow")).isEqualTo("GET, PUT, POST");
        assertThat(section.jsonPath().getList("data.accepts")).containsExactly("read", "write", "remove", "curate",
            "protect", "tag_attach", "tag_detach", "derive");
        assertThat(given().body("{}").post(folder + "/any/section:unprotect").statusCode()).isEqualTo(405);
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    void the_assistant_surface_names_the_calls_by_their_tools_on_rest() {
        Response created = given().contentType("application/json").header("Kumbuka-Surface", "assistant")
            .body("{\"slug\":\"surface-assistant\",\"fields\":{\"title\":\"t\",\"purpose\":\"p\",\"language\":\"en\"}}")
            .post("/api/" + DatabaseResource.VISIBLE + "/default");

        assertThat(created.statusCode()).as(created.asString()).isEqualTo(201);
        assertThat(created.jsonPath().getList("next.call")).containsExactly("documents_read");
    }

    @Test
    void an_anonymous_call_is_answered_with_the_challenge() {
        for (Response anonymous : new Response[] {given().get("/api/whoami"), given().get("/api/declaration"),
                given().body("{}").post("/api/whoami"), given().get("/api/whoami/x"),
                given().get("/api/" + DatabaseResource.VISIBLE + "/default/any"),
                given().body("{}").post("/mcp")}) {
            assertThat(anonymous.statusCode()).as(anonymous.asString()).isEqualTo(401);
            assertThat(anonymous.header("WWW-Authenticate")).isEqualTo("Bearer");
        }
    }

    private static Response rpc(String body) {
        return given().contentType("application/json").body(body).post("/mcp");
    }
}
