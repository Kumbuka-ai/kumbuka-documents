/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.contract;

import ai.kumbuka.documents.DatabaseResource;
import ai.kumbuka.documents.contract.OutlineCalls.Surface;
import ai.kumbuka.documents.domain.DigestCursor;
import ai.kumbuka.documents.surface.SurfaceDeclaration;
import io.restassured.path.json.JsonPath;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The calls the contract tests of the catalogue make ({@code digest},
 * REA-0001 S8): the digest of a scope on REST, {@code POST
 * /api/{scope}:digest} with its page size and cursor in the body, and on MCP;
 * a walk over its pages; the documents laid down, trashed and tagged in a
 * scope of the test's own, which no other test writes in, so that every
 * document and every count of its catalogue is the test's; and a cursor of
 * the catalogue written at run time, for a tenant no call of the service can
 * reach. Every helper fails loudly where a call is refused that should be
 * answered; it holds no test.
 */
final class DigestCalls {

    private DigestCalls() {
    }

    /** A digest of {@code scope} on {@code surface}, with the page size and the cursor where given. */
    static MoveCalls.Answer digest(Surface surface, String scope, Optional<Integer> size, Optional<String> after) {
        Map<String, Object> arguments = new LinkedHashMap<>();
        size.ifPresent(value -> arguments.put("page_size", value));
        after.ifPresent(cursor -> arguments.put("after", cursor));
        if (surface == Surface.REST) {
            return rest(scope, arguments.isEmpty() ? null : SectionCalls.text(arguments));
        }
        Map<String, Object> sent = new LinkedHashMap<>();
        sent.put("scope", scope);
        sent.putAll(arguments);
        return MoveCalls.mcp("documents_digest", sent);
    }

    /** The first page of {@code scope} in the standard size. */
    static MoveCalls.Answer digest(Surface surface, String scope) {
        return digest(surface, scope, Optional.empty(), Optional.empty());
    }

    /** {@code POST /api/{scope}:digest} with {@code body}, or without a body where it is null. */
    static MoveCalls.Answer rest(String scope, String body) {
        return MoveCalls.rest(call(body).post("/api/" + scope + ":digest"));
    }

    /** A request with {@code body} as JSON, or without a body where it is null. */
    static RequestSpecification call(String body) {
        RequestSpecification call = given().redirects().follow(false);
        return body == null ? call : call.contentType("application/json").body(body);
    }

    /** A page of {@code scope}, which the service answers and does not refuse. */
    static JsonPath page(Surface surface, String scope, Optional<Integer> size, Optional<String> after) {
        MoveCalls.Answer answer = digest(surface, scope, size, after);
        assertThat(answer.refused()).as(answer.raw()).isFalse();
        assertThat(answer.status()).as(answer.raw()).isEqualTo(200);
        return answer.body();
    }

    /**
     * Every page of {@code scope}, walked by the cursors with the page sizes
     * {@code sizes}, the last size kept for every further page; fails loudly
     * where the walk does not end within 100 pages.
     */
    static List<JsonPath> walk(Surface surface, String scope, List<Integer> sizes) {
        List<JsonPath> pages = new ArrayList<>();
        Optional<String> after = Optional.empty();
        do {
            int size = sizes.get(Math.min(pages.size(), sizes.size() - 1));
            JsonPath page = page(surface, scope, Optional.of(size), after);
            pages.add(page);
            after = Optional.ofNullable(page.getString("next_cursor"));
        } while (after.isPresent() && pages.size() < 100);
        assertThat(after).as("the walk of " + scope + " ends within 100 pages").isEmpty();
        return pages;
    }

    /** The slugs of the documents of a page, in its order. */
    static List<String> slugs(JsonPath page) {
        List<String> addresses = page.getList("documents.address");
        assertThat(addresses).as("the documents of the page: " + page.prettify()).isNotNull();
        return addresses.stream().map(address -> address.substring(address.lastIndexOf('/') + 1)).toList();
    }

