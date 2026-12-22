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
import ai.kumbuka.documents.contract.OutlineCalls.Surface;
import ai.kumbuka.documents.domain.EdgeCursor;
import ai.kumbuka.documents.domain.EdgeKey;
import ai.kumbuka.documents.domain.EdgeLine;
import ai.kumbuka.documents.domain.OutlineCursor;
import ai.kumbuka.documents.domain.Projection;
import ai.kumbuka.documents.platform.CallerPermissions;
import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import io.quarkus.test.security.TestSecurity;
import io.restassured.response.Response;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static ai.kumbuka.documents.contract.DigestCalls.digest;
import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * What the catalogue of a scope ({@code digest}, REA-0001 S8) refuses, on
 * REST and on MCP, against the running service and PostgreSQL under the real
 * roles (C22.3), in the check order of C1.3: the page size by the rule of a
 * query, the cursor by its form and its bindings -- a cursor of another
 * scope, another tenant or another call is foreign, and decided before the
 * scope is looked at --, every argument the call does not declare, the body,
 * the routes of the path of one segment (C3.3), and a failure of the store.
 * Every code the declaration names for the call is raised here on this call,
 * and none beyond (C8.8).
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
class DigestRefusalIT {

    private static final String SCOPE = "digest-refusals";
    private static final List<String> ACCEPTS = List.of("scope", "page_size", "after");

    private final Set<String> raised = new LinkedHashSet<>();

    @Test
    void every_code_the_declaration_names_for_the_digest_is_raised_on_it_and_none_beyond() {
        DatabaseResource.scope(SCOPE);
        DigestCalls.created(SCOPE, List.of("entry-a", "entry-b"));
        pageSizes();
        cursors();
        arguments();
        DatabaseResource.execute("REVOKE SELECT ON documents.folder FROM " + DatabaseResource.RUNTIME);
        try {
            for (Surface surface : Surface.values()) {
                refused(surface, digest(surface, SCOPE), "UNEXPECTED_FAILURE", 500, List.of());
            }
        } finally {
            DatabaseResource.execute("GRANT SELECT ON documents.folder TO " + DatabaseResource.RUNTIME);
        }
        assertThat(digest(Surface.REST, SCOPE).status()).as("the grant back, the digest answers").isEqualTo(200);

        Response declaration = given().get("/api/declaration");
        List<String> declared = declaration.jsonPath().getList("calls.find { it.rest_name == 'digest' }.refusals");
        assertThat(new ArrayList<>(raised)).as("every code declared for digest, and none beyond")
            .containsExactlyInAnyOrderElementsOf(declared);
    }

    /** {@code page_size} 0, 201, a text and a fraction are refused; {@code null} is the page size left out. */
    private void pageSizes() {
        for (Object size : List.of(0, 201, "10", 1.5)) {
            for (Surface surface : Surface.values()) {
                refused(surface, call(surface, Map.of("page_size", size)), "PAGE_SIZE_REJECTED", 400,
                    List.of("page_size"));
            }
        }
        Map<String, Object> none = new LinkedHashMap<>();
        none.put("page_size", null);
        for (Surface surface : Surface.values()) {
            MoveCalls.Answer answered = call(surface, none);
            assertThat(answered.refused()).as(surface + ": null is a page size left out: " + answered.raw()).isFalse();
            assertThat(DigestCalls.slugs(answered.body())).containsExactly("entry-a", "entry-b");
        }
        refused(Surface.REST, DigestCalls.rest(SCOPE, "{\"page_size\":200}"), null, 200, List.of());
        refused(Surface.REST, DigestCalls.rest(SCOPE, "{\"page_size\":1}"), null, 200, List.of());
    }

