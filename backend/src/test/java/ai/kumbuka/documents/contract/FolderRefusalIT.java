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
import ai.kumbuka.documents.surface.RefusalCode;
import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.ClaimType;
import io.quarkus.test.security.oidc.OidcSecurity;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import org.junit.jupiter.api.Test;

import java.util.List;

import static ai.kumbuka.documents.contract.FolderCalls.admin;
import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Every code each of the creation, the read, the withdrawal and the restore
 * of a folder on the administration surface declares, raised on that call
 * (C8.8; the declaration of a folder in {@code FolderDeclarationRefusalIT}), each with the marked value
 * {@link #MARK} in what the call sends where the call sends a value of its
 * own, and no answer gives the value back (DEC-0043 R18); every refusal
 * leaves the folders as they were. Against PostgreSQL under the real roles
 * (C22.3). The order of the checks is that of a restore: the challenge to an
 * anonymous call, {@code Kumbuka-Surface}, the route, the form of the path,
 * the body and the headers, the scope's visibility ({@code NOT_FOUND}), the
 * permission ({@code SCOPE_READ_ONLY}), the reserved path
 * ({@code ACTOR_DELEGATED}), the lock or the retirement of the scope
 * ({@code SCOPE_LOCKED}; a read reads there), then the rules of the folder.
 * The reserved path is held with an actor, with another client and without a
 * client for the three writing calls, and the read admits each of them.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
class FolderRefusalIT {

    static final String MARK = "markedf01d";

    private static final String TOKEN = "2026-12-24T06:00:00Z";
    private static final String STALE = "2026-01-01T00:00:00Z";
    private static final String SCOPE = "folder-refusals";

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    @OidcSecurity(claims = @Claim(key = "azp", value = WithoutRealm.CONSOLE))
    void a_declaration_raises_each_of_its_codes_and_lays_nothing_down() {
        String scopeId = DatabaseResource.scope(SCOPE);
        FolderCalls.declared(SCOPE, "taken");
        String rows = rows(scopeId);

        refused(RefusalCode.PAYLOAD_MALFORMED, "folder_create", marked().body("[\"" + MARK + "\"]")
            .post(admin(SCOPE) + "/folders"));
        refused(RefusalCode.ARGUMENT_UNKNOWN, "folder_create", marked().body("{\"selector\":\"a\",\"title\":\"t\","
            + "\"purpose\":\"p\",\"" + MARK + "\":\"" + MARK + "\"}").post(admin(SCOPE) + "/folders"));
        refused(RefusalCode.ARGUMENT_UNKNOWN, "folder_create", marked().queryParam("force", MARK)
            .body(FolderCalls.body("a", "t", "p")).post(admin(SCOPE) + "/folders"));
        Response missing = marked().body("{\"selector\":\"" + MARK + "\"}").post(admin(SCOPE) + "/folders");
        refused(RefusalCode.ARGUMENT_MISSING, "folder_create", missing);
        assertThat(missing.jsonPath().getList("data.offenders")).containsExactly("title", "purpose");
        Response invalid = marked().body(FolderCalls.body("Upper" + MARK, "t", "p")).post(admin(SCOPE) + "/folders");
        refused(RefusalCode.ARGUMENT_INVALID, "folder_create", invalid);
        assertThat(invalid.jsonPath().getList("data.offenders")).containsExactly("selector");
        refused(RefusalCode.ADDRESS_MALFORMED, "folder_create", marked().body(FolderCalls.body("a", "t", "p"))
            .post("/api/Upper" + MARK + "/admin/folders"));
        Response key = given().contentType("application/json").header("Idempotency-Key", MARK + "x".repeat(250))
            .body(FolderCalls.body("a", "t", "p")).post(admin(SCOPE) + "/folders");
        refused(RefusalCode.ARGUMENT_INVALID, "folder_create", key);
        assertThat(key.jsonPath().getList("data.offenders")).containsExactly("idempotency_key");
        refused(RefusalCode.NOT_FOUND, "folder_create", marked().body(FolderCalls.body("a", MARK, MARK))
            .post(admin(MARK) + "/folders"));
        refused(RefusalCode.NOT_FOUND, "folder_create", marked().body(FolderCalls.body("a", MARK, MARK))
            .post(admin(DatabaseResource.PRIVATE) + "/folders"));
        refused(RefusalCode.SCOPE_LOCKED, "folder_create", marked().body(FolderCalls.body(MARK, MARK, MARK))
            .post(admin(DatabaseResource.LOCKED) + "/folders"));
        refused(RefusalCode.SCOPE_LOCKED, "folder_create", marked().body(FolderCalls.body(MARK, MARK, MARK))
            .post(admin(DatabaseResource.ARCHIVED) + "/folders"));
        refused(RefusalCode.ADDRESS_OCCUPIED, "folder_create", marked().body(FolderCalls.body("taken", MARK, MARK))
            .post(admin(SCOPE) + "/folders"));
        given().contentType("application/json").header("Idempotency-Key", "folder-mark-key")
            .body(FolderCalls.body("keyed", "t", "p")).post(admin(SCOPE) + "/folders");
        refused(RefusalCode.IDEMPOTENCY_KEY_REUSED, "folder_create", given().contentType("application/json")
            .header("Idempotency-Key", "folder-mark-key").body(FolderCalls.body("keyed", MARK, MARK))
            .post(admin(SCOPE) + "/folders"));
        String keyed = rows(scopeId);
        Response header = marked().header("Kumbuka-Surface", MARK).body(FolderCalls.body("a", "t", "p"))
            .post(admin(SCOPE) + "/folders");
        refused(RefusalCode.HEADER_INVALID, null, header);
        refused(RefusalCode.VERB_NOT_CARRIED, null, marked().body("{}").put(admin(SCOPE) + "/folders"));
        DatabaseResource.execute("REVOKE INSERT ON documents.folder FROM " + DatabaseResource.RUNTIME);
        try {
            refused(RefusalCode.UNEXPECTED_FAILURE, "folder_create", marked()
                .body(FolderCalls.body(MARK, MARK, MARK)).post(admin(SCOPE) + "/folders"));
        } finally {
            DatabaseResource.execute("GRANT INSERT ON documents.folder TO " + DatabaseResource.RUNTIME);
        }

        assertThat(rows).as("the folders before the keyed declaration").isNotEqualTo(keyed);
        assertThat(rows(scopeId)).as("no refusal laid a folder down").isEqualTo(keyed);
        assertThat(FolderCalls.rows(scopeId, MARK)).isZero();
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    @OidcSecurity(claims = @Claim(key = "azp", value = WithoutRealm.CONSOLE))
    void a_read_raises_each_of_its_codes() {
        DatabaseResource.scope(SCOPE);

        refused(RefusalCode.ADDRESS_MALFORMED, "folder_read", given().header("Kumbuka-Request-Id", MARK)
            .get(admin(SCOPE) + "/folders/Upper" + MARK));
        refused(RefusalCode.ARGUMENT_UNKNOWN, "folder_read", given().queryParam("include", MARK)
            .get(admin(SCOPE) + "/folders/default"));
        refused(RefusalCode.NOT_FOUND, "folder_read", given().get(admin(SCOPE) + "/folders/" + MARK));
        refused(RefusalCode.NOT_FOUND, "folder_read", given().get(admin(MARK) + "/folders/default"));
        refused(RefusalCode.HEADER_INVALID, null, given().header("Kumbuka-Surface", MARK)
            .get(admin(SCOPE) + "/folders/default"));
        refused(RefusalCode.VERB_NOT_CARRIED, null, given().header("Kumbuka-Request-Id", MARK)
            .delete(admin(SCOPE) + "/folders/" + MARK));
        DatabaseResource.execute("REVOKE SELECT ON documents.folder FROM " + DatabaseResource.RUNTIME);
        try {
            FolderCalls.seeded(DatabaseResource.TENANT, DatabaseResource.scope(SCOPE), "readable", false, TOKEN);
            refused(RefusalCode.UNEXPECTED_FAILURE, "folder_read", given().header("Kumbuka-Request-Id", MARK)
                .get(admin(SCOPE) + "/folders/readable"));
        } finally {
            DatabaseResource.execute("GRANT SELECT ON documents.folder TO " + DatabaseResource.RUNTIME);
        }
        for (String scope : List.of(DatabaseResource.LOCKED, DatabaseResource.ARCHIVED)) {
            Response read = FolderCalls.read(scope, "default");
            assertThat(read.statusCode()).as(scope + ": a read reads a locked or retired scope: " + read.asString())
                .isEqualTo(200);
        }
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    @OidcSecurity(claims = @Claim(key = "azp", value = WithoutRealm.CONSOLE))
    void a_withdrawal_and_a_restore_raise_each_of_their_codes_and_change_nothing() {
        String scopeId = DatabaseResource.scope(SCOPE);
        FolderCalls.seeded(DatabaseResource.TENANT, scopeId, "open", false, TOKEN);
        FolderCalls.seeded(DatabaseResource.TENANT, scopeId, "closed", true, TOKEN);
        for (String scope : List.of(DatabaseResource.LOCKED_ID, DatabaseResource.ARCHIVED_ID)) {
            FolderCalls.seeded(DatabaseResource.TENANT, scope, "frozen-open", false, TOKEN);
            FolderCalls.seeded(DatabaseResource.TENANT, scope, "frozen-closed", true, TOKEN);
        }
        String rows = rows(scopeId);

        for (String call : List.of("withdraw", "restore")) {
            String name = "folder_" + call;
            String standing = call.equals("withdraw") ? "open" : "closed";
            String other = call.equals("withdraw") ? "closed" : "open";
            refused(RefusalCode.ADDRESS_MALFORMED, name, marked().post(admin(SCOPE) + "/Upper" + MARK + ":" + call));
            refused(RefusalCode.ARGUMENT_UNKNOWN, name, marked().queryParam("force", MARK)
                .header("If-Match", "\"" + TOKEN + "\"").post(admin(SCOPE) + "/" + standing + ":" + call));
            refused(RefusalCode.ARGUMENT_UNKNOWN, name, marked().body("{\"reason\":\"" + MARK + "\"}")
                .header("If-Match", "\"" + TOKEN + "\"").post(admin(SCOPE) + "/" + standing + ":" + call));
            refused(RefusalCode.PAYLOAD_MALFORMED, name, marked().body("[\"" + MARK + "\"]")
                .header("If-Match", "\"" + TOKEN + "\"").post(admin(SCOPE) + "/" + standing + ":" + call));
            refused(RefusalCode.NOT_FOUND, name, marked().header("If-Match", "\"" + TOKEN + "\"")
                .post(admin(SCOPE) + "/" + MARK + ":" + call));
            refused(RefusalCode.NOT_FOUND, name, marked().header("If-Match", "\"" + TOKEN + "\"")
                .post(admin(MARK) + "/" + standing + ":" + call));
            refused(RefusalCode.CONFLICT_TOKEN_MISSING, name, marked().post(admin(SCOPE) + "/" + standing + ":"
                + call));
            Response stale = marked().header("If-Match", "\"" + STALE + "\"").post(admin(SCOPE) + "/" + standing
                + ":" + call);
            refused(RefusalCode.CONFLICT_TOKEN_STALE, name, stale);
            assertThat(stale.jsonPath().getString("data.conflict_token")).as("the folder as it stands")
                .isEqualTo(FolderCalls.token(FolderCalls.read(SCOPE, standing)));
            refused(RefusalCode.TRANSITION_REFUSED, name, marked().header("If-Match", "\"" + TOKEN + "\"")
                .post(admin(SCOPE) + "/" + other + ":" + call));
            refused(RefusalCode.TRANSITION_REFUSED, name, marked().header("If-Match", "\"" + TOKEN + "\"")
                .post(admin(SCOPE) + "/default:" + call));
            for (String frozen : List.of(DatabaseResource.LOCKED, DatabaseResource.ARCHIVED)) {
                refused(RefusalCode.SCOPE_LOCKED, name, marked().header("If-Match", "\"" + TOKEN + "\"")
                    .post(admin(frozen) + "/frozen-" + standing + ":" + call));
            }
            refused(RefusalCode.HEADER_INVALID, null, marked().header("Kumbuka-Surface", MARK)
                .header("If-Match", "\"" + TOKEN + "\"").post(admin(SCOPE) + "/" + standing + ":" + call));
            refused(RefusalCode.VERB_NOT_CARRIED, null, marked().get(admin(SCOPE) + "/" + standing + ":" + call));
            DatabaseResource.execute("REVOKE UPDATE (withdrawn, conflict_token, updated_at, first_document_at) ON "
                + "documents.folder FROM " + DatabaseResource.RUNTIME);
            try {
                refused(RefusalCode.UNEXPECTED_FAILURE, name, marked().header("If-Match", "\"" + TOKEN + "\"")
                    .post(admin(SCOPE) + "/" + standing + ":" + call));
            } finally {
                DatabaseResource.execute("GRANT UPDATE (withdrawn, conflict_token, updated_at, first_document_at) ON "
                    + "documents.folder TO " + DatabaseResource.RUNTIME);
            }
        }

        assertThat(rows(scopeId)).as("no refusal changed a folder").isEqualTo(rows);
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.READER, augmentors = CallerPermissions.class)
    @OidcSecurity(claims = @Claim(key = "azp", value = WithoutRealm.CONSOLE))
    void a_reader_is_refused_the_three_writing_calls_with_scope_read_only_and_reads() {
        String scopeId = DatabaseResource.scope(SCOPE);
        FolderCalls.seeded(DatabaseResource.TENANT, scopeId, "read-open", false, TOKEN);
        FolderCalls.seeded(DatabaseResource.TENANT, scopeId, "read-closed", true, TOKEN);
        FolderCalls.seeded(DatabaseResource.TENANT, DatabaseResource.LOCKED_ID, "frozen-open", false, TOKEN);
        String rows = rows(scopeId);

        refused(RefusalCode.SCOPE_READ_ONLY, "folder_create", marked().body(FolderCalls.body(MARK, MARK, MARK))
            .post(admin(SCOPE) + "/folders"));
        refused(RefusalCode.SCOPE_READ_ONLY, "folder_create", marked().body(FolderCalls.body(MARK, MARK, MARK))
            .post(admin(DatabaseResource.LOCKED) + "/folders"));
        refused(RefusalCode.SCOPE_READ_ONLY, "folder_withdraw", marked().header("If-Match", "\"" + TOKEN + "\"")
            .post(admin(SCOPE) + "/read-open:withdraw"));
        refused(RefusalCode.SCOPE_READ_ONLY, "folder_withdraw", marked().header("If-Match", "\"" + TOKEN + "\"")
            .post(admin(DatabaseResource.LOCKED) + "/frozen-open:withdraw"));
        refused(RefusalCode.SCOPE_READ_ONLY, "folder_restore", marked().header("If-Match", "\"" + TOKEN + "\"")
            .post(admin(SCOPE) + "/read-closed:restore"));
        refused(RefusalCode.NOT_FOUND, "folder_withdraw", marked().header("If-Match", "\"" + TOKEN + "\"")
            .post(admin(SCOPE) + "/" + MARK + ":withdraw"));
        Response read = FolderCalls.read(SCOPE, "read-open");
        assertThat(read.statusCode()).as("the reader reads the folder: " + read.asString()).isEqualTo(200);
        assertThat(rows(scopeId)).as("no refusal changed a folder").isEqualTo(rows);
        assertThat(FolderCalls.rows(scopeId, MARK)).isZero();
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    @OidcSecurity(claims = {@Claim(key = "azp", value = WithoutRealm.CONSOLE),
        @Claim(key = "act", value = "{\"sub\":\"probe-agent\"}", type = ClaimType.JSON_OBJECT)})
    void a_token_of_the_console_with_an_actor_is_refused_the_three_writing_calls_and_reads() {
        delegated("folder-delegated-actor");
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    @OidcSecurity(claims = @Claim(key = "azp", value = WithoutRealm.OTHER_CLIENT))
    void a_token_of_another_client_is_refused_the_three_writing_calls_and_reads() {
        delegated("folder-delegated-client");
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    @OidcSecurity(claims = @Claim(key = "scope", value = "openid"))
    void a_token_without_a_client_is_refused_the_three_writing_calls_and_reads() {
        delegated("folder-delegated-unnamed");
    }

    @Test
    void an_anonymous_call_is_answered_with_the_challenge() {
        for (Response anonymous : List.of(given().contentType("application/json").body(FolderCalls.body("a", "t", "p"))
                .post(admin(SCOPE) + "/folders"), given().get(admin(SCOPE) + "/folders/default"),
                given().post(admin(SCOPE) + "/default:withdraw"), given().post(admin(SCOPE) + "/default:restore"),
                given().get(admin(SCOPE) + "/folders"))) {
            assertThat(anonymous.statusCode()).as(anonymous.asString()).isEqualTo(401);
            assertThat(anonymous.header("WWW-Authenticate")).isEqualTo("Bearer");
        }
    }

    /**
     * That a declaration, a withdrawal and a restore in the scope
     * {@code scope} are refused with {@code ACTOR_DELEGATED}, after the scope's
     * visibility and the permission, and change nothing, while the read of a
     * folder answers.
     */
    private static void delegated(String scope) {
        String scopeId = DatabaseResource.scope(scope);
        FolderCalls.seeded(DatabaseResource.TENANT, scopeId, "open", false, TOKEN);
        FolderCalls.seeded(DatabaseResource.TENANT, scopeId, "closed", true, TOKEN);
        String rows = rows(scopeId);

        refused(RefusalCode.ACTOR_DELEGATED, "folder_create", marked().body(FolderCalls.body(MARK, MARK, MARK))
            .post(admin(scope) + "/folders"));
        refused(RefusalCode.ACTOR_DELEGATED, "folder_withdraw", marked().header("If-Match", "\"" + TOKEN + "\"")
            .post(admin(scope) + "/open:withdraw"));
        refused(RefusalCode.ACTOR_DELEGATED, "folder_restore", marked().header("If-Match", "\"" + TOKEN + "\"")
            .post(admin(scope) + "/closed:restore"));
        refused(RefusalCode.NOT_FOUND, "folder_withdraw", marked().header("If-Match", "\"" + TOKEN + "\"")
            .post(admin(scope) + "/" + MARK + ":withdraw"));
        Response read = FolderCalls.read(scope, "open");
        assertThat(read.statusCode()).as("the read admits every client: " + read.asString()).isEqualTo(200);
        assertThat(FolderCalls.token(read)).isEqualTo(TOKEN);
        assertThat(rows(scopeId)).as("no refusal changed a folder").isEqualTo(rows);
        assertThat(FolderCalls.rows(scopeId, MARK)).isZero();
    }

    /** A call that sends the marked value in a header it does not read, and a JSON body type. */
    private static RequestSpecification marked() {
        return given().contentType("application/json").header("Kumbuka-Request-Id", MARK);
    }

    /** The folders of the scope {@code scopeId} as the store holds them, every column, in the order of the selector. */
    private static String rows(String scopeId) {
        return DatabaseResource.textAsRuntime(DatabaseResource.TENANT, DatabaseResource.WRITER, "SELECT "
            + "coalesce(string_agg(f::text, ' ' ORDER BY f.selector), '') FROM folder f WHERE f.scope_id = '"
            + scopeId + "'");
    }

    /**
     * That {@code answer} is the refusal {@code code} of {@code call} on REST,
     * or, where {@code call} is null, a refusal before the route that names no
     * call under {@code attempted}, and gives the marked value back nowhere.
     */
    private static void refused(RefusalCode code, String call, Response answer) {
        String body = answer.asString();
        assertThat(answer.statusCode()).as(body).isEqualTo(code.status());
        assertThat(answer.jsonPath().getString("reason")).as(body).isEqualTo(code.name());
        if (code != RefusalCode.NOT_FOUND && call != null) {
            assertThat(answer.jsonPath().getString("data.attempted")).as(body).isEqualTo(call);
        }
        if (call == null) {
            assertThat(answer.jsonPath().getString("data.attempted")).as("a refusal before the route names no "
                + "call: " + body).isNull();
        }
        assertThat(body).as("the answer to %s", code).doesNotContain(MARK);
        assertThat(answer.headers().toString()).as("the headers of the answer to %s", code).doesNotContain(MARK);
    }
}
