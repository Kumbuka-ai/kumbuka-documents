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
import static ai.kumbuka.documents.contract.FolderCalls.declaration;
import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Every code {@code folder_declare} declares, raised on that call (C8.8),
 * each with the marked value {@link #MARK} in what the call sends where it
 * sends a value of its own, and no answer gives the value back (DEC-0043
 * R18); no refusal changes a folder or lays down a schema version. Against
 * PostgreSQL under the real roles (C22.3). The order of the checks is that of
 * folder_withdraw: the challenge to an anonymous call, {@code Kumbuka-Surface},
 * the route, the form of the path, the body and the headers -- with the
 * types against the catalogue and the modifiers against the meta-schema --,
 * the scope's visibility and the folder ({@code NOT_FOUND}), the permission
 * ({@code SCOPE_READ_ONLY}), the reserved path ({@code ACTOR_DELEGATED}), the
 * lock or the retirement of the scope ({@code SCOPE_LOCKED}), then the rules
 * of the folder. The reserved path is held with an actor, with another client
 * and without a client.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
class FolderDeclarationRefusalIT {

    static final String MARK = "markedd3c1";

    private static final String TOKEN = "2026-12-24T06:00:00Z";
    private static final String STALE = "2026-01-01T00:00:00Z";
    private static final String SCOPE = "declare-refusals";
    private static final String CALL = "folder_declare";
    private static final String MARKED_FIELDS = "{\"note\":{\"type\":\"text\",\"description\":\"" + MARK + "\"}}";

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    @OidcSecurity(claims = @Claim(key = "azp", value = WithoutRealm.CONSOLE))
    void a_declaration_raises_each_of_its_codes_and_changes_nothing() {
        String scopeId = DatabaseResource.scope(SCOPE);
        FolderCalls.seeded(DatabaseResource.TENANT, scopeId, "open", false, TOKEN);
        FolderCalls.seeded(DatabaseResource.TENANT, scopeId, "closed", true, TOKEN);
        FolderCalls.seeded(DatabaseResource.TENANT, scopeId, "taken", false, TOKEN);
        for (String frozen : List.of(DatabaseResource.LOCKED_ID, DatabaseResource.ARCHIVED_ID)) {
            FolderCalls.seeded(DatabaseResource.TENANT, frozen, "frozen", false, TOKEN);
        }
        String rows = rows(scopeId);
        String open = admin(SCOPE) + "/open:declare";

        refused(RefusalCode.PAYLOAD_MALFORMED, marked(TOKEN).body("[\"" + MARK + "\"]").post(open));
        refused(RefusalCode.ADDRESS_MALFORMED, marked(TOKEN).body(body(MARKED_FIELDS))
            .post(admin(SCOPE) + "/Upper" + MARK + ":declare"));
        refused(RefusalCode.ADDRESS_MALFORMED, marked(TOKEN).body(body(MARKED_FIELDS))
            .post("/api/Upper" + MARK + "/admin/open:declare"));
        refused(RefusalCode.ARGUMENT_UNKNOWN, marked(TOKEN).body("{\"title\":\"t\",\"purpose\":\"p\",\"fields\":{},"
            + "\"" + MARK + "\":\"" + MARK + "\"}").post(open));
        refused(RefusalCode.ARGUMENT_UNKNOWN, marked(TOKEN).queryParam("force", MARK).body(body("{}")).post(open));
        Response member = marked(TOKEN).body(body("{\"note\":{\"type\":\"text\",\"choices\":[{\"name\":\"" + MARK
            + "\"}]}}")).post(open);
        refused(RefusalCode.ARGUMENT_UNKNOWN, member);
        assertThat(member.jsonPath().getList("data.accepts")).as("the members a text field takes, by their paths")
            .contains("fields.note.type", "fields.note.maintained").doesNotContain("fields.note.choices");
        Response missing = marked(TOKEN).body("{\"title\":\"" + MARK + "\"}").post(open);
        refused(RefusalCode.ARGUMENT_MISSING, missing);
        assertThat(missing.jsonPath().getList("data.offenders")).containsExactly("purpose", "fields");
        Response form = marked(TOKEN).body(body("{\"note\":{\"type\":\"text\",\"description\":\"" + MARK
            + "x".repeat(1500) + "\"}}")).post(open);
        refused(RefusalCode.ARGUMENT_INVALID, form);
        assertThat(form.jsonPath().getList("data.offenders")).containsExactly("fields.note.description");
        Response type = marked(TOKEN).body(body("{\"note\":{\"type\":\"integer\",\"description\":\"" + MARK
            + "\"},\"other\":{\"type\":\"versioned_ref\",\"resolution\":true}}")).post(open);
        refused(RefusalCode.ARGUMENT_INVALID, type);
        assertThat(type.jsonPath().getList("data.offenders")).as("stage (b): the types the build does not carry")
            .containsExactly("fields.note.type", "fields.other.type");
        Response matrix = marked(TOKEN).body(body("{\"note\":{\"type\":\"text\",\"required\":true,\"maintained\":"
            + "\"machine\",\"description\":\"" + MARK + "\"}}")).post(open);
        refused(RefusalCode.ARGUMENT_INVALID, matrix);
        assertThat(matrix.jsonPath().getList("data.offenders")).as("stage (c): both sides of the rule")
            .containsExactly("fields.note.maintained", "fields.note.required");
        Response key = marked(TOKEN).header("Idempotency-Key", MARK).body(body(MARKED_FIELDS))
            .post(admin(SCOPE) + "/default:declare");
        refused(RefusalCode.TRANSITION_REFUSED, key);
        refused(RefusalCode.NOT_FOUND, marked(TOKEN).body(body(MARKED_FIELDS))
            .post(admin(SCOPE) + "/" + MARK + ":declare"));
        refused(RefusalCode.NOT_FOUND, marked(TOKEN).body(body(MARKED_FIELDS)).post(admin(MARK) + "/open:declare"));
        refused(RefusalCode.NOT_FOUND, marked(TOKEN).body(body(MARKED_FIELDS))
            .post(admin(DatabaseResource.PRIVATE) + "/open:declare"));
        for (String frozen : List.of(DatabaseResource.LOCKED, DatabaseResource.ARCHIVED)) {
            refused(RefusalCode.SCOPE_LOCKED, marked(TOKEN).body(body(MARKED_FIELDS))
                .post(admin(frozen) + "/frozen:declare"));
        }
        refused(RefusalCode.TRANSITION_REFUSED, marked(TOKEN).body(body(MARKED_FIELDS))
            .post(admin(SCOPE) + "/closed:declare"));
        refused(RefusalCode.CONFLICT_TOKEN_MISSING, marked(null).body(body(MARKED_FIELDS)).post(open));
        refused(RefusalCode.CONFLICT_TOKEN_STALE, marked(STALE).body(body(MARKED_FIELDS)).post(open));
        Response undeclared = marked(TOKEN).body(body("{\"link\":{\"type\":\"ref\",\"description\":\"" + MARK
            + "\",\"target\":[\"absent\"]}}")).post(open);
        refused(RefusalCode.VALUE_UNDECLARED, undeclared);
        assertThat(undeclared.jsonPath().getList("data.offenders")).containsExactly("fields.link.target[0]");
        refused(RefusalCode.VALUE_WITHDRAWN, marked(TOKEN).body(body("{\"link\":{\"type\":\"ref\",\"description\":\""
            + MARK + "\",\"target\":[\"closed\"]}}")).post(open));
        Response conflict = marked(TOKEN).body(body("{\"link\":{\"type\":\"ref\",\"description\":\"" + MARK
            + "\",\"target\":[\"open\"],\"inverse\":\"title\"}}")).post(open);
        refused(RefusalCode.DECLARATION_CONFLICT, conflict);
        assertThat(conflict.jsonPath().getList("data.offenders")).containsExactly("fields.link.inverse");
        refused(RefusalCode.ADDRESS_OCCUPIED, marked(TOKEN).body("{\"title\":\"" + MARK + "\",\"purpose\":\"p\","
            + "\"selector\":\"taken\",\"fields\":{}}").post(open));
        refused(RefusalCode.HEADER_INVALID, null, marked(TOKEN).header("Kumbuka-Surface", MARK).body(body("{}"))
            .post(open));
        refused(RefusalCode.VERB_NOT_CARRIED, null, marked(TOKEN).body(body(MARKED_FIELDS)).put(open));
        DatabaseResource.execute("REVOKE INSERT ON documents.schema_version FROM " + DatabaseResource.RUNTIME);
        try {
            refused(RefusalCode.UNEXPECTED_FAILURE, marked(TOKEN).body(body(MARKED_FIELDS)).post(open));
        } finally {
            DatabaseResource.execute("GRANT INSERT ON documents.schema_version TO " + DatabaseResource.RUNTIME);
        }

        assertThat(rows(scopeId)).as("no refusal changed a folder").isEqualTo(rows);
        assertThat(FolderCalls.schemaRows(scopeId, "open", "schema_version")).as("nor laid a version down").isZero();
        assertThat(FolderCalls.rows(scopeId, MARK)).isZero();
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.READER, augmentors = CallerPermissions.class)
    @OidcSecurity(claims = @Claim(key = "azp", value = WithoutRealm.CONSOLE))
    void a_reader_is_refused_with_scope_read_only() {
        String scopeId = DatabaseResource.scope(SCOPE);
        FolderCalls.seeded(DatabaseResource.TENANT, scopeId, "read-open", false, TOKEN);
        FolderCalls.seeded(DatabaseResource.TENANT, DatabaseResource.LOCKED_ID, "frozen", false, TOKEN);
        String rows = rows(scopeId);

        refused(RefusalCode.SCOPE_READ_ONLY, marked(TOKEN).body(body(MARKED_FIELDS))
            .post(admin(SCOPE) + "/read-open:declare"));
        refused(RefusalCode.SCOPE_READ_ONLY, marked(TOKEN).body(body(MARKED_FIELDS))
            .post(admin(DatabaseResource.LOCKED) + "/frozen:declare"));
        refused(RefusalCode.NOT_FOUND, marked(TOKEN).body(body(MARKED_FIELDS))
            .post(admin(SCOPE) + "/" + MARK + ":declare"));
        assertThat(rows(scopeId)).as("no refusal changed a folder").isEqualTo(rows);
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    @OidcSecurity(claims = {@Claim(key = "azp", value = WithoutRealm.CONSOLE),
        @Claim(key = "act", value = "{\"sub\":\"probe-agent\"}", type = ClaimType.JSON_OBJECT)})
    void a_token_of_the_console_with_an_actor_is_refused() {
        delegated("declare-delegated-actor");
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    @OidcSecurity(claims = @Claim(key = "azp", value = WithoutRealm.OTHER_CLIENT))
    void a_token_of_another_client_is_refused() {
        delegated("declare-delegated-client");
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    @OidcSecurity(claims = @Claim(key = "scope", value = "openid"))
    void a_token_without_a_client_is_refused() {
        delegated("declare-delegated-unnamed");
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.READER, augmentors = CallerPermissions.class)
    @OidcSecurity(claims = @Claim(key = "azp", value = WithoutRealm.OTHER_CLIENT))
    void a_reader_with_a_token_of_another_client_is_refused_with_scope_read_only_before_the_reserved_path() {
        String scopeId = DatabaseResource.scope(SCOPE);
        FolderCalls.seeded(DatabaseResource.TENANT, scopeId, "read-open", false, TOKEN);

        refused(RefusalCode.SCOPE_READ_ONLY, marked(TOKEN).body(body(MARKED_FIELDS))
            .post(admin(SCOPE) + "/read-open:declare"));
    }

    @Test
    void an_anonymous_call_is_answered_with_the_challenge() {
        Response anonymous = given().contentType("application/json").header("If-Match", "\"" + TOKEN + "\"")
            .body(body("{}")).post(admin(SCOPE) + "/default:declare");
        assertThat(anonymous.statusCode()).as(anonymous.asString()).isEqualTo(401);
        assertThat(anonymous.header("WWW-Authenticate")).isEqualTo("Bearer");
    }

    /**
     * That a declaration in the scope {@code scope} is refused with
     * {@code ACTOR_DELEGATED}, after the scope's visibility, the folder and the
     * permission and before the lock of the scope -- a locked scope answers
     * it too --, and changes nothing.
     */
    private static void delegated(String scope) {
        String scopeId = DatabaseResource.scope(scope);
        FolderCalls.seeded(DatabaseResource.TENANT, scopeId, "open", false, TOKEN);
        FolderCalls.seeded(DatabaseResource.TENANT, DatabaseResource.LOCKED_ID, "frozen", false, TOKEN);
        String rows = rows(scopeId);

        refused(RefusalCode.ACTOR_DELEGATED, marked(TOKEN).body(body(MARKED_FIELDS))
            .post(admin(scope) + "/open:declare"));
        refused(RefusalCode.ACTOR_DELEGATED, marked(TOKEN).body(body(MARKED_FIELDS))
            .post(admin(DatabaseResource.LOCKED) + "/frozen:declare"));
        refused(RefusalCode.NOT_FOUND, marked(TOKEN).body(body(MARKED_FIELDS))
            .post(admin(scope) + "/" + MARK + ":declare"));
        assertThat(rows(scopeId)).as("no refusal changed a folder").isEqualTo(rows);
        assertThat(FolderCalls.schemaRows(scopeId, "open", "schema_version")).isZero();
    }

    private static String body(String fields) {
        return declaration("open", null, fields);
    }

    /** A call with a JSON body that sends the marked value in a header it does not read, under {@code token}. */
    private static RequestSpecification marked(String token) {
        RequestSpecification call = given().contentType("application/json").header("Kumbuka-Request-Id", MARK);
        return token == null ? call : call.header("If-Match", "\"" + token + "\"");
    }

    /** The folders of the scope {@code scopeId} as the store holds them, every column, in the order of the selector. */
    private static String rows(String scopeId) {
        return DatabaseResource.textAsRuntime(DatabaseResource.TENANT, DatabaseResource.WRITER, "SELECT "
            + "coalesce(string_agg(f::text, ' ' ORDER BY f.selector), '') FROM folder f WHERE f.scope_id = '"
            + scopeId + "'");
    }

    private static void refused(RefusalCode code, Response answer) {
        refused(code, CALL, answer);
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
