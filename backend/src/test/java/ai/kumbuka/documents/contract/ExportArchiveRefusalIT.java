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
import ai.kumbuka.documents.platform.CallerPermissions;
import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.ClaimType;
import io.quarkus.test.security.oidc.OidcSecurity;
import io.restassured.response.Response;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static ai.kumbuka.documents.contract.AttachmentCalls.refused;
import static ai.kumbuka.documents.contract.ExportCalls.delete;
import static ai.kumbuka.documents.contract.ExportCalls.exports;
import static ai.kumbuka.documents.contract.ExportCalls.fetch;
import static ai.kumbuka.documents.contract.ExportCalls.filePath;
import static ai.kumbuka.documents.contract.ExportCalls.list;
import static ai.kumbuka.documents.contract.ExportCalls.rows;
import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Every code of the listing of the export jobs, of the fetch of an object of
 * an archive and of the deletion of a job, raised on exactly that route
 * (C8.8), against the running service, PostgreSQL under the runtime role and
 * SeaweedFS: the challenge to an anonymous call, the header, the arguments
 * and the form of the path, the scope's visibility, the permission
 * ({@code SCOPE_READ_ONLY} for {@code documents-reader}), the reserved path --
 * a token of the console with {@code act}, a token of another client and a
 * token without {@code azp} --, the waiting or running job, the methods each
 * path does not carry with its {@code Allow} -- {@code HEAD} and
 * {@code OPTIONS} among them, whose code a {@code HEAD} answers without a
 * body, so that it is read on the {@code OPTIONS} --, and the unexpected
 * failure; no
 * refused deletion deletes a row. A path with a colon stays what it was: a
 * {@code GET} or a {@code DELETE} on the path of a restore or an unprotect
 * under a folder named {@code exports} is refused with {@code Allow: POST}.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@WithTestResource(ObjectStoreResource.class)
@TestProfile(WithoutRealm.class)
class ExportArchiveRefusalIT {