    /**
     * A cursor that is no cursor of the service is malformed; one of another
     * scope, another tenant or another call is foreign, also where the scope
     * it is sent to is one the caller does not see; a digest cursor sent to a
     * read of a view or of the edges is foreign there.
     */
    private void cursors() {
        String own = DigestCalls.page(Surface.REST, SCOPE, Optional.of(1), Optional.empty()).getString("next_cursor");
        assertThat(own).isNotBlank();
        for (String malformed : List.of("", "not base64 at all!", encode("g1|only|three"),
                encode("g2|" + DatabaseResource.TENANT + "|" + SCOPE + "|default|entry-a"))) {
            for (Surface surface : Surface.values()) {
                refused(surface, call(surface, Map.of("after", malformed)), "CURSOR_MALFORMED", 400,
                    List.of("after"));
            }
        }
        String otherScope = "digest-refusals-other";
        DatabaseResource.scope(otherScope);
        Response query = given().queryParam("target", "document").queryParam("page_size", 1)
            .get("/api/" + SCOPE + "/default");
        assertThat(query.statusCode()).as(query.asString()).isEqualTo(200);
        UUID tenant = UUID.fromString(DatabaseResource.TENANT);
        UUID document = UUID.randomUUID();
        Instant token = Instant.parse("2026-12-22T06:00:00Z");
        Map<String, String> foreign = new LinkedHashMap<>();
        foreign.put("another scope", DigestCalls.cursor(DatabaseResource.TENANT, otherScope, "entry-a"));
        foreign.put("another tenant", DigestCalls.cursor(DatabaseResource.OTHER_TENANT, SCOPE, "entry-a"));
        foreign.put("query", query.jsonPath().getString("next_cursor"));
        foreign.put("outline", new OutlineCursor(tenant, SCOPE, "default", "entry-a", document, Projection.OUTLINE,
            token, 1, "intro").write());
        foreign.put("fulldocument", new OutlineCursor(tenant, SCOPE, "default", "entry-a", document,
            Projection.FULLDOCUMENT, token, 1, "intro").write());
        foreign.put("refs", new EdgeCursor(tenant, SCOPE, "default", "entry-a", document, Optional.empty(),
            new EdgeKey(EdgeLine.OUTGOING, "default/entry-a", "default/entry-b", "prose")).write());
        foreign.forEach((kind, cursor) -> {
            assertThat(cursor).as(kind).isNotBlank();
            for (Surface surface : Surface.values()) {
                refused(surface, call(surface, Map.of("after", cursor)), "CURSOR_FOREIGN", 400, List.of("after"));
            }
        });
        for (String unseen : List.of(DatabaseResource.PRIVATE, "digest-nowhere")) {
            for (Surface surface : Surface.values()) {
                refused(surface, digest(surface, unseen, Optional.empty(), Optional.of(own)), "CURSOR_FOREIGN", 400,
                    List.of("after"));
            }
        }
        refused(Surface.REST, digest(Surface.REST, "digest-nowhere"), "NOT_FOUND", 404, List.of());
        for (String include : List.of("outline", "fulldocument", "refs")) {
            Response read = given().queryParam("include", include).queryParam("after", own)
                .get("/api/" + SCOPE + "/default/entry-a");
            assertThat(read.statusCode()).as(include + ": " + read.asString()).isEqualTo(400);
            assertThat(read.jsonPath().getString("reason")).as("a digest cursor at a read with " + include)
                .isEqualTo("CURSOR_FOREIGN");
        }
    }

    /**
     * Every argument the digest does not declare is refused, a sort, a
     * direction and a folder among them, in the body, in the query and on
     * MCP; the scope is required, in its grammar and a text; the body is a
     * JSON object; a conflict token and an idempotency key are not read.
     */
    private void arguments() {
        for (Map.Entry<String, Object> unknown : Map.<String, Object>of("sort", "slug", "direction", "asc", "folder",
                "default", "target", "document", "scope", SCOPE).entrySet()) {
            refused(Surface.REST, DigestCalls.rest(SCOPE, SectionCalls.text(Map.of(unknown.getKey(),
                unknown.getValue()))), "ARGUMENT_UNKNOWN", 400, List.of());
            if (!unknown.getKey().equals("scope")) {
                refused(Surface.MCP, call(Surface.MCP, Map.of(unknown.getKey(), unknown.getValue())),
                    "ARGUMENT_UNKNOWN", 400, List.of());
            }
            refused(Surface.REST, MoveCalls.rest(DigestCalls.call(null).queryParam(unknown.getKey(),
                unknown.getValue()).post("/api/" + SCOPE + ":digest")), "ARGUMENT_UNKNOWN", 400, List.of());
        }
        refused(Surface.REST, MoveCalls.rest(DigestCalls.call(null).queryParam("page_size", 1)
            .post("/api/" + SCOPE + ":digest")), "ARGUMENT_UNKNOWN", 400, List.of());
        for (String body : List.of("{", "[1]", "7")) {
            refused(Surface.REST, DigestCalls.rest(SCOPE, body), "PAYLOAD_MALFORMED", 400, List.of());
        }
        refused(Surface.MCP, MoveCalls.mcp("documents_digest", Map.of("page_size", 1)), "ARGUMENT_MISSING", 400,
            List.of("scope"));
        refused(Surface.MCP, MoveCalls.mcp("documents_digest", Map.of("scope", 7)), "ARGUMENT_INVALID", 400,
            List.of("scope"));
        refused(Surface.MCP, MoveCalls.mcp("documents_digest", Map.of("scope", SCOPE, "after", 7)),
            "ARGUMENT_INVALID", 400, List.of("after"));
        refused(Surface.MCP, MoveCalls.mcp("documents_digest", Map.of("scope", "Digest-Refusals")),
            "ADDRESS_MALFORMED", 400, List.of("scope"));
        refused(Surface.REST, DigestCalls.rest("Digest-Refusals", null), "ADDRESS_MALFORMED", 400,
            List.of("scope"));
        Response unread = given().header("If-Match", "\"not-a-token\"").header("Idempotency-Key", "")
            .post("/api/" + SCOPE + ":digest");
        assertThat(unread.statusCode()).as("If-Match and Idempotency-Key are not read: " + unread.asString())
            .isEqualTo(200);
        refused(Surface.MCP, MoveCalls.mcp("documents_digest", Map.of("scope", SCOPE, "conflict_token", "t")),
            "ARGUMENT_UNKNOWN", 400, List.of());
    }

