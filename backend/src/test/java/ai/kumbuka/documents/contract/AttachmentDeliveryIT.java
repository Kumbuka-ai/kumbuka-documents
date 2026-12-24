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
import io.restassured.response.Response;
import org.junit.jupiter.api.Test;

import java.util.List;

import static ai.kumbuka.documents.contract.AttachmentCalls.REDIRECT;
import static ai.kumbuka.documents.contract.AttachmentCalls.base64;
import static ai.kumbuka.documents.contract.AttachmentCalls.png;
import static ai.kumbuka.documents.contract.AttachmentCalls.refused;
import static ai.kumbuka.documents.contract.AttachmentCalls.sha256;
import static ai.kumbuka.documents.contract.AttachmentCalls.uploaded;
import static ai.kumbuka.documents.contract.AttachmentCalls.visibleBucket;
import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The delivery of the attachment store (REA-0001 S11, D10; the sections
 * concept, section 21), against the running service, PostgreSQL under the
 * runtime role and SeaweedFS: a granted delivery answers {@code 200} without a
 * body, with the redirect header, whose target read against the store serves
 * exactly the uploaded bytes, and with every header of the content and the
 * cache at its value; an SVG is an attachment, a PNG and a PDF inline; a
 * matching {@code If-None-Match} answers {@code 304} without the redirect
 * header; a scope the caller does not see, a caller without any permission of
 * the service, an absent bucket and an absent object answer {@code NOT_FOUND}
 * without the redirect header (the gate's refusal of the read permission in a
 * scope the caller sees, which no role of the community edition reaches, is
 * shown in {@code surface.AttachmentSurfaceModuleTest}); a kind other than {@code image} and
 * {@code file} is {@code ADDRESS_MALFORMED}; and a request header of the name
 * of the redirect header appears in no answer.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@WithTestResource(ObjectStoreResource.class)
@TestProfile(WithoutRealm.class)
class AttachmentDeliveryIT {

