/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.contract;

import ai.kumbuka.documents.DatabaseResource;
import ai.kumbuka.documents.ObjectStoreResource;
import ai.kumbuka.documents.WithoutRealm;
import ai.kumbuka.documents.domain.DigestCursor;
import ai.kumbuka.documents.domain.PageCursor;
import ai.kumbuka.documents.domain.SortKey;
import ai.kumbuka.documents.platform.CallerPermissions;
import ai.kumbuka.documents.surface.RefusalCode;
import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.UUID;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The marked test of C8.8: every code of the catalogue that a call of the
 * service raises is raised on the wire, each with the marked value
 * {@link #MARK} in what the call sends, and no answer gives the value back
 * (DEC-0043 R18). Against the running service and PostgreSQL under the real
 * roles, with the platform's read contract staged (C22.3); the callers are
 * carried by {@code @TestSecurity}, with the permission check of the service:
 * the writer holds {@code owner}, the reader {@code documents-reader}. Every
 * code of the catalogue is raised here; the codes of the shared table the
 * service does not carry are declared in the guard profile. The document in
 * the trash that {@code TRANSITION_REFUSED} needs is set there by the migrator,
 * and the redirect that {@code ADDRESS_MOVED} needs laid down by the
 * superuser, since no call of this step moves a document. The withdrawn tag
 * that {@code VALUE_WITHDRAWN} needs is declared in the vocabulary of the
 * scope by the superuser, as the platform declares and withdraws it; the
 * undeclared token of {@code VALUE_UNDECLARED} is the marked value itself.
 * The withdrawn folder that {@code SELECTOR_WITHDRAWN} needs is laid down by
 * the superuser in a scope of its own, withdrawn, and the create in it sends
 * the marked value as its title.
 * The caller's token
 * names no client, so a restore of the administration surface is refused with
 * {@code ACTOR_DELEGATED}, the call reserved for the console. The digest of a
 * scope raises the codes it declares with the marked value too, in its body,
 * its query, its path and its cursor, and a filtered query raises
 * {@code PREDICATE_UNKNOWN} and the refusals of its filter, its count, its
 * body and its cursor with the marked value in the filter, in a member of the
 * body and in the cursor. The erasure of an object of the attachment store
 * that a section names, called from the console, raises
 * {@code ATTACHMENT_REFERENCED} with the marked value in the headers it sends
 * and does not read; its answer names the section, whose address does not
 * carry the value. The start of an export from the console in a scope whose
 * job runs raises {@code EXPORT_RUNNING} with the marked value in its filter
 * and in a header it does not read; its answer names the read of the running
 * job, whose path does not carry the value. The declaration of a folder from
 * the console whose inverse takes the name of a platform field raises
 * {@code DECLARATION_CONFLICT} with the marked value in its title, its
 * purpose, a description and a header it does not read. A create whose
 * field of type {@code ref} names an address of another scope raises
 * {@code REFERENCE_UNRESOLVED}, and one whose field names the address of the
 * document it lays down raises {@code RELATION_CYCLE}, each with the marked
 * value in the address sent and in the title.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@WithTestResource(ObjectStoreResource.class)
@TestProfile(WithoutRealm.class)
class RefusalMarkIT {

    static final String MARK = "marked7f3a";

    private static final String FOLDER = "/api/" + DatabaseResource.VISIBLE + "/default";

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    void no_refusal_of_the_writer_gives_the_marked_value_back() {
        String document = created("mark-first", "first", "mark-key");

        refused(RefusalCode.PAYLOAD_MALFORMED, json().body("{" + MARK).post(FOLDER));
        refused(RefusalCode.ADDRESS_MALFORMED, given().get("/api/declaration/" + MARK));
        refused(RefusalCode.ADDRESS_TRUNCATED, mcp("documents_read", "{\"address\":\"documents://"
            + DatabaseResource.VISIBLE + "/" + MARK + "\",\"include\":\"meta\"}"));
        refused(RefusalCode.ARGUMENT_UNKNOWN, json().queryParam(MARK, "1").body(body("mark-unknown", "t"))
            .post(FOLDER));
        refused(RefusalCode.ARGUMENT_MISSING, mcp("documents_create", "{\"scope\":\"" + DatabaseResource.VISIBLE
            + "\",\"slug\":\"mark-missing\",\"fields\":{\"title\":\"" + MARK + "\",\"purpose\":\"p\","
            + "\"language\":\"en\"}}"));
        refused(RefusalCode.ARGUMENT_INVALID, json().body("{\"slug\":\"mark-invalid\",\"fields\":{\"title\":\""
            + MARK + "\",\"purpose\":7,\"language\":\"en\"}}").post(FOLDER));
        refused(RefusalCode.HEADER_INVALID, given().header("Kumbuka-Surface", MARK).get(document));
        refused(RefusalCode.SELECTOR_UNDECLARED, json().body(body("mark-folder", "t"))
            .post("/api/" + DatabaseResource.VISIBLE + "/" + MARK));
        String withdrawnScope = DatabaseResource.scope("mark-folders");
        FolderCalls.seeded(DatabaseResource.TENANT, withdrawnScope, "withdrawn", true, "2026-12-24T06:00:00Z");
        refused(RefusalCode.SELECTOR_WITHDRAWN, json().body(body("mark-withdrawn", MARK))
            .post("/api/mark-folders/withdrawn"));
        refused(RefusalCode.VERB_NOT_CARRIED, json().body(MARK).put(document));
        refused(RefusalCode.ADDRESS_OCCUPIED, json().body(body("mark-first", MARK)).post(FOLDER));
        refused(RefusalCode.IDEMPOTENCY_KEY_REUSED, json().header("Idempotency-Key", "mark-key")
            .body(body("mark-second", MARK)).post(FOLDER));
        refused(RefusalCode.SCOPE_LOCKED, json().body(body("mark-locked", MARK))
            .post("/api/" + DatabaseResource.LOCKED + "/default"));
        DatabaseResource.declare(DatabaseResource.VISIBLE_ID, MARK + "-withdrawn", "withdrawn");
        refused(RefusalCode.VALUE_UNDECLARED, json().body("{\"tag\":\"" + MARK + "\"}")
            .post(document + ":tag_attach"));
        refused(RefusalCode.VALUE_WITHDRAWN, json().body("{\"tag\":\"" + MARK + "-withdrawn\"}")
            .post(document + ":tag_attach"));
        refused(RefusalCode.CONFLICT_TOKEN_MISSING, json().body(edit(MARK)).patch(document));
        refused(RefusalCode.CONFLICT_TOKEN_STALE, json().header("If-Match", "\"2026-01-01T00:00:00Z\"")
            .body(edit(MARK)).patch(document));
        String oversize = "a".repeat(65_537 - MARK.length()) + MARK;
        refused(RefusalCode.BODY_OVERSIZE, json().body("{\"fields\":{\"title\":\"t\",\"body\":\"" + oversize + "\"}}")
            .put(document + "/mark-section"));
        refused(RefusalCode.BODY_MALFORMED, json().body("{\"fields\":{\"title\":\"t\",\"body\":\"<div>" + MARK
            + "</div>\"}}").put(document + "/mark-section"));
        refused(RefusalCode.REFERENCE_MALFORMED, json().body("{\"fields\":{\"title\":\"t\",\"body\":\"See "
            + "documents://" + MARK + "\"}}").put(document + "/mark-section"));
        String trashed = created("mark-trashed", "trashed", "mark-key-3");
        DatabaseResource.asMigratorInTenant("UPDATE documents.document SET existence = 'trashed', trashed_by = '"
            + DatabaseResource.WRITER + "', trashed_at = updated_at WHERE slug = 'mark-trashed'");
        refused(RefusalCode.TRANSITION_REFUSED, json().body("{\"fields\":{\"title\":\"" + MARK
            + "\",\"body\":\"b\"}}").put(trashed + "/mark-section"));
        refused(RefusalCode.ACTOR_DELEGATED, json().header("If-Match", "\"" + MARK + "\"")
            .header("Idempotency-Key", MARK).post("/api/" + DatabaseResource.VISIBLE + "/admin/default/mark-trashed"
                + ":restore"));
        DatabaseResource.execute("INSERT INTO documents.redirect (id, tenant_id, scope_id, former_address, "
            + "current_address, created_at, updated_at) VALUES (gen_random_uuid(), '" + DatabaseResource.TENANT
            + "', '" + DatabaseResource.VISIBLE_ID + "', 'default/mark-moved', 'default/mark-first', now(), now())");
        refused(RefusalCode.ADDRESS_MOVED, json().body("{\"fields\":{\"title\":\"" + MARK
            + "\",\"body\":\"b\"}}").put(FOLDER + "/mark-moved/mark-section"));
        created("mark-second", "second", "mark-key-2");
        refused(RefusalCode.PAGE_SIZE_REJECTED, given().queryParam("target", "document")
            .queryParam("page_size", MARK).get(FOLDER));
        refused(RefusalCode.CURSOR_MALFORMED, given().queryParam("target", "document").queryParam("after", MARK)
            .get(FOLDER));
        refused(RefusalCode.SORT_UNDECLARED, given().queryParam("target", "document").queryParam("sort", MARK)
            .get(FOLDER));
        Response first = given().queryParam("target", "document").queryParam("page_size", 1).get(FOLDER);
        assertThat(first.statusCode()).as(first.asString()).isEqualTo(200);
        refused(RefusalCode.CURSOR_FOREIGN, given().queryParam("target", "document")
            .queryParam("after", first.jsonPath().getString("next_cursor"))
            .get("/api/" + MARK + "/default"));
        refused(RefusalCode.NOT_FOUND, given().queryParam("include", "meta")
            .get("/api/" + MARK + "/default/mark-absent"));
        DatabaseResource.execute("REVOKE SELECT ON documents.document FROM " + DatabaseResource.RUNTIME);
        try {
            refused(RefusalCode.UNEXPECTED_FAILURE, given().header("Kumbuka-Request-Id", MARK)
                .queryParam("include", "meta").get(document));
        } finally {
            DatabaseResource.execute("GRANT SELECT ON documents.document TO " + DatabaseResource.RUNTIME);
        }
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.READER,
        augmentors = CallerPermissions.class)
    void no_refusal_of_the_reader_gives_the_marked_value_back() {
        refused(RefusalCode.SCOPE_READ_ONLY, json().body(body("mark-reader", MARK)).post(FOLDER));
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    void no_refusal_of_a_digest_gives_the_marked_value_back() {
        String digest = "/api/" + DatabaseResource.VISIBLE + ":digest";
        String foreign = new DigestCursor(UUID.fromString(DatabaseResource.TENANT), MARK, "default", MARK).write();

        refused(RefusalCode.PAYLOAD_MALFORMED, json().body("{" + MARK).post(digest));
        refused(RefusalCode.ARGUMENT_UNKNOWN, json().body("{\"" + MARK + "\":1}").post(digest));
        refused(RefusalCode.ARGUMENT_UNKNOWN, given().queryParam(MARK, "1").post(digest));
        refused(RefusalCode.ARGUMENT_MISSING, mcp("documents_digest", "{\"after\":\"" + MARK + "\"}"));
        refused(RefusalCode.ARGUMENT_INVALID, mcp("documents_digest", "{\"scope\":\"" + DatabaseResource.VISIBLE
            + "\",\"after\":[\"" + MARK + "\"]}"));
        refused(RefusalCode.ADDRESS_MALFORMED, json().post("/api/" + MARK + "_x:digest"));
        refused(RefusalCode.VERB_NOT_CARRIED, json().body("{}").post("/api/" + DatabaseResource.VISIBLE + ":" + MARK));
        refused(RefusalCode.PAGE_SIZE_REJECTED, json().body("{\"page_size\":\"" + MARK + "\"}").post(digest));
        refused(RefusalCode.CURSOR_MALFORMED, json().body("{\"after\":\"" + MARK + "\"}").post(digest));
        refused(RefusalCode.CURSOR_FOREIGN, json().body("{\"after\":\"" + foreign + "\"}").post(digest));
        refused(RefusalCode.NOT_FOUND, json().post("/api/" + MARK + ":digest"));
        DatabaseResource.execute("REVOKE SELECT ON documents.folder FROM " + DatabaseResource.RUNTIME);
        try {
            refused(RefusalCode.UNEXPECTED_FAILURE, given().header("Kumbuka-Request-Id", MARK).post(digest));
        } finally {
            DatabaseResource.execute("GRANT SELECT ON documents.folder TO " + DatabaseResource.RUNTIME);
        }
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    void no_refusal_of_a_filtered_query_gives_the_marked_value_back() {
        String folder = "/api/" + DatabaseResource.VISIBLE + "/*";
        String query = "/api/" + DatabaseResource.VISIBLE + "/default/$query";

        refused(RefusalCode.PREDICATE_UNKNOWN, given().queryParam("target", "document")
            .queryParam("filter", "author eq '" + MARK + "'").get(folder));
        refused(RefusalCode.PREDICATE_UNKNOWN, json().body("{\"target\":\"document\",\"filter\":\"editor eq '"
            + MARK + "'\"}").post(query));
        refused(RefusalCode.PREDICATE_UNKNOWN, mcp("documents_query", "{\"scope\":\"" + DatabaseResource.VISIBLE
            + "\",\"folder\":\"*\",\"target\":\"document\",\"filter\":\"author eq '" + MARK + "'\"}"));
        refused(RefusalCode.ARGUMENT_INVALID, given().queryParam("target", "document")
            .queryParam("filter", "slug eq '" + MARK + "' and (").get(folder));
        refused(RefusalCode.ARGUMENT_INVALID, given().queryParam("target", "document")
            .queryParam("filter", "tolower(title) eq '" + MARK + "'").get(folder));
        refused(RefusalCode.ARGUMENT_INVALID, given().queryParam("target", "document").queryParam("count", true)
            .queryParam("filter", "trashed_by eq '" + MARK + "'").get(folder));
        refused(RefusalCode.ARGUMENT_INVALID, given().queryParam("target", "document").queryParam("count", true)
            .queryParam("filter", "creator eq '" + MARK + "'").get(folder));
        refused(RefusalCode.ARGUMENT_UNKNOWN, json().body("{\"target\":\"document\",\"" + MARK + "\":1}")
            .post(query));
        refused(RefusalCode.CURSOR_FOREIGN, given().queryParam("target", "document")
            .queryParam("filter", "slug ne '" + MARK + "'").queryParam("after", new PageCursor(
                UUID.fromString(DatabaseResource.TENANT), DatabaseResource.VISIBLE, "*", "document", SortKey.SLUG,
                false, PageCursor.UNFILTERED, Instant.parse("2026-12-14T06:00:00Z"), "default", MARK).write())
            .get(folder));
        refused(RefusalCode.NOT_FOUND, given().queryParam("target", "document")
            .queryParam("filter", "author eq '" + MARK + "'").get("/api/" + MARK + "/*"));
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    @OidcSecurity(claims = @Claim(key = "azp", value = WithoutRealm.CONSOLE))
    void no_refusal_of_an_erasure_gives_the_marked_value_back() {
        byte[] bytes = AttachmentCalls.pdf("mark erasure");
        String digest = AttachmentCalls.sha256(bytes);
        Response uploaded = AttachmentCalls.uploaded(DatabaseResource.VISIBLE, bytes, "application/pdf");
        assertThat(uploaded.statusCode()).as(uploaded.asString()).isEqualTo(201);
        ExpandCalls.document(DatabaseResource.VISIBLE, "mark-attachment");
        ExpandCalls.section(DatabaseResource.VISIBLE, "mark-attachment", "intro", "See ![it](/attachments/"
            + DatabaseResource.VISIBLE + "/file/" + digest + ").");

        refused(RefusalCode.ATTACHMENT_REFERENCED, json().header("If-Match", "\"" + MARK + "\"")
            .header("Idempotency-Key", MARK).post(AttachmentCalls.erasePath(DatabaseResource.VISIBLE, "file", digest)));
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    @OidcSecurity(claims = @Claim(key = "azp", value = WithoutRealm.CONSOLE))
    void no_refusal_of_a_start_of_an_export_gives_the_marked_value_back() {
        String scope = "mark-export";
        String scopeId = DatabaseResource.scope(scope);
        String running = UUID.randomUUID().toString();
        DatabaseResource.execute("INSERT INTO documents.export_job (id, tenant_id, scope_id, state, requested_by, "
            + "created_at, started_at) VALUES ('" + running + "', '" + DatabaseResource.TENANT + "', '" + scopeId
            + "', 'running', '" + DatabaseResource.WRITER + "', now(), now())");

        refused(RefusalCode.EXPORT_RUNNING, json().header("Idempotency-Key", MARK).body("{\"filter\":\"slug eq '"
            + MARK + "'\"}").post("/api/" + scope + "/admin/exports"));
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    @OidcSecurity(claims = @Claim(key = "azp", value = WithoutRealm.CONSOLE))
    void no_refusal_of_a_declaration_of_a_folder_gives_the_marked_value_back() {
        String scope = "mark-declare";
        String scopeId = DatabaseResource.scope(scope);
        FolderCalls.seeded(DatabaseResource.TENANT, scopeId, "reports", false, "2026-12-24T06:00:00Z");

        refused(RefusalCode.DECLARATION_CONFLICT, json().header("If-Match", "\"2026-12-24T06:00:00Z\"")
            .header("Idempotency-Key", MARK).body("{\"title\":\"" + MARK + "\",\"purpose\":\"" + MARK + "\","
                + "\"fields\":{\"link\":{\"type\":\"ref\",\"description\":\"" + MARK + "\",\"target\":"
                + "[\"reports\"],\"inverse\":\"title\"}}}").post("/api/" + scope + "/admin/reports:declare"));
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    @OidcSecurity(claims = @Claim(key = "azp", value = WithoutRealm.CONSOLE))
    void no_refusal_of_a_target_of_a_reference_field_gives_the_marked_value_back() {
        String scope = "mark-refs";
        DatabaseResource.scope(scope);
        ValueCalls.declared(scope, "reports", "{\"link\":{\"type\":\"ref\"}}");

        refused(RefusalCode.REFERENCE_UNRESOLVED, json().body("{\"slug\":\"mark-elsewhere\",\"fields\":{\"title\":\""
            + MARK + "\",\"purpose\":\"p\",\"language\":\"en\"},\"values\":{\"link\":\"documents://" + MARK
            + "-scope/reports/other\"}}").post("/api/" + scope + "/reports"));
        refused(RefusalCode.RELATION_CYCLE, mcp("documents_create", "{\"scope\":\"" + scope + "\",\"folder\":"
            + "\"reports\",\"slug\":\"" + MARK + "\",\"fields\":{\"title\":\"" + MARK + "\",\"purpose\":\"p\","
            + "\"language\":\"en\"},\"values\":{\"link\":\"documents://" + scope + "/reports/" + MARK + "\"}}"));
    }

    /** Lays down a document as the caller, and answers its REST path. */
    private static String created(String slug, String title, String idempotencyKey) {
        Response answer = json().header("Idempotency-Key", idempotencyKey).body(body(slug, title)).post(FOLDER);
        assertThat(answer.statusCode()).as(answer.asString()).isEqualTo(201);
        String address = answer.jsonPath().getString("address");
        return "/api/" + address.substring(address.indexOf("://") + 3);
    }

    /** That {@code answer} is the refusal {@code code}, on its surface, and gives the marked value back nowhere. */
    private static void refused(RefusalCode code, Response answer) {
        String body = answer.asString();
        if (body.contains("\"jsonrpc\"")) {
            assertThat(answer.jsonPath().getBoolean("result.isError")).as(body).isTrue();
            assertThat(answer.jsonPath().getString("result.structuredContent.reason")).as(body).isEqualTo(code.name());
        } else {
            assertThat(answer.statusCode()).as(body).isEqualTo(code.status());
            assertThat(answer.jsonPath().getString("reason")).as(body).isEqualTo(code.name());
        }
        assertThat(body).as("the answer to %s", code).doesNotContain(MARK);
        assertThat(answer.headers().toString()).as("the headers of the answer to %s", code).doesNotContain(MARK);
    }

    private static Response mcp(String tool, String arguments) {
        return json().body("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{\"name\":\"" + tool
            + "\",\"arguments\":" + arguments + "}}").post("/mcp");
    }

    private static RequestSpecification json() {
        return given().contentType("application/json");
    }

    private static String body(String slug, String title) {
        return "{\"slug\":\"" + slug + "\",\"fields\":{\"title\":\"" + title + "\",\"purpose\":\"A probe.\","
            + "\"language\":\"en\"}}";
    }

    private static String edit(String title) {
        return "{\"fields\":{\"title\":\"" + title + "\"}}";
    }
}