    @Test
    void the_path_of_one_segment_carries_the_digest_alone_and_the_reserved_names_stay_reserved() {
        String scope = "/api/" + DatabaseResource.VISIBLE;
        for (Response refused : List.of(given().get(scope + ":digest"), given().get(scope),
                given().body("{}").post(scope), given().body("{}").put(scope + ":digest"),
                given().body("{}").patch(scope), given().delete(scope + ":digest"),
                given().body("{}").post(scope + ":query"), given().body("{}").post(scope + ":trash"))) {
            assertThat(refused.statusCode()).as(refused.asString()).isEqualTo(405);
            assertThat(refused.header("Allow")).isEqualTo("POST");
            assertThat(refused.jsonPath().getString("reason")).isEqualTo("VERB_NOT_CARRIED");
            assertThat(refused.jsonPath().getList("data.accepts")).containsExactly("digest");
        }
        Response unseen = given().get("/api/" + DatabaseResource.PRIVATE + ":digest");
        assertThat(unseen.statusCode()).as("the route is decided before the scope: " + unseen.asString())
            .isEqualTo(405);
        Response assistant = given().header("Kumbuka-Surface", "assistant").get(scope);
        assertThat(assistant.jsonPath().getList("data.accepts")).containsExactly("documents_digest");

        for (String reserved : List.of("/api/declaration:digest", "/api/whoami:digest")) {
            Response malformed = given().post(reserved);
            assertThat(malformed.statusCode()).as(reserved + ": " + malformed.asString()).isEqualTo(400);
            assertThat(malformed.jsonPath().getString("reason")).isEqualTo("ADDRESS_MALFORMED");
            assertThat(malformed.jsonPath().getList("data.offenders")).containsExactly("scope");
        }
        assertThat(given().get("/api/declaration").statusCode()).as("the literal paths stay as they are")
            .isEqualTo(200);
        assertThat(given().get("/api/whoami").statusCode()).isEqualTo(200);
        for (Response absent : List.of(given().get("/api/"), given().body("{}").post("/api/"),
                given().get(scope + "/default/a/b/c"), given().body("{}").post(scope + "/default/a/b/c:digest"))) {
            assertThat(absent.statusCode()).as(absent.asString()).isEqualTo(404);
            assertThat(absent.jsonPath().getString("reason")).isEqualTo("NOT_FOUND");
        }
    }

    /** A digest of {@link #SCOPE} with {@code arguments}, beside the scope on MCP and as the body on REST. */
    private static MoveCalls.Answer call(Surface surface, Map<String, Object> arguments) {
        if (surface == Surface.REST) {
            return DigestCalls.rest(SCOPE, SectionCalls.text(arguments));
        }
        Map<String, Object> sent = new LinkedHashMap<>();
        sent.put("scope", SCOPE);
        sent.putAll(arguments);
        return MoveCalls.mcp("documents_digest", sent);
    }

    /**
     * That {@code answer} is the refusal {@code reason}, on REST with
     * {@code status}, naming {@code offenders} where it names any, and the
     * digest as the call it refused where the route stood; or, where
     * {@code reason} is null, that it is answered with {@code status}.
     */
    private void refused(Surface surface, MoveCalls.Answer answer, String reason, int status,
                         List<String> offenders) {
        if (reason == null) {
            assertThat(answer.refused()).as(answer.raw()).isFalse();
            assertThat(answer.status()).as(answer.raw()).isEqualTo(status);
            return;
        }
        MoveCalls.refused(surface, answer, reason, status);
        if (!reason.equals("PAYLOAD_MALFORMED")) {
            // A REST body that is no JSON object is the adapter's refusal, which no call of the declaration names.
            raised.add(reason);
        }
        if (!reason.equals("NOT_FOUND")) {
            assertThat(answer.body().getString("data.attempted")).as(answer.raw())
                .isEqualTo(surface == Surface.MCP ? "documents_digest" : "digest");
        }
        if (!offenders.isEmpty()) {
            assertThat(answer.body().getList("data.offenders")).as(answer.raw())
                .containsExactlyElementsOf(offenders);
        }
        if (reason.equals("ARGUMENT_UNKNOWN")) {
            assertThat(answer.body().getList("data.accepts")).as(answer.raw()).containsExactlyElementsOf(ACCEPTS);
        }
    }

    private static String encode(String text) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(text.getBytes(StandardCharsets.UTF_8));
    }
}