    private static final String MARK = "marked93c4";
    private static final String ABSENT = "0".repeat(64);

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    void a_granted_delivery_carries_every_header_at_its_value_and_no_body() {
        byte[] bytes = png("delivered");
        String digest = sha256(bytes);
        assertThat(uploaded(DatabaseResource.VISIBLE, bytes, "image/png", "stored.png").statusCode()).isEqualTo(201);

        Response delivered = given().get("/attachments/" + DatabaseResource.VISIBLE + "/image/" + digest);

        assertThat(delivered.statusCode()).as(delivered.asString()).isEqualTo(200);
        assertThat(delivered.asByteArray()).as("no byte of the object passes the service").isEmpty();
        String target = ObjectStoreResource.endpoint() + "/" + visibleBucket() + "/image/" + digest;
        assertThat(delivered.header(REDIRECT)).isEqualTo(target);
        assertThat(ObjectStoreResource.served(delivered.header(REDIRECT))).as("the target serves the uploaded bytes")
            .isEqualTo(bytes);
        assertThat(delivered.header("Content-Type")).isEqualTo("image/png");
        assertThat(delivered.header("Content-Disposition")).as("the name of the metadata")
            .isEqualTo("inline; filename=\"stored.png\"; filename*=UTF-8''stored.png");
        assertThat(delivered.header("Repr-Digest")).isEqualTo("sha-256=:" + base64(bytes) + ":");
        assertThat(delivered.header("ETag")).isEqualTo("\"" + digest + "\"");
        assertThat(delivered.header("Cache-Control")).isEqualTo("private, no-cache");
        assertThat(delivered.header("Content-Security-Policy")).isEqualTo("default-src 'none'; sandbox");
        assertThat(delivered.header("X-Content-Type-Options")).isEqualTo("nosniff");

        Response named = given().get("/attachments/" + DatabaseResource.VISIBLE + "/image/" + digest + "/plan.png");
        assertThat(named.statusCode()).as(named.asString()).isEqualTo(200);
        assertThat(named.header("Content-Disposition")).as("the name of the path before that of the metadata")
            .isEqualTo("inline; filename=\"plan.png\"; filename*=UTF-8''plan.png");
        assertThat(named.header(REDIRECT)).as("the name is no part of the lookup").isEqualTo(target);
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    void an_svg_is_an_attachment_and_a_png_and_a_pdf_are_inline() {
        byte[] svg = AttachmentCalls.svg("disposition");
        byte[] pdf = AttachmentCalls.pdf("disposition");
        byte[] image = png("disposition");
        assertThat(uploaded(DatabaseResource.VISIBLE, svg, "image/svg+xml").statusCode()).isEqualTo(201);
        assertThat(uploaded(DatabaseResource.VISIBLE, pdf, "application/pdf").statusCode()).isEqualTo(201);
        assertThat(uploaded(DatabaseResource.VISIBLE, image, "image/png").statusCode()).isEqualTo(201);

        Response asSvg = given().get("/attachments/" + DatabaseResource.VISIBLE + "/file/" + sha256(svg));
        Response asPdf = given().get("/attachments/" + DatabaseResource.VISIBLE + "/file/" + sha256(pdf) + "/a.pdf");
        Response asPng = given().get("/attachments/" + DatabaseResource.VISIBLE + "/image/" + sha256(image));

        assertThat(asSvg.header("Content-Disposition")).isEqualTo("attachment");
        assertThat(asSvg.header("Content-Type")).isEqualTo("image/svg+xml");
        assertThat(asPdf.header("Content-Disposition")).isEqualTo("inline; filename=\"a.pdf\"; filename*=UTF-8''a.pdf");
        assertThat(asPdf.header("Content-Type")).isEqualTo("application/pdf");
        assertThat(asPng.header("Content-Disposition")).isEqualTo("inline");
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    void a_matching_if_none_match_answers_304_without_the_redirect_header() {
        byte[] bytes = png("not modified");
        String digest = sha256(bytes);
        assertThat(uploaded(DatabaseResource.VISIBLE, bytes, "image/png").statusCode()).isEqualTo(201);
        String path = "/attachments/" + DatabaseResource.VISIBLE + "/image/" + digest;

        Response unchanged = given().header("If-None-Match", "\"" + digest + "\"").get(path);
        Response other = given().header("If-None-Match", "\"" + ABSENT + "\"").get(path);

        assertThat(unchanged.statusCode()).as(unchanged.asString()).isEqualTo(304);
        assertThat(unchanged.header(REDIRECT)).isNull();
        assertThat(unchanged.header("ETag")).isEqualTo("\"" + digest + "\"");
        assertThat(unchanged.asByteArray()).isEmpty();
        assertThat(other.statusCode()).isEqualTo(200);
        assertThat(other.header(REDIRECT)).isNotNull();
        Response absent = given().header("If-None-Match", "*").get("/attachments/" + DatabaseResource.VISIBLE
            + "/image/" + ABSENT);
        refused(absent, "NOT_FOUND", 404, null);
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    void a_kind_outside_image_and_file_or_a_digest_outside_its_form_is_malformed_and_every_absence_not_found() {
        byte[] bytes = png("absent elsewhere");
        String digest = sha256(bytes);
        assertThat(uploaded(DatabaseResource.VISIBLE, bytes, "image/png").statusCode()).isEqualTo(201);

        refused(given().get("/attachments/" + DatabaseResource.VISIBLE + "/export/" + digest), "ADDRESS_MALFORMED",
            400, "deliver");
        refused(given().get("/attachments/" + DatabaseResource.VISIBLE + "/image/" + MARK), "ADDRESS_MALFORMED", 400,
            "deliver");
        for (Response absent : List.of(
                given().get("/attachments/" + DatabaseResource.VISIBLE + "/image/" + ABSENT),
                given().get("/attachments/" + DatabaseResource.VISIBLE + "/file/" + digest),
                given().get("/attachments/" + DatabaseResource.PRIVATE + "/image/" + digest),
                given().get("/attachments/" + DatabaseResource.OTHER + "/image/" + digest),
                given().get("/attachments/" + MARK + "/image/" + digest),
                given().get("/attachments/" + DatabaseResource.VISIBLE + "/image"))) {
            refused(absent, "NOT_FOUND", 404, null);
            assertThat(absent.asString()).doesNotContain(MARK);
        }
        String empty = DatabaseResource.scope("attachments-empty");
        assertThat(ObjectStoreResource.keys(AttachmentCalls.bucket(empty))).as("the scope has no bucket").isEmpty();
        refused(given().get("/attachments/attachments-empty/image/" + digest), "NOT_FOUND", 404, null);
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.FOREIGN_ROLE,
        augmentors = CallerPermissions.class)
    void a_caller_without_any_permission_of_the_service_sees_no_scope_and_gets_no_redirect_header() {
        byte[] bytes = png("foreign role");
        ObjectStoreResource.lay(visibleBucket(), "image/" + sha256(bytes), bytes, "image/png");

        Response refusedRead = given().get("/attachments/" + DatabaseResource.VISIBLE + "/image/" + sha256(bytes));

        refused(refusedRead, "NOT_FOUND", 404, null);
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.READER, augmentors = CallerPermissions.class)
    void a_reader_is_delivered_and_a_request_header_of_the_name_of_the_redirect_header_appears_in_no_answer() {
        String path = "/attachments/" + DatabaseResource.VISIBLE + "/image/";
        byte[] bytes = png("read by a reader");
        String digest = sha256(bytes);
        ObjectStoreResource.lay(visibleBucket(), "image/" + digest, bytes, "image/png");

        Response granted = given().header(REDIRECT, "http://elsewhere/" + MARK).get(path + digest);
        assertThat(granted.statusCode()).as(granted.asString()).isEqualTo(200);
        assertThat(granted.header(REDIRECT)).isEqualTo(ObjectStoreResource.endpoint() + "/" + visibleBucket()
            + "/image/" + digest);
        for (Response answer : List.of(
                granted,
                given().header(REDIRECT, "http://elsewhere/" + MARK).get(path + ABSENT),
                given().header(REDIRECT, "http://elsewhere/" + MARK).get(path + MARK),
                given().header(REDIRECT, "http://elsewhere/" + MARK).header("If-None-Match", "*").get(path + digest),
                given().header(REDIRECT, "http://elsewhere/" + MARK).get("/api/" + DatabaseResource.VISIBLE
                    + "/default/absent"),
                AttachmentCalls.sending(png(MARK), "image/png").header(REDIRECT, "http://elsewhere/" + MARK)
                    .post(AttachmentCalls.upload(DatabaseResource.VISIBLE)))) {
            assertThat(answer.headers().getValues(REDIRECT)).as(answer.statusCode() + " " + answer.asString())
                .noneMatch(value -> value.contains(MARK));
            assertThat(answer.asString()).doesNotContain(MARK);
        }
    }

    @Test
    void an_anonymous_delivery_is_answered_with_the_challenge() {
        Response anonymous = given().get("/attachments/" + DatabaseResource.VISIBLE + "/image/" + ABSENT);

        assertThat(anonymous.statusCode()).as(anonymous.asString()).isEqualTo(401);
        assertThat(anonymous.header("WWW-Authenticate")).isEqualTo("Bearer");
        assertThat(anonymous.header(REDIRECT)).isNull();
    }
}
