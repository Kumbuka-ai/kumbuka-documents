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
import io.quarkus.test.common.http.TestHTTPResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import io.quarkus.test.security.TestSecurity;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.net.URL;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The bound of the body (REA-0001 A4 for the upload; 10 MiB, the default of
 * Quarkus, for every other route), against the running service: a body of
 * 10 MiB and one byte is refused by the HTTP layer with a bare {@code 413},
 * without the envelope of the service, on a route of the content surface, a
 * route of the administration surface and {@code /mcp}, each sent once with
 * {@code Content-Length} and once without it (chunked); a body of 10 MiB
 * exactly passes the HTTP layer there and is answered by the service; a call
 * without a token is bound as well, its body read before the challenge; the
 * literal paths {@code declaration} and {@code whoami} take 10 MiB also below
 * {@code /admin/attachments}, written plainly, percent-encoded or behind a dot
 * segment, which the router normalises; and an
 * upload of 25 MiB is taken, sent either way. The bounds are written here in
 * bytes: 10 485 760 and 26 214 400.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@WithTestResource(ObjectStoreResource.class)
@TestProfile(WithoutRealm.class)
class BodyLimitIT {

    private static final int TEN_MIB = 10_485_760;
    private static final int TWENTY_FIVE_MIB = 26_214_400;
    private static final List<String> ROUTES = List.of(
        "PUT /api/" + DatabaseResource.VISIBLE + "/default/limit-doc/limit-section",
        "POST /api/" + DatabaseResource.VISIBLE + "/admin/trash:empty",
        "POST /mcp");

    @TestHTTPResource("/")
    URL root;

    private final HttpClient client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
        .connectTimeout(Duration.ofSeconds(10)).build();

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    void ten_mib_and_one_byte_are_refused_bare_on_every_route_but_the_upload_with_and_without_content_length()
            throws Exception {
        byte[] over = filled(TEN_MIB + 1);
        for (String route : ROUTES) {
            for (boolean chunked : new boolean[] {false, true}) {
                HttpResponse<String> answer = sent(route, over, chunked);
                assertThat(answer.statusCode()).as(route + (chunked ? " chunked" : " with Content-Length") + ": "
                    + brief(answer)).isEqualTo(413);
                assertThat(answer.body()).as("the refusal of the HTTP layer, without the envelope")
                    .doesNotContain("\"reason\"");
            }
        }
    }

    @Test
    void the_literal_paths_below_api_take_ten_mib_also_where_their_path_reads_like_the_upload() throws Exception {
        byte[] over = filled(TEN_MIB + 1);
        for (String path : List.of("/api/declaration/admin/attachments", "/api/whoami/admin/attachments",
                "/api/%64eclaration/admin/attachments", "/api/probe-documents/../whoami/admin/attachments")) {
            for (boolean chunked : new boolean[] {false, true}) {
                HttpResponse<String> answer = sent("POST " + path, over, chunked);
                assertThat(answer.statusCode()).as(path + (chunked ? " chunked" : " with Content-Length")
                    + ", without a token: " + brief(answer)).isEqualTo(413);
            }
        }
    }

    @Test
    void a_call_without_a_token_is_bound_as_well() throws Exception {
        HttpResponse<String> answer = sent(ROUTES.get(0), filled(TEN_MIB + 1), true);

        assertThat(answer.statusCode()).as("refused before the challenge is answered: " + brief(answer))
            .isEqualTo(413);
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    void ten_mib_exactly_pass_the_http_layer_and_are_answered_by_the_service() throws Exception {
        byte[] bound = filled(TEN_MIB);
        for (String route : ROUTES) {
            for (boolean chunked : new boolean[] {false, true}) {
                HttpResponse<String> answer = sent(route, bound, chunked);
                assertThat(answer.statusCode()).as(route + (chunked ? " chunked" : " with Content-Length") + ": "
                    + brief(answer)).isNotEqualTo(413).isLessThan(500);
            }
        }
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    void an_upload_of_25_mib_is_taken_with_and_without_content_length() throws Exception {
        for (boolean chunked : new boolean[] {false, true}) {
            byte[] bytes = filled(TWENTY_FIVE_MIB);
            System.arraycopy(AttachmentCalls.PNG_SIGNATURE, 0, bytes, 0, AttachmentCalls.PNG_SIGNATURE.length);
            bytes[TWENTY_FIVE_MIB - 1] = (byte) (chunked ? 'c' : 'l');
            HttpResponse<String> answer = sent("POST " + AttachmentCalls.upload(DatabaseResource.VISIBLE), bytes,
                chunked, "image/png");
            assertThat(answer.statusCode()).as((chunked ? "chunked: " : "with Content-Length: ") + brief(answer))
                .isEqualTo(201);
        }
    }

    private HttpResponse<String> sent(String route, byte[] body, boolean chunked) throws IOException,
            InterruptedException {
        return sent(route, body, chunked, "application/json");
    }

    /** Sends {@code body} on {@code route}, {@code METHOD /path}, with its length or chunked; answers the answer. */
    private HttpResponse<String> sent(String route, byte[] body, boolean chunked, String contentType)
            throws IOException, InterruptedException {
        String[] parts = route.split(" ", 2);
        HttpRequest.BodyPublisher publisher = chunked
            ? HttpRequest.BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(body))
            : HttpRequest.BodyPublishers.ofByteArray(body);
        HttpRequest request = HttpRequest.newBuilder(URI.create(root.toString().replaceAll("/$", "") + parts[1]))
            .timeout(Duration.ofSeconds(60)).header("Content-Type", contentType).method(parts[0], publisher).build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    /** {@code length} bytes of the letter a. */
    private static byte[] filled(int length) {
        byte[] bytes = new byte[length];
        Arrays.fill(bytes, (byte) 'a');
        return bytes;
    }

    /** The status and the first characters of the body of {@code answer}, for a description. */
    private static String brief(HttpResponse<String> answer) {
        String body = answer.body();
        return answer.statusCode() + " " + (body.length() > 200 ? body.substring(0, 200) : body);
    }
}
