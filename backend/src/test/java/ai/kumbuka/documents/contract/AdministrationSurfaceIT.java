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
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import io.restassured.response.Response;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static ai.kumbuka.documents.contract.AdministrationCalls.ADMIN;
import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The administration surface around its calls of the lifecycle, against the
 * running service (C1.6, C3.3, C3.5, C4.8, C5.7; REA-0001 D10): under
 * {@code /api/{scope}/admin} a method or a colon verb the path of restore,
 * unprotect or empty does not carry answers {@code VERB_NOT_CARRIED} with
 * {@code Allow: POST}, every other
 * path {@code NOT_FOUND}, and none falls through to the verbs; the rules of the
 * adapter hold as on the verb routes -- the challenge to an anonymous call,
 * the header {@code Kumbuka-Surface}, an unknown query parameter or member of
 * the body, an idempotency key outside its form. Neither the declaration nor
 * the tool list names a call of the surface, the query of the unreferenced
 * objects of the attachment store, the erasure, the start of an export, the
 * listing of the export jobs, the read of one, the fetch of an object of its
 * archive and its deletion, and the creation, the read, the withdrawal, the
 * restore and the declaration of a folder among them, and a call of one by a tool name over
 * MCP is answered as an unknown tool. The routes of the query and the erasure
 * are held in {@code AttachmentAdministrationRefusalIT}, those of the export
 * in {@code ExportRefusalIT}, those of the folders in {@code FolderAdministrationIT}.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
class AdministrationSurfaceIT {

