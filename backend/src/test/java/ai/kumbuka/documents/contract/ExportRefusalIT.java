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

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static ai.kumbuka.documents.contract.AttachmentCalls.refused;
import static ai.kumbuka.documents.contract.ExportCalls.exports;
import static ai.kumbuka.documents.contract.ExportCalls.read;
import static ai.kumbuka.documents.contract.ExportCalls.start;
import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Every code of the start of an export and of the read of an export job,
 * raised on exactly that route (C8.8), against the running service,
 * PostgreSQL under the runtime role and SeaweedFS: the challenge to an
 * anonymous call, the header, the arguments and the form of the filter, the
 * scope's visibility, the permission, the reserved path -- a token of the
 * console with {@code act}, a token of another client and a token without
 * {@code azp} --, the resolution of the filter, the waiting or running job,
 * the methods the paths do not carry -- the path of the start carries the
 * listing on {@code GET} beside it, the path of a job its deletion on
 * {@code DELETE} beside its read, and a path of three segments the fetch on
 * {@code GET} --, and the unexpected failure; and no refused start lays a job
 * down. The segment {@code exports} is no reserved
 * folder: a document of a folder of that name is restored and its section
 * unprotected on their own routes.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@WithTestResource(ObjectStoreResource.class)
@TestProfile(WithoutRealm.class)
class ExportRefusalIT {