    /** The complete address of the document {@code slug} in the folder default of {@code scope}. */
    static String address(String scope, String slug) {
        return SurfaceDeclaration.SERVICE + "://" + scope + "/default/" + slug;
    }

    /** Lays down the document {@code slug} in the folder default of {@code scope}, and answers it. */
    static JsonPath created(String scope, String slug, String purpose) {
        Response created = SectionCalls.json().body(SectionCalls.text(Map.of("slug", slug, "fields",
            Map.of("title", "Title of " + slug, "purpose", purpose, "language", "en"))))
            .post("/api/" + scope + "/default");
        assertThat(created.statusCode()).as(created.asString()).isEqualTo(201);
        return created.jsonPath();
    }

    /** Lays down the documents {@code slugs} in the folder default of {@code scope}, in this order. */
    static void created(String scope, List<String> slugs) {
        slugs.forEach(slug -> created(scope, slug, "What " + slug + " is for."));
    }

    /** Moves the document {@code slug} of {@code scope} into the trash under its token as it stands. */
    static void trashed(String scope, String slug) {
        Response read = given().queryParam("include", "meta").get("/api/" + scope + "/default/" + slug);
        assertThat(read.statusCode()).as(read.asString()).isEqualTo(200);
        Response trashed = SectionCalls.json().header("If-Match", "\"" + read.jsonPath().getString("conflict_token")
            + "\"").post("/api/" + scope + "/default/" + slug + ":trash");
        assertThat(trashed.statusCode()).as(trashed.asString()).isEqualTo(200);
        assertThat(trashed.jsonPath().getString("fields.existence")).isEqualTo("trashed");
    }

    /**
     * Lays down, past every policy, the row of the folder {@code selector} of
     * the scope {@code scopeId} of {@code tenant}, open, with {@code title}
     * and {@code purpose}: for a scope or a tenant no call of the writer
     * reaches, and for the row of {@code default}, which no call lays down.
     */
    static void folderRow(String tenant, String scopeId, String selector, String title, String purpose) {
        DatabaseResource.execute("INSERT INTO documents.folder (id, tenant_id, scope_id, selector, title, purpose, "
            + "withdrawn, conflict_token, created_at, updated_at) VALUES (gen_random_uuid(), '" + tenant + "', '"
            + scopeId + "', '" + selector + "', '" + title + "', '" + purpose + "', false, now(), now(), now())");
    }

    /** Removes, past every policy, the row of the folder {@code selector} of the scope {@code scopeId}. */
    static void noFolderRow(String scopeId, String selector) {
        DatabaseResource.execute("DELETE FROM documents.folder WHERE scope_id = '" + scopeId + "' AND selector = '"
            + selector + "'");
    }

    /**
     * Lays down, past every policy, a live document {@code slug} in the folder
     * default of the scope {@code scopeId} of {@code tenant}: in a scope or a
     * tenant no call of the writer reaches.
     */
    static void seeded(String tenant, String scopeId, String slug) {
        DatabaseResource.execute("INSERT INTO documents.document (id, tenant_id, scope_id, folder, slug, title, "
            + "purpose, language, existence, version, conflict_token, created_at, updated_at) VALUES "
            + "(gen_random_uuid(), '" + tenant + "', '" + scopeId + "', 'default', '" + slug + "', 'Seeded', "
            + "'Laid down past the verbs.', 'en', 'live', 1, now(), now(), now())");
    }

    /** Removes, past every policy, the document {@code slug} of the scope {@code scopeId}. */
    static void unseeded(String scopeId, String slug) {
        DatabaseResource.execute("DELETE FROM documents.document WHERE scope_id = '" + scopeId + "' AND slug = '"
            + slug + "'");
    }

    /**
     * A cursor of the catalogue for {@code tenant} and {@code scope}, after
     * the document {@code slug} of the folder default, written at run time, so
     * that a test can send one the service never handed out, such as one of
     * another tenant.
     */
    static String cursor(String tenant, String scope, String slug) {
        return new DigestCursor(UUID.fromString(tenant), scope, "default", slug).write();
    }
}