    private static final List<String> TOOLS = List.of("documents_create", "documents_read", "documents_edit",
        "documents_query", "documents_write", "documents_remove", "documents_curate", "documents_protect",
        "documents_trash", "documents_tag_attach", "documents_tag_detach", "documents_digest", "documents_derive",
        "documents_raise");

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    @OidcSecurity(claims = @Claim(key = "azp", value = WithoutRealm.CONSOLE))
    void another_method_or_colon_verb_on_the_path_of_a_call_is_not_carried_and_every_other_path_is_not_found() {
        notCarried(given().get(ADMIN + "/default/any:restore"), "restore");
        notCarried(given().body("{}").put(ADMIN + "/default/any:restore"), "restore");
        notCarried(given().delete(ADMIN + "/default/any/intro:unprotect"), "unprotect");
        notCarried(given().body("{}").patch(ADMIN + "/trash:empty"), "empty");
        notCarried(given().get(ADMIN + "/trash:empty"), "empty");
        notCarried(given().body("{}").post(ADMIN + "/default/any:trash"), "restore");
        notCarried(given().body("{}").post(ADMIN + "/default/any/intro:protect"), "unprotect");
        notCarried(given().body("{}").post(ADMIN + "/trash:list"), "empty");

        for (Response absent : List.of(given().get(ADMIN), given().get(ADMIN + "/"), given().get(ADMIN + "/default"),
                given().queryParam("include", "meta").get(ADMIN + "/default/any"),
                given().body("{}").post(ADMIN + "/default"), given().body("{}").post(ADMIN + "/default/any"),
                given().body("{}").put(ADMIN + "/default/any/intro"), given().get(ADMIN + "/a/b/c/d"),
                given().body("{}").post(ADMIN + "/a/b/c/d:restore"), given().body("{}").post(ADMIN + "/trash"))) {
            assertThat(absent.statusCode()).as(absent.asString()).isEqualTo(404);
            assertThat(absent.jsonPath().getString("reason")).isEqualTo("NOT_FOUND");
            assertThat(absent.jsonPath().getMap("data")).as("no path under admin falls through to a verb").isNull();
        }
        Response folder = given().contentType("application/json").body("{\"slug\":\"admin-folder\",\"fields\":"
            + "{\"title\":\"t\",\"purpose\":\"p\",\"language\":\"en\"}}").post("/api/" + DatabaseResource.VISIBLE
            + "/admin");
        assertThat(folder.statusCode()).as("admin is never a folder of a create: " + folder.asString())
            .isEqualTo(404);
        assertThat(SectionCalls.count("SELECT count(*) FROM document WHERE slug = 'admin-folder'")).isZero();
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    @OidcSecurity(claims = @Claim(key = "azp", value = WithoutRealm.CONSOLE))
    void the_rules_of_the_adapter_hold_on_the_administration_surface() {
        String document = "admin-rules";
        String token = AdministrationCalls.trashed(document);
        String row = LifecycleCalls.documentRow(document);
        String path = ADMIN + "/default/" + document + ":restore";

        Response header = given().header("Kumbuka-Surface", "console").header("If-Match", "\"" + token + "\"")
            .post(path);
        assertThat(header.statusCode()).as(header.asString()).isEqualTo(400);
        assertThat(header.jsonPath().getString("reason")).isEqualTo("HEADER_INVALID");
        Response query = given().queryParam("force", "true").header("If-Match", "\"" + token + "\"").post(path);
        assertThat(query.jsonPath().getString("reason")).as(query.asString()).isEqualTo("ARGUMENT_UNKNOWN");
        assertThat(query.jsonPath().getString("data.attempted")).isEqualTo("restore");
        Response member = given().contentType("application/json").body("{\"reason\":\"tidy up\"}")
            .header("If-Match", "\"" + token + "\"").post(path);
        assertThat(member.jsonPath().getString("reason")).as(member.asString()).isEqualTo("ARGUMENT_UNKNOWN");
        Response body = given().contentType("application/json").body("[1]").header("If-Match", "\"" + token + "\"")
            .post(path);
        assertThat(body.jsonPath().getString("reason")).as(body.asString()).isEqualTo("PAYLOAD_MALFORMED");
        Response key = given().header("Idempotency-Key", "").header("If-Match", "\"" + token + "\"").post(path);
        assertThat(key.jsonPath().getString("reason")).as(key.asString()).isEqualTo("ARGUMENT_INVALID");
        assertThat(key.jsonPath().getList("data.offenders")).containsExactly("idempotency_key");
        Response address = given().header("If-Match", "\"" + token + "\"").post(ADMIN + "/default/Upper:restore");
        assertThat(address.jsonPath().getString("reason")).as(address.asString()).isEqualTo("ADDRESS_MALFORMED");
        assertThat(LifecycleCalls.documentRow(document)).as("no refusal restored the document").isEqualTo(row);

        Response assistant = given().header("Kumbuka-Surface", "assistant").header("If-Match", "\"" + token + "\"")
            .post(path);
        assertThat(assistant.statusCode()).as(assistant.asString()).isEqualTo(200);
        assertThat(assistant.jsonPath().getList("next.call")).as("the assistant's name of the read")
            .containsExactly("documents_read");
        assertThat(assistant.asString()).as("no answer names a call of the administration surface")
            .doesNotContain("restore", "unprotect", ":empty");
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    @OidcSecurity(claims = @Claim(key = "azp", value = WithoutRealm.CONSOLE))
    void neither_the_declaration_nor_the_tools_name_a_call_of_the_surface_and_mcp_does_not_reach_one() {
        Response declaration = given().get("/api/declaration");
        assertThat(declaration.statusCode()).as(declaration.asString()).isEqualTo(200);
        assertThat(declaration.jsonPath().getList("calls.identity")).containsExactlyElementsOf(TOOLS);
        assertThat(declaration.asString()).doesNotContain("documents_restore", "documents_unprotect",
            "documents_empty", "documents_unreferenced", "documents_erase", "unreferenced", "/admin",
            "documents_export", "export_read", "export_list", "export_fetch", "export_delete", "folder_create",
            "folder_read", "folder_withdraw", "folder_restore", "folder_declare", "documents_folder", ":withdraw",
            ":declare");

        Response tools = SectionCalls.json().body("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}")
            .post("/mcp");
        assertThat(tools.jsonPath().getList("result.tools.name")).containsExactlyElementsOf(TOOLS);
        assertThat(tools.asString()).doesNotContain("documents_restore", "documents_unprotect", "documents_empty",
            "documents_unreferenced", "documents_erase", "unreferenced", "documents_export", "export_read",
            "export_list", "export_fetch", "export_delete", "folder_create", "folder_read", "folder_withdraw",
            "folder_restore", "folder_declare", "documents_folder");

        String document = "admin-mcp";
        String token = AdministrationCalls.trashed(document);
        String row = LifecycleCalls.documentRow(document);
        Response unknown = SectionCalls.mcp("documents_nothing", Map.of());
        for (String tool : List.of("documents_restore", "documents_unprotect", "documents_empty",
                "documents_unreferenced", "documents_erase", "documents_export", "documents_export_read",
                "documents_export_list", "documents_export_fetch", "documents_export_delete",
                "documents_folder_create", "documents_folder_read", "documents_folder_withdraw",
                "documents_folder_restore", "documents_folder_declare")) {
            Response called = SectionCalls.mcp(tool, Map.of("address", MoveCalls.address(document),
                "conflict_token", token, "addresses", List.of(MoveCalls.address(document))));
            assertThat(called.jsonPath().getInt("error.code")).as(tool + " is an unknown tool: " + called.asString())
                .isEqualTo(unknown.jsonPath().getInt("error.code"));
            assertThat(called.jsonPath().getList("error.data.accepts")).containsExactlyElementsOf(TOOLS);
        }
        assertThat(LifecycleCalls.documentRow(document)).as("no tool reached the document").isEqualTo(row);
    }

    @Test
    void an_anonymous_call_is_answered_with_the_challenge() {
        for (Response anonymous : List.of(given().post(ADMIN + "/default/any:restore"),
                given().post(ADMIN + "/default/any/intro:unprotect"), given().body("{}").post(ADMIN + "/trash:empty"),
                given().get(ADMIN + "/default/any:restore"), given().get(ADMIN + "/elsewhere"))) {
            assertThat(anonymous.statusCode()).as(anonymous.asString()).isEqualTo(401);
            assertThat(anonymous.header("WWW-Authenticate")).isEqualTo("Bearer");
        }
    }

    /** That {@code answer} is VERB_NOT_CARRIED with Allow: POST, naming {@code call} under accepts. */
    private static void notCarried(Response answer, String call) {
        assertThat(answer.statusCode()).as(answer.asString()).isEqualTo(405);
        assertThat(answer.jsonPath().getString("reason")).isEqualTo("VERB_NOT_CARRIED");
        assertThat(answer.header("Allow")).isEqualTo("POST");
        assertThat(answer.jsonPath().getList("data.accepts")).containsExactly(call);
    }
}