    private static final String TENANT = DatabaseResource.TENANT;
    private static final String SCOPE = "archive-refusals";
    private static final String ABSENT_JOB = "0b1c2d3e-4f50-4617-8899-aabbccddeeff";
    private static final String DIGEST = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    @OidcSecurity(claims = @Claim(key = "azp", value = WithoutRealm.CONSOLE))
    void the_listing_raises_each_of_its_codes_on_its_route() {
        DatabaseResource.scope(SCOPE);
        String otherScope = "archive-refusals-other";
        String otherId = DatabaseResource.scope(otherScope);
        ExportCalls.seedEnded(TENANT, otherId, "0b1c2d3e-4f50-4617-8899-aabbccdd3001", "done",
            "2026-12-20T10:00:00Z", DIGEST);
        ExportCalls.seedEnded(TENANT, otherId, "0b1c2d3e-4f50-4617-8899-aabbccdd3002", "done",
            "2026-12-21T10:00:00Z", DIGEST);
        String foreignCursor = list(otherScope, Map.of("page_size", 1)).jsonPath().getString("next_cursor");
        assertThat(foreignCursor).isNotBlank();
        String unreferencedCursor = new ai.kumbuka.documents.domain.UnreferencedCursor(
            java.util.UUID.fromString(TENANT), SCOPE, "file/" + DIGEST).write();

        refused(given().header("Kumbuka-Surface", "console").get(exports(SCOPE)), "HEADER_INVALID", 400, null);
        Response unknown = list(SCOPE, Map.of("state", "done"));
        refused(unknown, "ARGUMENT_UNKNOWN", 400, "export_list");
        assertThat(unknown.jsonPath().getList("data.accepts")).containsExactly("page_size", "after");
        for (Object size : List.of(0, 201, "fifty")) {
            Response rejected = list(SCOPE, Map.of("page_size", size));
            refused(rejected, "PAGE_SIZE_REJECTED", 400, "export_list");
            assertThat(rejected.jsonPath().getList("data.offenders")).containsExactly("page_size");
        }
        Response malformed = list(SCOPE, Map.of("after", "not a cursor"));
        refused(malformed, "CURSOR_MALFORMED", 400, "export_list");
        assertThat(malformed.jsonPath().getList("data.offenders")).containsExactly("after");
        for (String foreign : List.of(foreignCursor, unreferencedCursor)) {
            Response answer = list(SCOPE, Map.of("after", foreign));
            refused(answer, "CURSOR_FOREIGN", 400, "export_list");
            assertThat(answer.jsonPath().getList("data.offenders")).containsExactly("after");
        }
        Response scopeMalformed = list("Upper-Scope", Map.of());
        refused(scopeMalformed, "ADDRESS_MALFORMED", 400, "export_list");
        assertThat(scopeMalformed.jsonPath().getList("data.offenders")).containsExactly("scope");
        refused(list(DatabaseResource.PRIVATE, Map.of()), "NOT_FOUND", 404, null);
        refused(list("archive-nowhere", Map.of()), "NOT_FOUND", 404, null);
        for (Response method : List.of(given().body("{}").put(exports(SCOPE)), given().body("{}").patch(exports(SCOPE)),
                given().delete(exports(SCOPE)))) {
            refused(method, "VERB_NOT_CARRIED", 405, null);
            assertThat(method.header("Allow")).as(method.asString()).isEqualTo("GET, POST");
            assertThat(method.jsonPath().getList("data.accepts")).containsExactly("export_list", "export");
        }
        DatabaseResource.execute("REVOKE SELECT ON documents.export_job FROM " + DatabaseResource.RUNTIME);
        try {
            Response failed = list(SCOPE, Map.of());
            refused(failed, "UNEXPECTED_FAILURE", 500, "export_list");
            assertThat(failed.jsonPath().getString("data.reference")).isNotBlank();
        } finally {
            DatabaseResource.execute("GRANT SELECT ON documents.export_job TO " + DatabaseResource.RUNTIME);
        }
        Response listed = list(SCOPE, Map.of());
        assertThat(listed.statusCode()).as(listed.asString()).isEqualTo(200);
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    @OidcSecurity(claims = @Claim(key = "azp", value = WithoutRealm.CONSOLE))
    void the_fetch_raises_each_of_its_codes_on_its_route() {
        String scope = "archive-refusals-fetch";
        String scopeId = DatabaseResource.scope(scope);
        DatabaseResource.scope(SCOPE);
        String running = "0b1c2d3e-4f50-4617-8899-aabbccdd3003";
        ExportCalls.seedJob(TENANT, scopeId, running, "running", ago(5), ago(4));
        String path = filePath(scope, running, "manifest.json");

        refused(given().header("Kumbuka-Surface", "console").get(path), "HEADER_INVALID", 400, null);
        refused(given().queryParam("download", "1").get(path), "ARGUMENT_UNKNOWN", 400, "export_fetch");
        for (String job : List.of(running.toUpperCase(java.util.Locale.ROOT), running.replace("-", ""), "job")) {
            Response answer = fetch(scope, job, "manifest.json");
            refused(answer, "ADDRESS_MALFORMED", 400, "export_fetch");
            assertThat(answer.jsonPath().getList("data.offenders")).as(job).containsExactly("job");
        }
        for (String file : List.of("part-0.zip", "part-01.zip", "part-2147483648.zip", "PART-1.zip", "part-1.ZIP",
                "manifest.JSON")) {
            Response answer = fetch(scope, running, file);
            refused(answer, "ADDRESS_MALFORMED", 400, "export_fetch");
            assertThat(answer.jsonPath().getList("data.offenders")).as(file).containsExactly("file");
        }
        Response scopeMalformed = fetch("Upper-Scope", running, "manifest.json");
        refused(scopeMalformed, "ADDRESS_MALFORMED", 400, "export_fetch");
        assertThat(scopeMalformed.jsonPath().getList("data.offenders")).containsExactly("scope");
        refused(fetch(scope, ABSENT_JOB, "manifest.json"), "NOT_FOUND", 404, null);
        refused(fetch(SCOPE, running, "manifest.json"), "NOT_FOUND", 404, null);
        refused(fetch(DatabaseResource.PRIVATE, running, "manifest.json"), "NOT_FOUND", 404, null);
        Response busy = fetch(scope, running, "part-1.zip");
        refused(busy, "EXPORT_RUNNING", 409, "export_fetch");
        assertThat(busy.jsonPath().getList("data.next.call"))
            .containsExactly("export_read /api/" + scope + "/admin/exports/" + running);
        for (Response method : List.of(given().body("{}").post(path), given().body("{}").put(path),
                given().body("{}").patch(path), given().delete(path))) {
            refused(method, "VERB_NOT_CARRIED", 405, null);
            assertThat(method.header("Allow")).as(method.asString()).isEqualTo("GET");
            assertThat(method.jsonPath().getList("data.accepts")).containsExactly("export_fetch");
        }
        DatabaseResource.execute("REVOKE SELECT ON documents.export_job FROM " + DatabaseResource.RUNTIME);
        try {
            Response failed = fetch(scope, running, "manifest.json");
            refused(failed, "UNEXPECTED_FAILURE", 500, "export_fetch");
            assertThat(failed.jsonPath().getString("data.reference")).isNotBlank();
        } finally {
            DatabaseResource.execute("GRANT SELECT ON documents.export_job TO " + DatabaseResource.RUNTIME);
        }
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    @OidcSecurity(claims = @Claim(key = "azp", value = WithoutRealm.CONSOLE))
    void the_deletion_raises_each_of_its_codes_on_its_route_and_no_refused_one_deletes_a_row() {
        String scope = "archive-refusals-delete";
        String scopeId = DatabaseResource.scope(scope);
        DatabaseResource.scope(SCOPE);
        String running = "0b1c2d3e-4f50-4617-8899-aabbccdd3004";
        ExportCalls.seedJob(TENANT, scopeId, running, "running", ago(5), ago(4));
        String failed = "0b1c2d3e-4f50-4617-8899-aabbccdd3005";
        ExportCalls.seedEnded(TENANT, scopeId, failed, "failed", "2026-12-20T10:00:00Z", null);
        String path = exports(scope) + "/" + failed;

        refused(given().header("Kumbuka-Surface", "console").delete(path), "HEADER_INVALID", 400, null);
        refused(given().queryParam("force", "true").delete(path), "ARGUMENT_UNKNOWN", 400, "export_delete");
        for (String body : List.of("{}", "{\"force\":true}")) {
            refused(given().contentType("application/json").body(body).delete(path), "ARGUMENT_UNKNOWN", 400,
                "export_delete");
        }
        for (String job : List.of(failed.toUpperCase(java.util.Locale.ROOT), failed.replace("-", ""), "job")) {
            Response answer = delete(scope, job);
            refused(answer, "ADDRESS_MALFORMED", 400, "export_delete");
            assertThat(answer.jsonPath().getList("data.offenders")).as(job).containsExactly("job");
        }
        Response scopeMalformed = delete("Upper-Scope", failed);
        refused(scopeMalformed, "ADDRESS_MALFORMED", 400, "export_delete");
        assertThat(scopeMalformed.jsonPath().getList("data.offenders")).containsExactly("scope");
        refused(delete(scope, ABSENT_JOB), "NOT_FOUND", 404, null);
        refused(delete(SCOPE, failed), "NOT_FOUND", 404, null);
        refused(delete(DatabaseResource.PRIVATE, failed), "NOT_FOUND", 404, null);
        Response busy = delete(scope, running);
        refused(busy, "EXPORT_RUNNING", 409, "export_delete");
        assertThat(busy.jsonPath().getList("data.next.call"))
            .containsExactly("export_read /api/" + scope + "/admin/exports/" + running);
        for (Response method : List.of(given().body("{}").post(path), given().body("{}").put(path),
                given().body("{}").patch(path))) {
            refused(method, "VERB_NOT_CARRIED", 405, null);
            assertThat(method.header("Allow")).as(method.asString()).isEqualTo("GET, DELETE");
            assertThat(method.jsonPath().getList("data.accepts")).containsExactly("export_read", "export_delete");
        }
        DatabaseResource.execute("REVOKE DELETE ON documents.export_job FROM " + DatabaseResource.RUNTIME);
        try {
            Response unexpected = delete(scope, failed);
            refused(unexpected, "UNEXPECTED_FAILURE", 500, "export_delete");
            assertThat(unexpected.jsonPath().getString("data.reference")).isNotBlank();
        } finally {
            DatabaseResource.execute("GRANT DELETE ON documents.export_job TO " + DatabaseResource.RUNTIME);
        }

        assertThat(rows(failed)).as("no refused deletion deleted the row").isEqualTo(1);
        assertThat(rows(running)).isEqualTo(1);
        Response deleted = delete(scope, failed);
        assertThat(deleted.statusCode()).as(deleted.asString()).isEqualTo(200);
        assertThat(rows(failed)).isZero();
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.READER, augmentors = CallerPermissions.class)
    @OidcSecurity(claims = @Claim(key = "azp", value = WithoutRealm.CONSOLE))
    void the_reader_is_refused_with_scope_read_only_on_the_three_routes() {
        String scope = "archive-refusals-reader";
        String scopeId = DatabaseResource.scope(scope);
        String done = "0b1c2d3e-4f50-4617-8899-aabbccdd3006";
        ExportCalls.seedEnded(TENANT, scopeId, done, "done", "2026-12-20T10:00:00Z", DIGEST);

        refused(list(scope, Map.of()), "SCOPE_READ_ONLY", 403, "export_list");
        refused(fetch(scope, done, "manifest.json"), "SCOPE_READ_ONLY", 403, "export_fetch");
        refused(delete(scope, done), "SCOPE_READ_ONLY", 403, "export_delete");

        assertThat(rows(done)).isEqualTo(1);
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    @OidcSecurity(claims = {@Claim(key = "azp", value = WithoutRealm.CONSOLE),
        @Claim(key = "act", value = "{\"sub\":\"probe-agent\"}", type = ClaimType.JSON_OBJECT)})
    void a_token_of_the_console_with_an_actor_is_refused_on_the_three_routes() {
        delegated("archive-delegated-actor");
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    @OidcSecurity(claims = @Claim(key = "azp", value = WithoutRealm.OTHER_CLIENT))
    void a_token_of_another_client_is_refused_on_the_three_routes() {
        delegated("archive-delegated-client");
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    @OidcSecurity(claims = @Claim(key = "scope", value = "openid"))
    void a_token_without_a_client_is_refused_on_the_three_routes() {
        delegated("archive-delegated-unnamed");
    }

    @Test
    void an_anonymous_call_is_answered_with_the_challenge_on_the_three_routes() {
        for (Response anonymous : List.of(list(SCOPE, Map.of()), fetch(SCOPE, ABSENT_JOB, "manifest.json"),
                delete(SCOPE, ABSENT_JOB), given().put(exports(SCOPE) + "/" + ABSENT_JOB + "/part-1.zip"))) {
            assertThat(anonymous.statusCode()).as(anonymous.asString()).isEqualTo(401);
            assertThat(anonymous.header("WWW-Authenticate")).isEqualTo("Bearer");
        }
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    @OidcSecurity(claims = @Claim(key = "azp", value = WithoutRealm.CONSOLE))
    void a_get_or_a_delete_on_the_path_of_a_restore_or_an_unprotect_under_exports_stays_not_carried() {
        String admin = "/api/" + DatabaseResource.VISIBLE + "/admin/exports/kept-colon";
        for (Response restore : List.of(given().get(admin + ":restore"), given().delete(admin + ":restore"))) {
            refused(restore, "VERB_NOT_CARRIED", 405, null);
            assertThat(restore.header("Allow")).as(restore.asString()).isEqualTo("POST");
            assertThat(restore.jsonPath().getList("data.accepts")).containsExactly("restore");
        }
        for (Response unprotect : List.of(given().get(admin + "/intro:unprotect"),
                given().delete(admin + "/intro:unprotect"))) {
            refused(unprotect, "VERB_NOT_CARRIED", 405, null);
            assertThat(unprotect.header("Allow")).as(unprotect.asString()).isEqualTo("POST");
            assertThat(unprotect.jsonPath().getList("data.accepts")).containsExactly("unprotect");
        }
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    @OidcSecurity(claims = @Claim(key = "azp", value = WithoutRealm.CONSOLE))
    void head_and_options_are_not_carried_on_the_three_paths_of_the_export_with_the_allow_of_each() {
        String scope = "archive-refusals-head";
        String scopeId = DatabaseResource.scope(scope);
        String done = "0b1c2d3e-4f50-4617-8899-aabbccdd3007";
        ExportCalls.seedEnded(TENANT, scopeId, done, "done", "2026-12-20T10:00:00Z", DIGEST);
        Map<String, String> allow = new java.util.LinkedHashMap<>();
        allow.put(exports(scope), "GET, POST");
        allow.put(exports(scope) + "/" + done, "GET, DELETE");
        allow.put(filePath(scope, done, "manifest.json"), "GET");
        Map<String, List<String>> accepts = Map.of(exports(scope), List.of("export_list", "export"),
            exports(scope) + "/" + done, List.of("export_read", "export_delete"),
            filePath(scope, done, "manifest.json"), List.of("export_fetch"));

        for (Map.Entry<String, String> path : allow.entrySet()) {
            Response head = given().head(path.getKey());
            assertThat(head.statusCode()).as("HEAD " + path.getKey()).isEqualTo(405);
            assertThat(head.header("Allow")).as("HEAD " + path.getKey()).isEqualTo(path.getValue());
            assertThat(head.header(AttachmentCalls.REDIRECT)).isNull();
            assertThat(head.header("Content-Disposition")).as("no object is answered").isNull();

            Response options = given().options(path.getKey());
            refused(options, "VERB_NOT_CARRIED", 405, null);
            assertThat(options.header("Allow")).as("OPTIONS " + path.getKey()).isEqualTo(path.getValue());
            assertThat(options.jsonPath().getList("data.accepts")).containsExactlyElementsOf(accepts.get(path.getKey()));
        }
        assertThat(rows(done)).isEqualTo(1);
    }

    /** That the listing, the fetch and the deletion are refused with ACTOR_DELEGATED, and nothing is deleted. */
    private static void delegated(String scope) {
        String scopeId = DatabaseResource.scope(scope);
        String done = java.util.UUID.nameUUIDFromBytes(scope.getBytes(java.nio.charset.StandardCharsets.UTF_8))
            .toString();
        ExportCalls.seedEnded(TENANT, scopeId, done, "done", "2026-12-20T10:00:00Z", DIGEST);

        refused(list(scope, Map.of()), "ACTOR_DELEGATED", 403, "export_list");
        refused(fetch(scope, done, "manifest.json"), "ACTOR_DELEGATED", 403, "export_fetch");
        refused(delete(scope, done), "ACTOR_DELEGATED", 403, "export_delete");

        assertThat(rows(done)).as("nothing is deleted").isEqualTo(1);
    }

    private static String ago(long minutes) {
        return Instant.now().minus(Duration.ofMinutes(minutes)).toString();
    }
}
