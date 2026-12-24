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
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;

import java.util.List;
import java.util.Map;

import static ai.kumbuka.documents.contract.AttachmentCalls.bucket;
import static ai.kumbuka.documents.contract.AttachmentCalls.png;
import static ai.kumbuka.documents.contract.AttachmentCalls.refused;
import static ai.kumbuka.documents.contract.AttachmentCalls.sha256;
import static ai.kumbuka.documents.contract.AttachmentCalls.uploaded;
import static ai.kumbuka.documents.contract.AttachmentCalls.visibleBucket;
import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The upload into the attachment store (REA-0001 S11, A2, A4, D10), against
 * the running service, PostgreSQL under the runtime role and SeaweedFS behind
 * its S3 API with the service's identity: the same bytes twice into one scope under one
 * type are one object, answered {@code 201} and then {@code 200} with the
 * metadata of the first upload, read in the store; the same bytes under two
 * types of different kinds are two objects, an image and a file; the same
 * bytes into two scopes are two objects in two buckets; the exits after the
 * spooling {@code 201}, {@code 200}, {@code BODY_OVERSIZE} and
 * {@code SCOPE_LOCKED} (decided by the surface after the adapter has spooled
 * the body) leave no spool file behind, a planted spool file showing that the
 * count sees them; the path of the answer is taken by a section of the
 * scope; and every code the route raises -- the permission refusal in the
 * test of the reader, the unexpected failure in {@code AttachmentStoreDownIT}
 * --, each but {@code VERB_NOT_CARRIED} with the marked value {@link #MARK}
 * in what the call sends (the scope, a header, a query parameter, the file
 * name or the body) and given back by none of the answers, in their body or
 * their headers, and with what the store holds afterwards (C8.8, DEC-0043
 * R18).
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@WithTestResource(ObjectStoreResource.class)
@TestProfile(WithoutRealm.class)
class AttachmentUploadIT {

    static final String MARK = "marked7a1f";

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    void the_same_bytes_twice_into_one_scope_are_one_object_with_the_metadata_of_the_first_upload() {
        byte[] bytes = png("twice");
        String digest = sha256(bytes);

        Response first = uploaded(DatabaseResource.VISIBLE, bytes, "image/png", "first.png");
        assertThat(first.statusCode()).as(first.asString()).isEqualTo(201);
        assertThat(first.jsonPath().getMap("")).containsExactlyInAnyOrderEntriesOf(Map.of(
            "path", "/attachments/" + DatabaseResource.VISIBLE + "/image/" + digest + "/first.png",
            "kind", "image", "sha256", digest, "size", bytes.length, "content_type", "image/png"));
        Response second = uploaded(DatabaseResource.VISIBLE, bytes, "image/png", "second.png");
        assertThat(second.statusCode()).as(second.asString()).isEqualTo(200);
        assertThat(second.jsonPath().getString("path")).as("the path of the object as the first upload named it")
            .isEqualTo("/attachments/" + DatabaseResource.VISIBLE + "/image/" + digest + "/first.png");

        assertThat(ObjectStoreResource.keys(visibleBucket())).containsOnlyOnce("image/" + digest);
        HeadObjectResponse stored = ObjectStoreResource.head(visibleBucket(), "image/" + digest).orElseThrow();
        assertThat(stored.contentType()).isEqualTo("image/png");
        assertThat(stored.contentLength()).isEqualTo(bytes.length);
        assertThat(stored.metadata()).containsEntry("file-name", "first.png")
            .containsEntry("size", Integer.toString(bytes.length)).containsEntry("uploaded-by", DatabaseResource.WRITER)
            .containsKey("uploaded-at");
        assertThat(ObjectStoreResource.bytes(visibleBucket(), "image/" + digest)).isEqualTo(bytes);
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    void the_same_bytes_into_two_scopes_are_two_objects_in_two_buckets() {
        String secondScope = DatabaseResource.scope("attachments-second");
        byte[] bytes = AttachmentCalls.pdf("two scopes");
        String key = "file/" + sha256(bytes);

        assertThat(uploaded(DatabaseResource.VISIBLE, bytes, "application/pdf").statusCode()).isEqualTo(201);
        Response other = uploaded("attachments-second", bytes, "application/pdf");
        assertThat(other.statusCode()).as(other.asString()).isEqualTo(201);
        assertThat(other.jsonPath().getString("path")).isEqualTo("/attachments/attachments-second/" + key);

        assertThat(ObjectStoreResource.keys(visibleBucket())).contains(key);
        assertThat(ObjectStoreResource.keys(bucket(secondScope))).containsExactly(key);
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    void the_path_of_the_answer_is_taken_by_a_section_of_the_scope_and_a_name_outside_its_grammar_stays_in_the_metadata() {
        byte[] bytes = AttachmentCalls.svg("named");
        String digest = sha256(bytes);

        Response named = uploaded(DatabaseResource.VISIBLE, bytes, "image/svg+xml", "Plan v2 (final).svg");
        assertThat(named.statusCode()).as(named.asString()).isEqualTo(201);
        String path = named.jsonPath().getString("path");
        assertThat(path).as("no name in the path outside the grammar of a body")
            .isEqualTo("/attachments/" + DatabaseResource.VISIBLE + "/file/" + digest);
        assertThat(ObjectStoreResource.head(visibleBucket(), "file/" + digest).orElseThrow().metadata())
            .containsEntry("file-name", "Plan%20v2%20%28final%29.svg");

        SectionCalls.document("attachment-path");
        Response written = SectionCalls.write("attachment-path", "intro", null, Map.of("title", "Plan",
            "body", "The plan: ![plan](" + path + ")."));
        assertThat(written.statusCode()).as(written.asString()).isEqualTo(201);
        assertThat(SectionCalls.count("SELECT count(*) FROM attachment_reference r JOIN section s ON s.id = "
            + "r.section_id WHERE s.slug = 'intro' AND r.sha256 = '" + digest + "'")).isEqualTo(1);
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    void the_same_bytes_under_two_types_of_different_kinds_are_two_objects() {
        byte[] bytes = png("two kinds");
        String digest = sha256(bytes);

        Response image = uploaded(DatabaseResource.VISIBLE, bytes, "image/png");
        Response file = uploaded(DatabaseResource.VISIBLE, bytes, "application/pdf");

        assertThat(image.statusCode()).as(image.asString()).isEqualTo(201);
        assertThat(file.statusCode()).as(file.asString()).isEqualTo(201);
        assertThat(image.jsonPath().getString("kind")).isEqualTo("image");
        assertThat(file.jsonPath().getString("kind")).isEqualTo("file");
        assertThat(ObjectStoreResource.keys(visibleBucket())).contains("image/" + digest, "file/" + digest);
        assertThat(ObjectStoreResource.head(visibleBucket(), "file/" + digest).orElseThrow().contentType())
            .isEqualTo("application/pdf");
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    void the_exits_201_200_body_oversize_and_scope_locked_leave_no_spool_file_behind() throws Exception {
        java.nio.file.Path planted = java.nio.file.Files.createTempFile("documents-attachment-", ".part");
        try {
            assertThat(AttachmentCalls.spoolFiles()).as("the count sees a spool file where one lies")
                .contains(planted.getFileName().toString());
        } finally {
            java.nio.file.Files.delete(planted);
        }
        byte[] bytes = png("spool");
        byte[] oversize = new byte[25 * 1024 * 1024 + 1];
        System.arraycopy(AttachmentCalls.PNG_SIGNATURE, 0, oversize, 0, AttachmentCalls.PNG_SIGNATURE.length);

        assertThat(AttachmentCalls.leavingNoSpoolFile(() -> uploaded(DatabaseResource.VISIBLE, bytes, "image/png"))
            .statusCode()).isEqualTo(201);
        assertThat(AttachmentCalls.leavingNoSpoolFile(() -> uploaded(DatabaseResource.VISIBLE, bytes, "image/png"))
            .statusCode()).isEqualTo(200);
        refused(AttachmentCalls.leavingNoSpoolFile(() -> uploaded(DatabaseResource.VISIBLE, oversize, "image/png")),
            "BODY_OVERSIZE", 400, "upload");
        refused(AttachmentCalls.leavingNoSpoolFile(() -> uploaded(DatabaseResource.LOCKED, bytes, "image/png")),
            "SCOPE_LOCKED", 409, "upload");
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    @OidcSecurity(claims = @Claim(key = "act", value = "{\"sub\":\"probe-agent\"}", type = ClaimType.JSON_OBJECT))
    void a_delegated_call_uploads_since_an_upload_is_a_write_and_reserved_for_nobody() {
        Response delegated = uploaded(DatabaseResource.VISIBLE, png("delegated"), "image/png");

        assertThat(delegated.statusCode()).as(delegated.asString()).isEqualTo(201);
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    void an_object_beyond_25_mib_is_refused_and_nothing_stands_in_the_store() {
        String scopeId = DatabaseResource.scope("attachments-oversize");
        byte[] bytes = new byte[25 * 1024 * 1024 + 1];
        System.arraycopy(AttachmentCalls.PNG_SIGNATURE, 0, bytes, 0, AttachmentCalls.PNG_SIGNATURE.length);

        Response oversize = uploaded("attachments-oversize", bytes, "image/png", MARK + ".png");

        refused(oversize, "BODY_OVERSIZE", 400, "upload");
        assertThat(oversize.jsonPath().getList("data.offenders")).containsExactly("body");
        assertThat(oversize.jsonPath().getString("message")).as("the bound in the message").contains("26214400");
        assertThat(oversize.asString()).doesNotContain(MARK);
        assertThat(ObjectStoreResource.keys(bucket(scopeId))).isEmpty();
        Response atTheBound = uploaded("attachments-oversize", java.util.Arrays.copyOf(bytes, bytes.length - 1),
            "image/png");
        assertThat(atTheBound.statusCode()).as("25 MiB exactly: " + atTheBound.asString()).isEqualTo(201);
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.READER, augmentors = CallerPermissions.class)
    void a_reader_is_refused_in_a_scope_it_sees_and_a_locked_scope_answers_its_lock_first() {
        String locked = ObjectStoreResource.keys(bucket(DatabaseResource.LOCKED_ID)).toString();

        Response readOnly = uploaded(DatabaseResource.VISIBLE, png("reader"), "image/png", MARK + ".png");
        refused(readOnly, "SCOPE_READ_ONLY", 403, "upload");
        assertThat(readOnly.asString()).doesNotContain(MARK);
        refused(uploaded(DatabaseResource.LOCKED, png("reader"), "image/png"), "SCOPE_LOCKED", 409, "upload");
        assertThat(ObjectStoreResource.keys(visibleBucket())).doesNotContain("image/" + sha256(png("reader")));
        assertThat(ObjectStoreResource.keys(bucket(DatabaseResource.LOCKED_ID)).toString()).isEqualTo(locked);
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    void the_upload_raises_each_of_its_codes_on_the_wire_and_writes_nothing() {
        byte[] bytes = png("refused");
        String key = "image/" + sha256(bytes);
        List<Response> answers = new java.util.ArrayList<>();

        answers.add(refusal(uploaded(DatabaseResource.PRIVATE, bytes, "image/png", MARK + ".png"), "NOT_FOUND", 404,
            null));
        answers.add(refusal(uploaded(MARK, bytes, "image/png"), "NOT_FOUND", 404, null));
        answers.add(refusal(uploaded(DatabaseResource.OTHER, bytes, "image/png", MARK + ".png"), "NOT_FOUND", 404,
            null));
        answers.add(refusal(uploaded(DatabaseResource.LOCKED, bytes, "image/png", MARK + ".png"), "SCOPE_LOCKED",
            409, "upload"));
        answers.add(refusal(uploaded(DatabaseResource.ARCHIVED, bytes, "image/png", MARK + ".png"), "SCOPE_LOCKED",
            409, "upload"));
        answers.add(refusal(uploaded("Upper-" + MARK, bytes, "image/png"), "ADDRESS_MALFORMED", 400, "upload"));
        answers.add(refusal(AttachmentCalls.sending(bytes, "image/png").queryParam(MARK, MARK)
            .post(AttachmentCalls.upload(DatabaseResource.VISIBLE)), "ARGUMENT_UNKNOWN", 400, "upload"));
        answers.add(refusal(AttachmentCalls.sending(bytes, "image/png").header("Kumbuka-Surface", MARK)
            .post(AttachmentCalls.upload(DatabaseResource.VISIBLE)), "HEADER_INVALID", 400, null));
        Response type = refusal(uploaded(DatabaseResource.VISIBLE, bytes, "image/png/" + MARK), "HEADER_INVALID",
            400, "upload");
        assertThat(type.jsonPath().getString("message")).contains("Content-Type");
        Response name = refusal(uploaded(DatabaseResource.VISIBLE, bytes, "image/png", "../" + MARK),
            "HEADER_INVALID", 400, "upload");
        assertThat(name.jsonPath().getString("message")).contains("Content-Disposition");
        Response empty = refusal(uploaded(DatabaseResource.VISIBLE, new byte[0], "image/png", MARK + ".png"),
            "ARGUMENT_INVALID", 400, "upload");
        assertThat(empty.jsonPath().getList("data.offenders")).containsExactly("body");
        Response signature = refusal(uploaded(DatabaseResource.VISIBLE, AttachmentCalls.pdf(MARK), "image/png",
            MARK + ".png"), "ARGUMENT_INVALID", 400, "upload");
        assertThat(signature.jsonPath().getString("message")).contains("signature");
        answers.addAll(List.of(type, name, empty, signature));
        for (Response method : List.of(given().get(AttachmentCalls.upload(DatabaseResource.VISIBLE)),
                given().body("{}").put(AttachmentCalls.upload(DatabaseResource.VISIBLE)),
                given().body("{}").patch(AttachmentCalls.upload(DatabaseResource.VISIBLE)),
                given().delete(AttachmentCalls.upload(DatabaseResource.VISIBLE)))) {
            refused(method, "VERB_NOT_CARRIED", 405, null);
            assertThat(method.header("Allow")).isEqualTo("POST");
            assertThat(method.jsonPath().getList("data.accepts")).containsExactly("upload");
        }

        for (Response answer : answers) {
            assertThat(answer.asString()).as("no refusal gives the marked value back").doesNotContain(MARK);
            assertThat(answer.headers().toString()).as("nor a header of it").doesNotContain(MARK);
        }
        assertThat(ObjectStoreResource.keys(visibleBucket())).doesNotContain(key, "image/" + sha256(
            AttachmentCalls.pdf(MARK)), "file/" + sha256(AttachmentCalls.pdf(MARK)));
        assertThat(ObjectStoreResource.keys(bucket(DatabaseResource.PRIVATE_ID))).isEmpty();
    }

    /** That {@code answer} is the refusal {@code reason}, as {@link AttachmentCalls#refused} holds it; answers it. */
    private static Response refusal(Response answer, String reason, int status, String call) {
        refused(answer, reason, status, call);
        return answer;
    }

    @Test
    void an_anonymous_upload_is_answered_with_the_challenge() {
        Response anonymous = uploaded(DatabaseResource.VISIBLE, png("anonymous"), "image/png");

        assertThat(anonymous.statusCode()).as(anonymous.asString()).isEqualTo(401);
        assertThat(anonymous.header("WWW-Authenticate")).isEqualTo("Bearer");
    }
}