    private static final String SCOPE = "export-refusals";
    private static final String ABSENT_JOB = "0b1c2d3e-4f50-4617-8899-aabbccddeeff";

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    @OidcSecurity(claims = @Claim(key = "azp", value = WithoutRealm.CONSOLE))
    void the_start_raises_each_of_its_codes_on_its_route_and_lays_no_job_down() {
        String scopeId = DatabaseResource.scope(SCOPE);
        String busyScope = "export-refusals-busy";
        String busyId = DatabaseResource.scope(busyScope);
        String busy = UUID.randomUUID().toString();
        ExportCalls.seedJob(DatabaseResource.TENANT, busyId, busy, "running", Instant.now().toString(),
            Instant.now().toString());

        refused(given().header("Kumbuka-Surface", "console").contentType("application/json").body("{}")
            .post(exports(SCOPE)), "HEADER_INVALID", 400, null);
        Response query = given().queryParam("filter", "slug eq 'a'").post(exports(SCOPE));
        refused(query, "ARGUMENT_UNKNOWN", 400, "export");
        assertThat(query.jsonPath().getList("data.accepts")).containsExactly("filter");
        Response member = start(SCOPE, "{\"folder\":\"default\"}");
        refused(member, "ARGUMENT_UNKNOWN", 400, "export");
        assertThat(member.jsonPath().getList("data.accepts")).containsExactly("filter");
        refused(start(SCOPE, "[1]"), "PAYLOAD_MALFORMED", 400, "export");
        refused(start(SCOPE, "{\"filter\":"), "PAYLOAD_MALFORMED", 400, "export");
        for (String invalid : List.of("{\"filter\":7}", "{\"filter\":\"slug eq\"}", "{\"filter\":[\"a\"]}")) {
            Response answer = start(SCOPE, invalid);
            refused(answer, "ARGUMENT_INVALID", 400, "export");
            assertThat(answer.jsonPath().getList("data.offenders")).as(invalid).containsExactly("filter");
        }
        Response malformed = start("Upper-Scope", "{}");
        refused(malformed, "ADDRESS_MALFORMED", 400, "export");
        assertThat(malformed.jsonPath().getList("data.offenders")).containsExactly("scope");
        refused(start(DatabaseResource.PRIVATE, "{}"), "NOT_FOUND", 404, null);
        refused(start("export-nowhere", "{}"), "NOT_FOUND", 404, null);
        Response unknown = start(SCOPE, "{\"filter\":\"author eq 'someone'\"}");
        refused(unknown, "PREDICATE_UNKNOWN", 422, "export");
        assertThat(unknown.jsonPath().getList("data.offenders")).containsExactly("filter.author");
        Response running = start(busyScope, "{}");
        refused(running, "EXPORT_RUNNING", 409, "export");
        assertThat(running.jsonPath().getList("data.next.call"))
            .containsExactly("export_read /api/" + busyScope + "/admin/exports/" + busy);
        for (Response method : List.of(given().body("{}").put(exports(SCOPE)),
                given().body("{}").patch(exports(SCOPE)), given().delete(exports(SCOPE)))) {
            refused(method, "VERB_NOT_CARRIED", 405, null);
            assertThat(method.header("Allow")).as(method.asString()).isEqualTo("GET, POST");
            assertThat(method.jsonPath().getList("data.accepts")).containsExactly("export_list", "export");
        }
        Response listing = given().get(exports(SCOPE));
        assertThat(listing.statusCode()).as("a GET on the path of the start is the listing: " + listing.asString())
            .isEqualTo(200);
        assertThat(listing.jsonPath().getList("objects")).isEmpty();
        DatabaseResource.execute("REVOKE INSERT ON documents.export_job FROM " + DatabaseResource.RUNTIME);
        try {
            Response failed = start(SCOPE, "{}");
            refused(failed, "UNEXPECTED_FAILURE", 500, "export");
            assertThat(failed.jsonPath().getString("data.reference")).isNotBlank();
        } finally {
            DatabaseResource.execute("GRANT INSERT ON documents.export_job TO " + DatabaseResource.RUNTIME);
        }

        assertThat(jobs(scopeId)).as("no refused start laid a job down").isZero();
        assertThat(jobs(busyId)).as("nor beside the running one").isEqualTo(1);
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    @OidcSecurity(claims = @Claim(key = "azp", value = WithoutRealm.CONSOLE))
    void the_read_raises_each_of_its_codes_on_its_route() {
        String scope = "export-refusals-read";
        String scopeId = DatabaseResource.scope(scope);
        DatabaseResource.scope(SCOPE);
        String job = UUID.randomUUID().toString();
        ExportCalls.seedJob(DatabaseResource.TENANT, scopeId, job, "running", Instant.now().toString(),
            Instant.now().toString());
        String path = exports(scope) + "/" + job;

        refused(given().header("Kumbuka-Surface", "console").get(path), "HEADER_INVALID", 400, null);
        Response query = given().queryParam("verbose", "1").get(path);
        refused(query, "ARGUMENT_UNKNOWN", 400, "export_read");
        for (String malformed : List.of(job.toUpperCase(java.util.Locale.ROOT), job.replace("-", ""), "job")) {
            Response answer = read(scope, malformed);
            refused(answer, "ADDRESS_MALFORMED", 400, "export_read");
            assertThat(answer.jsonPath().getList("data.offenders")).as(malformed).containsExactly("job");
        }
        Response scopeMalformed = read("Upper-Scope", job);
        refused(scopeMalformed, "ADDRESS_MALFORMED", 400, "export_read");
        assertThat(scopeMalformed.jsonPath().getList("data.offenders")).containsExactly("scope");
        refused(read(scope, ABSENT_JOB), "NOT_FOUND", 404, null);
        refused(read(SCOPE, job), "NOT_FOUND", 404, null);
        refused(read(DatabaseResource.PRIVATE, job), "NOT_FOUND", 404, null);
        for (Response method : List.of(given().post(path), given().body("{}").put(path),
                given().body("{}").patch(path))) {
            refused(method, "VERB_NOT_CARRIED", 405, null);
            assertThat(method.header("Allow")).as(method.asString()).isEqualTo("GET, DELETE");
            assertThat(method.jsonPath().getList("data.accepts")).containsExactly("export_read", "export_delete");
        }
        DatabaseResource.execute("REVOKE SELECT ON documents.export_job FROM " + DatabaseResource.RUNTIME);
        try {
            Response failed = read(scope, job);
            refused(failed, "UNEXPECTED_FAILURE", 500, "export_read");
            assertThat(failed.jsonPath().getString("data.reference")).isNotBlank();
        } finally {
            DatabaseResource.execute("GRANT SELECT ON documents.export_job TO " + DatabaseResource.RUNTIME);
        }
        Response standing = read(scope, job);
        assertThat(standing.statusCode()).as(standing.asString()).isEqualTo(200);
        assertThat(standing.jsonPath().getString("state")).isEqualTo("running");
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.READER, augmentors = CallerPermissions.class)
    @OidcSecurity(claims = @Claim(key = "azp", value = WithoutRealm.CONSOLE))
    void the_reader_is_refused_with_scope_read_only_on_both_routes() {
        String scopeId = DatabaseResource.scope(SCOPE);

        refused(start(SCOPE, "{}"), "SCOPE_READ_ONLY", 403, "export");
        refused(read(SCOPE, ABSENT_JOB), "SCOPE_READ_ONLY", 403, "export_read");

        assertThat(jobs(scopeId)).isZero();
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    @OidcSecurity(claims = {@Claim(key = "azp", value = WithoutRealm.CONSOLE),
        @Claim(key = "act", value = "{\"sub\":\"probe-agent\"}", type = ClaimType.JSON_OBJECT)})
    void a_token_of_the_console_with_an_actor_is_refused_on_both_routes() {
        delegated("export-delegated-actor");
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    @OidcSecurity(claims = @Claim(key = "azp", value = WithoutRealm.OTHER_CLIENT))
    void a_token_of_another_client_is_refused_on_both_routes() {
        delegated("export-delegated-client");
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    @OidcSecurity(claims = @Claim(key = "scope", value = "openid"))
    void a_token_without_a_client_is_refused_on_both_routes() {
        delegated("export-delegated-unnamed");
    }

    @Test
    void an_anonymous_call_is_answered_with_the_challenge_on_both_routes() {
        for (Response anonymous : List.of(start(SCOPE, "{}"), read(SCOPE, ABSENT_JOB), given().get(exports(SCOPE)),
                given().post(exports(SCOPE) + "/" + ABSENT_JOB))) {
            assertThat(anonymous.statusCode()).as(anonymous.asString()).isEqualTo(401);
            assertThat(anonymous.header("WWW-Authenticate")).isEqualTo("Bearer");
        }
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    @OidcSecurity(claims = @Claim(key = "azp", value = WithoutRealm.CONSOLE))
    void a_folder_named_exports_keeps_its_restore_and_its_unprotect() {
        String token = "2026-12-24T06:00:00Z";
        String admin = "/api/" + DatabaseResource.VISIBLE + "/admin/exports/kept";
        AdministrationCalls.seededIn(DatabaseResource.TENANT, DatabaseResource.VISIBLE_ID, "exports", "kept", token,
            "intro");

        MoveCalls.Answer refusedState = MoveCalls.rest(SectionCalls.json().header("If-Match", "\"" + token + "\"")
            .post(admin + "/intro:unprotect"));
        assertThat(refusedState.status()).as("an unprotect, decided by the state: " + refusedState.raw())
            .isEqualTo(409);
        assertThat(refusedState.reason()).isEqualTo("TRANSITION_REFUSED");
        assertThat(refusedState.body().getString("data.attempted")).isEqualTo("unprotect");
        MoveCalls.Answer restored = MoveCalls.rest(SectionCalls.json().header("If-Match", "\"" + token + "\"")
            .post(admin + ":restore"));
        assertThat(restored.status()).as(restored.raw()).isEqualTo(200);
        assertThat(restored.body().getString("address"))
            .isEqualTo("documents://" + DatabaseResource.VISIBLE + "/exports/kept");
        MoveCalls.Answer opened = MoveCalls.rest(SectionCalls.json().header("If-Match", "\"" + token + "\"")
            .post(admin + "/intro:unprotect"));
        assertThat(opened.status()).as(opened.raw()).isEqualTo(200);
        assertThat(opened.body().getBoolean("fields.protected")).isFalse();
        Response restoreByGet = given().get(admin + ":restore");
        refused(restoreByGet, "VERB_NOT_CARRIED", 405, null);
        assertThat(restoreByGet.header("Allow")).as("a GET on the path of a restore is no read of a job")
            .isEqualTo("POST");
        Response fetchPath = given().body("{}").post("/api/" + DatabaseResource.VISIBLE + "/admin/exports/a/b");
        refused(fetchPath, "VERB_NOT_CARRIED", 405, null);
        assertThat(fetchPath.header("Allow")).as("a path of three segments without a colon is the path of a fetch")
            .isEqualTo("GET");
        refused(given().body("{}").post("/api/" + DatabaseResource.VISIBLE + "/admin/exports/a/b/c"), "NOT_FOUND",
            404, null);
    }

    /** That the start and the read are refused with ACTOR_DELEGATED, and no job is laid down. */
    private static void delegated(String scope) {
        String scopeId = DatabaseResource.scope(scope);

        refused(start(scope, "{}"), "ACTOR_DELEGATED", 403, "export");
        refused(start(scope, "{\"filter\":\"author eq 'someone'\"}"), "ACTOR_DELEGATED", 403, "export");
        refused(read(scope, ABSENT_JOB), "ACTOR_DELEGATED", 403, "export_read");

        assertThat(jobs(scopeId)).as("nothing is laid down").isZero();
    }

    private static long jobs(String scopeId) {
        return DatabaseResource.asRuntime(DatabaseResource.TENANT, DatabaseResource.WRITER,
            "SELECT count(*) FROM export_job WHERE scope_id = '" + scopeId + "'");
    }
}
