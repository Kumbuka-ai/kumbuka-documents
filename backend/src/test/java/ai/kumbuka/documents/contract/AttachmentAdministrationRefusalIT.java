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
import ai.kumbuka.documents.domain.UnreferencedCursor;
import ai.kumbuka.documents.platform.CallerPermissions;
import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import io.restassured.response.Response;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static ai.kumbuka.documents.contract.AttachmentCalls.bucket;
import static ai.kumbuka.documents.contract.AttachmentCalls.erasePath;
import static ai.kumbuka.documents.contract.AttachmentCalls.erased;
import static ai.kumbuka.documents.contract.AttachmentCalls.paths;
import static ai.kumbuka.documents.contract.AttachmentCalls.pdf;
import static ai.kumbuka.documents.contract.AttachmentCalls.refused;
import static ai.kumbuka.documents.contract.AttachmentCalls.sha256;
import static ai.kumbuka.documents.contract.AttachmentCalls.unreferenced;
import static ai.kumbuka.documents.contract.AttachmentCalls.unreferencedPath;
import static ai.kumbuka.documents.contract.AttachmentCalls.uploaded;
import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Every code of the query of the unreferenced objects and of the erasure,
 * raised on exactly that route (C8.8), against the running service,
 * PostgreSQL under the runtime role and SeaweedFS, called from the console
 * without a delegated identity, each with the marked value {@link #MARK} in
 * what the call sends -- the scope, a header, a query parameter, the cursor,
 * the body, the kind or the digest -- where the call has a place for it, and
 * given back by none of the answers, in their body or their headers; and
 * neither the query nor a refused erasure changes the store. The codes of the
 * reserved path are raised in {@code ReservedPathIT}, the permission refusal
 * in the test of the reader here, the unexpected failure in
 * {@code AttachmentStoreDownIT}. A cursor of the query whose key holds
 * U+0000 is {@code CURSOR_MALFORMED}. A locked or a retired scope is listed
 * and takes no erasure. The segment {@code attachments} is no reserved folder: a
 * document of a folder of that name named {@code image} is restored and its
 * section, whose slug reads as hexadecimal digits, unprotected, and a path
 * with 64 such digits in place of the section is an unprotect that refuses
 * the address, since no slug has 64 characters; only the colon segment
 * {@code :erase} makes a path of three segments an erasure.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@WithTestResource(ObjectStoreResource.class)
@TestProfile(WithoutRealm.class)
class AttachmentAdministrationRefusalIT {

    static final String MARK = "marked5e2b";

    private static final String DIGEST = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";

    /** A slug of 63 characters, the longest a slug may be, beginning with a letter, read as hexadecimal digits. */
    private static final String HEX_SLUG = "f" + DIGEST.substring(0, 62);

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    @OidcSecurity(claims = @Claim(key = "azp", value = WithoutRealm.CONSOLE))
    void the_query_raises_each_of_its_codes_on_its_route() {
        String scope = DatabaseResource.VISIBLE;
        List<String> stored = ObjectStoreResource.keys(bucket(DatabaseResource.VISIBLE_ID));
        List<Response> answers = new ArrayList<>();
        String otherScope = new UnreferencedCursor(UUID.fromString(DatabaseResource.TENANT), MARK, "file/" + DIGEST)
            .write();
        String otherTenant = new UnreferencedCursor(UUID.fromString(DatabaseResource.OTHER_TENANT), scope,
            "file/" + DIGEST).write();
        String catalogue = new DigestCursor(UUID.fromString(DatabaseResource.TENANT), scope, "default", MARK).write();

        answers.add(refusal(given().header("Kumbuka-Surface", MARK).get(unreferencedPath(scope)), "HEADER_INVALID",
            400, null));
        answers.add(refusal(unreferenced(scope, Map.of(MARK, "1")), "ARGUMENT_UNKNOWN", 400, "unreferenced"));
        answers.add(refusal(unreferenced(scope, Map.of("page_size", MARK)), "PAGE_SIZE_REJECTED", 400,
            "unreferenced"));
        answers.add(refusal(unreferenced(scope, Map.of("page_size", 201)), "PAGE_SIZE_REJECTED", 400,
            "unreferenced"));
        answers.add(refusal(unreferenced(scope, Map.of("after", MARK)), "CURSOR_MALFORMED", 400, "unreferenced"));
        String nul = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(("a2|" + DatabaseResource.TENANT
            + "|" + scope + "|file/" + MARK + "\u0000").getBytes(java.nio.charset.StandardCharsets.UTF_8));
        Response withNul = refusal(unreferenced(scope, Map.of("after", nul)), "CURSOR_MALFORMED", 400,
            "unreferenced");
        assertThat(withNul.jsonPath().getList("data.offenders")).containsExactly("after");
        answers.add(withNul);
        for (String foreign : List.of(otherScope, otherTenant, catalogue)) {
            answers.add(refusal(unreferenced(scope, Map.of("after", foreign)), "CURSOR_FOREIGN", 400,
                "unreferenced"));
        }
        answers.add(refusal(unreferenced("Upper-" + MARK, Map.of()), "ADDRESS_MALFORMED", 400, "unreferenced"));
        answers.add(refusal(unreferenced(MARK, Map.of()), "NOT_FOUND", 404, null));
        answers.add(refusal(unreferenced(DatabaseResource.PRIVATE, Map.of("page_size", 1)), "NOT_FOUND", 404,
            null));
        for (Response method : List.of(given().post(unreferencedPath(scope)),
                given().body("{}").put(unreferencedPath(scope)), given().body("{}").patch(unreferencedPath(scope)),
                given().delete(unreferencedPath(scope)), given().get("/api/" + scope + "/admin/attachments:" + MARK),
                given().post("/api/" + scope + "/admin/attachments:" + MARK))) {
            answers.add(refusal(method, "VERB_NOT_CARRIED", 405, null));
            assertThat(method.header("Allow")).as(method.asString()).isEqualTo("GET");
            assertThat(method.jsonPath().getList("data.accepts")).containsExactly("unreferenced");
        }
        for (String frozen : List.of(DatabaseResource.LOCKED, DatabaseResource.ARCHIVED)) {
            assertThat(unreferenced(frozen, Map.of()).statusCode()).as("a frozen scope is listed: " + frozen)
                .isEqualTo(200);
        }

        unmarked(answers);
        assertThat(ObjectStoreResource.stands(bucket(DatabaseResource.PRIVATE_ID))).isFalse();
        assertThat(ObjectStoreResource.keys(bucket(DatabaseResource.VISIBLE_ID))).as("the query changes no object")
            .containsExactlyElementsOf(stored);
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    @OidcSecurity(claims = @Claim(key = "azp", value = WithoutRealm.CONSOLE))
    void an_erasure_raises_each_of_its_codes_on_its_route_and_erases_nothing() {
        String scope = "erase-refused";
        String scopeId = DatabaseResource.scope(scope);
        byte[] bytes = pdf("erase refused");
        String digest = sha256(bytes);
        assertThat(uploaded(scope, bytes, "application/pdf").statusCode()).isEqualTo(201);
        ExpandCalls.document(scope, "holder");
        ExpandCalls.section(scope, "holder", "intro", "See ![it](/attachments/" + scope + "/file/" + digest + ").");
        String absentBucket = "erase-no-bucket";
        DatabaseResource.scope(absentBucket);
        List<Response> answers = new ArrayList<>();

        answers.add(refusal(given().header("Kumbuka-Surface", MARK).post(erasePath(scope, "file", digest)),
            "HEADER_INVALID", 400, null));
        answers.add(refusal(given().queryParam(MARK, "1").post(erasePath(scope, "file", digest)), "ARGUMENT_UNKNOWN",
            400, "erase"));
        answers.add(refusal(given().contentType("application/json").body("{\"" + MARK + "\":1}")
            .post(erasePath(scope, "file", digest)), "ARGUMENT_UNKNOWN", 400, "erase"));
        answers.add(refusal(given().contentType("application/json").body("{" + MARK)
            .post(erasePath(scope, "file", digest)), "PAYLOAD_MALFORMED", 400, "erase"));
        for (String kind : List.of("export", MARK)) {
            Response malformed = refusal(erased(scope, kind, digest), "ADDRESS_MALFORMED", 400, "erase");
            assertThat(malformed.jsonPath().getList("data.offenders")).containsExactly("kind");
            answers.add(malformed);
        }
        Response digestMalformed = refusal(erased(scope, "file", MARK), "ADDRESS_MALFORMED", 400, "erase");
        assertThat(digestMalformed.jsonPath().getList("data.offenders")).containsExactly("sha256");
        answers.add(digestMalformed);
        answers.add(refusal(erased("Upper-" + MARK, "file", digest), "ADDRESS_MALFORMED", 400, "erase"));
        answers.add(refusal(erased(MARK, "file", digest), "NOT_FOUND", 404, null));
        answers.add(refusal(erased(DatabaseResource.PRIVATE, "file", digest), "NOT_FOUND", 404, null));
        answers.add(refusal(erased(scope, "image", digest), "NOT_FOUND", 404, null));
        answers.add(refusal(erased(absentBucket, "file", digest), "NOT_FOUND", 404, null));
        answers.add(refusal(erased(DatabaseResource.LOCKED, "file", digest), "SCOPE_LOCKED", 409, "erase"));
        answers.add(refusal(erased(DatabaseResource.ARCHIVED, "file", digest), "SCOPE_LOCKED", 409, "erase"));
        Response referenced = refusal(given().header("Idempotency-Key", MARK).post(erasePath(scope, "file", digest)),
            "ATTACHMENT_REFERENCED", 409, "erase");
        assertThat(referenced.jsonPath().getList("data.addresses"))
            .containsExactly("documents://erase-refused/default/holder/intro");
        answers.add(referenced);
        String path = erasePath(scope, "file", digest);
        for (Response method : List.of(given().get(path), given().body("{}").put(path),
                given().body("{}").patch(path), given().delete(path),
                given().post("/api/" + scope + "/admin/attachments/file/" + digest + ":" + MARK))) {
            answers.add(refusal(method, "VERB_NOT_CARRIED", 405, null));
            assertThat(method.header("Allow")).as(method.asString()).isEqualTo("POST");
        }

        unmarked(answers);
        for (Response answer : answers) {
            if (!"ATTACHMENT_REFERENCED".equals(answer.jsonPath().getString("reason"))) {
                assertThat(answer.jsonPath().getMap("$")).as("addresses on no other refusal: " + answer.asString())
                    .satisfies(body -> assertThat(String.valueOf(body.get("data"))).doesNotContain("addresses"));
            }
        }
        assertThat(ObjectStoreResource.keys(bucket(scopeId))).containsExactly("file/" + digest);
        assertThat(ObjectStoreResource.stands(bucket(DatabaseResource.PRIVATE_ID))).isFalse();
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.READER, augmentors = CallerPermissions.class)
    @OidcSecurity(claims = @Claim(key = "azp", value = WithoutRealm.CONSOLE))
    void the_reader_is_refused_with_scope_read_only_on_both_routes() {
        String scope = "erase-reader";
        String scopeId = DatabaseResource.scope(scope);
        byte[] bytes = pdf("erase reader");
        ObjectStoreResource.lay(bucket(scopeId), "file/" + sha256(bytes), bytes, "application/pdf");

        Response query = refusal(unreferenced(scope, Map.of("page_size", 1)), "SCOPE_READ_ONLY", 403,
            "unreferenced");
        Response erasure = refusal(given().header("Idempotency-Key", MARK).post(erasePath(scope, "file",
            sha256(bytes))), "SCOPE_READ_ONLY", 403, "erase");
        Response absent = refusal(erased(scope, "image", DIGEST), "SCOPE_READ_ONLY", 403, "erase");

        unmarked(List.of(query, erasure, absent));
        assertThat(ObjectStoreResource.keys(bucket(scopeId))).containsExactly("file/" + sha256(bytes));
    }

    @Test
    void an_anonymous_call_is_answered_with_the_challenge_on_both_routes() {
        for (Response anonymous : List.of(unreferenced(DatabaseResource.VISIBLE, Map.of()),
                erased(DatabaseResource.VISIBLE, "file", DIGEST))) {
            assertThat(anonymous.statusCode()).as(anonymous.asString()).isEqualTo(401);
            assertThat(anonymous.header("WWW-Authenticate")).isEqualTo("Bearer");
        }
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    @OidcSecurity(claims = @Claim(key = "azp", value = WithoutRealm.CONSOLE))
    void a_folder_named_attachments_keeps_its_restore_and_its_unprotect_and_the_colon_segment_alone_decides() {
        String token = "2026-12-24T06:00:00Z";
        String admin = "/api/" + DatabaseResource.VISIBLE + "/admin/attachments/image";
        AdministrationCalls.seededIn(DatabaseResource.TENANT, DatabaseResource.VISIBLE_ID, "attachments", "image",
            token, HEX_SLUG);

        MoveCalls.Answer refusedState = unprotect(admin + "/" + HEX_SLUG, token);
        assertThat(refusedState.status()).as("an unprotect, decided by the state: " + refusedState.raw())
            .isEqualTo(409);
        assertThat(refusedState.reason()).isEqualTo("TRANSITION_REFUSED");
        assertThat(refusedState.body().getString("data.attempted")).isEqualTo("unprotect");
        MoveCalls.Answer restored = MoveCalls.rest(SectionCalls.json().header("If-Match", "\"" + token + "\"")
            .post(admin + ":restore"));
        assertThat(restored.status()).as(restored.raw()).isEqualTo(200);
        assertThat(restored.body().getString("address"))
            .isEqualTo("documents://" + DatabaseResource.VISIBLE + "/attachments/image");
        MoveCalls.Answer opened = unprotect(admin + "/" + HEX_SLUG, token);
        assertThat(opened.status()).as(opened.raw()).isEqualTo(200);
        assertThat(opened.body().getBoolean("fields.protected")).isFalse();

        MoveCalls.Answer digest = unprotect(admin + "/" + DIGEST, token);
        assertThat(digest.reason()).as("64 digits are no slug, and the call is the unprotect's: " + digest.raw())
            .isEqualTo("ADDRESS_MALFORMED");
        assertThat(digest.body().getString("data.attempted")).isEqualTo("unprotect");
    }

    /** An unprotect on REST of the section path {@code path} below the administration surface, under {@code token}. */
    private static MoveCalls.Answer unprotect(String path, String token) {
        return MoveCalls.rest(SectionCalls.json().header("If-Match", "\"" + token + "\"").post(path + ":unprotect"));
    }

    /** That {@code answer} is the refusal {@code reason}, as {@link AttachmentCalls#refused} holds it; answers it. */
    private static Response refusal(Response answer, String reason, int status, String call) {
        refused(answer, reason, status, call);
        return answer;
    }

    /** That none of {@code answers} gives the marked value back, in its body or its headers. */
    private static void unmarked(List<Response> answers) {
        for (Response answer : answers) {
            assertThat(answer.asString()).as("no refusal gives the marked value back").doesNotContain(MARK);
            assertThat(answer.headers().toString()).as("nor a header of it").doesNotContain(MARK);
        }
    }
}
