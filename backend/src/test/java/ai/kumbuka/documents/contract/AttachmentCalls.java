/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.contract;

import ai.kumbuka.documents.DatabaseResource;
import io.restassured.config.EncoderConfig;
import io.restassured.config.RestAssuredConfig;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The calls on the attachment store the contract tests make -- the upload, the
 * query of the unreferenced objects and the erasure on the administration
 * surface, and the delivery outside {@code /api} -- and the bytes they send.
 * The media type travels as it is written here, without a charset added by
 * the client. It holds no test.
 */
final class AttachmentCalls {

    /** The name of the internal redirect header of a delivery, as the README names it. */
    static final String REDIRECT = "Kumbuka-Attachment-Redirect";

    /** The eight bytes every PNG begins with (ISO/IEC 15948, 5.2). */
    static final byte[] PNG_SIGNATURE = {(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A};

    private static final RestAssuredConfig AS_SENT = RestAssuredConfig.config().encoderConfig(
        EncoderConfig.encoderConfig().appendDefaultContentCharsetToContentTypeIfUndefined(false));

    private AttachmentCalls() {
    }

    /** The path of the upload into {@code scope}. */
    static String upload(String scope) {
        return "/api/" + scope + "/admin/attachments";
    }

    /** The path of the query of the unreferenced objects of {@code scope}. */
    static String unreferencedPath(String scope) {
        return "/api/" + scope + "/admin/attachments:unreferenced";
    }

    /** The answer of a query of the unreferenced objects of {@code scope} with {@code parameters} in its query. */
    static Response unreferenced(String scope, Map<String, ?> parameters) {
        return given().queryParams(parameters).get(unreferencedPath(scope));
    }

    /** The path of the erasure of the object of {@code kind} and {@code sha256} from the store of {@code scope}. */
    static String erasePath(String scope, String kind, String sha256) {
        return "/api/" + scope + "/admin/attachments/" + kind + "/" + sha256 + ":erase";
    }

    /** The answer of an erasure of the object of {@code kind} and {@code sha256} from the store of {@code scope}. */
    static Response erased(String scope, String kind, String sha256) {
        return given().post(erasePath(scope, kind, sha256));
    }

    /** The answer of a delivery of the object of {@code kind} and {@code sha256} of {@code scope}. */
    static Response delivered(String scope, String kind, String sha256) {
        return given().get("/attachments/" + scope + "/" + kind + "/" + sha256);
    }

    /** The paths of the objects of one page of a query of the unreferenced objects, which must answer 200. */
    static List<String> paths(Response page) {
        assertThat(page.statusCode()).as(page.asString()).isEqualTo(200);
        return page.jsonPath().getList("objects.path");
    }

    /** A request that sends {@code bytes} as {@code contentType}, the type as it is written. */
    static RequestSpecification sending(byte[] bytes, String contentType) {
        return given().config(AS_SENT).contentType(contentType).body(bytes);
    }

    /** The answer of an upload of {@code bytes} as {@code contentType} into {@code scope}, without a file name. */
    static Response uploaded(String scope, byte[] bytes, String contentType) {
        return sending(bytes, contentType).post(upload(scope));
    }

    /** The answer of an upload of {@code bytes} as {@code contentType} into {@code scope}, named {@code fileName}. */
    static Response uploaded(String scope, byte[] bytes, String contentType, String fileName) {
        return sending(bytes, contentType).header("Content-Disposition", "attachment; filename=\"" + fileName + "\"")
            .post(upload(scope));
    }

    /** The bytes of a PNG that differ from those of every other test by {@code unique}. */
    static byte[] png(String unique) {
        return concatenated(PNG_SIGNATURE, ("IHDR " + unique).getBytes(StandardCharsets.US_ASCII));
    }

    /** The bytes of a PDF that differ from those of every other test by {@code unique}. */
    static byte[] pdf(String unique) {
        return ("%PDF-1.7\n% " + unique + "\n").getBytes(StandardCharsets.US_ASCII);
    }

    /** The bytes of an SVG that differ from those of every other test by {@code unique}. */
    static byte[] svg(String unique) {
        return ("<svg xmlns=\"http://www.w3.org/2000/svg\"><title>" + unique + "</title></svg>")
            .getBytes(StandardCharsets.UTF_8);
    }

    /** The SHA-256 of {@code bytes}, in lower-case hexadecimal digits, by the platform's digest. */
    static String sha256(byte[] bytes) {
        return HexFormat.of().formatHex(digest(bytes));
    }

    /** The SHA-256 of {@code bytes} in Base64, as RFC 9530 writes it in {@code Repr-Digest}. */
    static String base64(byte[] bytes) {
        return Base64.getEncoder().encodeToString(digest(bytes));
    }

    /** The bucket of the scope of identity {@code scopeId}, as REA-0001 S11 names it. */
    static String bucket(String scopeId) {
        return "scope-" + scopeId;
    }

    /** The bucket of the scope every member sees. */
    static String visibleBucket() {
        return bucket(DatabaseResource.VISIBLE_ID);
    }

    /** That {@code answer} is the refusal {@code reason} with {@code status}, naming {@code call} where it names one. */
    static void refused(Response answer, String reason, int status, String call) {
        assertThat(answer.statusCode()).as(answer.asString()).isEqualTo(status);
        assertThat(answer.jsonPath().getString("reason")).as(answer.asString()).isEqualTo(reason);
        assertThat(answer.header(REDIRECT)).as("no refusal carries the redirect header").isNull();
        if (call != null) {
            assertThat(answer.jsonPath().getString("data.attempted")).as(answer.asString()).isEqualTo(call);
        }
    }

    /**
     * The spool files of uploads that lie in {@code java.io.tmpdir}, by the
     * name {@code adapter.rest.Spool} gives them when it creates them,
     * {@code documents-attachment-*.part}: the
     * service runs in the JVM of the test, so its temporary directory is this.
     */
    static java.util.Set<String> spoolFiles() {
        java.nio.file.Path directory = java.nio.file.Path.of(System.getProperty("java.io.tmpdir"));
        try (java.util.stream.Stream<java.nio.file.Path> files = java.nio.file.Files.list(directory)) {
            return files.map(file -> file.getFileName().toString())
                .filter(name -> name.startsWith("documents-attachment-") && name.endsWith(".part"))
                .collect(java.util.stream.Collectors.toSet());
        } catch (java.io.IOException unreadable) {
            throw new java.io.UncheckedIOException(unreadable);
        }
    }

    /** That the call {@code call} leaves no spool file behind that was not there before it; answers its answer. */
    static Response leavingNoSpoolFile(java.util.function.Supplier<Response> call) {
        java.util.Set<String> before = spoolFiles();
        Response answer = call.get();
        java.util.Set<String> after = new java.util.HashSet<>(spoolFiles());
        after.removeAll(before);
        assertThat(after).as("spool files left by the call answered " + answer.statusCode()).isEmpty();
        return answer;
    }

    private static byte[] digest(byte[] bytes) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(bytes);
        } catch (NoSuchAlgorithmException absent) {
            throw new IllegalStateException("no SHA-256 in this runtime", absent);
        }
    }

    private static byte[] concatenated(byte[] first, byte[] second) {
        byte[] joined = new byte[first.length + second.length];
        System.arraycopy(first, 0, joined, 0, first.length);
        System.arraycopy(second, 0, joined, first.length, second.length);
        return joined;
    }
}
