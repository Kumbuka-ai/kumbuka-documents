/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.contract;

import ai.kumbuka.documents.DatabaseResource;
import io.restassured.path.json.JsonPath;
import io.restassured.specification.RequestSpecification;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The calls of the tests of the filter of query: a query on each of its three
 * ways in -- {@code GET} with the arguments in the query, {@code POST .../$query}
 * with them in the body, and the tool {@code documents_query} --, a walk over
 * every page, and the rows of the documents and their tags laid down past
 * every policy, so that a test chooses every value a filter compares.
 */
final class QueryCalls {

    /** The ways a query comes in. */
    enum Way { GET, BODY, MCP }

    private QueryCalls() {
    }

    /** A query of {@code folder} of {@code scope} on {@code way}, with {@code arguments} and the target. */
    static MoveCalls.Answer query(Way way, String scope, String folder, Map<String, Object> arguments) {
        Map<String, Object> sent = new LinkedHashMap<>();
        sent.put("target", "document");
        sent.putAll(arguments);
        return switch (way) {
            case GET -> {
                RequestSpecification call = given().redirects().follow(false);
                sent.forEach(call::queryParam);
                yield MoveCalls.rest(call.get("/api/" + scope + "/" + folder));
            }
            case BODY -> MoveCalls.rest(SectionCalls.json().redirects().follow(false).body(SectionCalls.text(sent))
                .post("/api/" + scope + "/" + folder + "/$query"));
            case MCP -> {
                Map<String, Object> tool = new LinkedHashMap<>();
                tool.put("scope", scope);
                tool.put("folder", folder);
                tool.putAll(sent);
                yield MoveCalls.mcp("documents_query", tool);
            }
        };
    }

    /** A page the service answers and does not refuse. */
    static JsonPath page(Way way, String scope, String folder, Map<String, Object> arguments) {
        MoveCalls.Answer answer = query(way, scope, folder, arguments);
        assertThat(answer.refused()).as(answer.raw()).isFalse();
        assertThat(answer.status()).as(answer.raw()).isEqualTo(200);
        return answer.body();
    }

    /**
     * Every page of the query, walked by its cursors with {@code size} per
     * page and {@code arguments} on every page; fails loudly where the walk
     * does not end within 200 pages or hands out a document twice.
     */
    static List<JsonPath> walk(Way way, String scope, String folder, int size, Map<String, Object> arguments) {
        List<JsonPath> pages = new ArrayList<>();
        Optional<String> after = Optional.empty();
        do {
            Map<String, Object> sent = new LinkedHashMap<>(arguments);
            sent.put("page_size", size);
            after.ifPresent(cursor -> sent.put("after", cursor));
            JsonPath page = page(way, scope, folder, sent);
            assertThat(page.getList("objects")).as("a page holds at most its size").hasSizeLessThanOrEqualTo(size);
            pages.add(page);
            after = Optional.ofNullable(page.getString("next_cursor"));
        } while (after.isPresent() && pages.size() < 200);
        assertThat(after).as("the walk ends within 200 pages").isEmpty();
        List<String> handed = pages.stream().flatMap(page -> addresses(page).stream()).toList();
        assertThat(new HashSet<>(handed)).as("no document twice: " + handed).hasSize(handed.size());
        return pages;
    }

    /** The addresses of the objects of a page, in its order. */
    static List<String> addresses(JsonPath page) {
        List<String> addresses = page.getList("objects.address");
        assertThat(addresses).as("the objects of the page: " + page.prettify()).isNotNull();
        return addresses;
    }

    /** The folder and the slug of each object of a page, as {@code folder/slug}, in its order. */
    static List<String> paths(JsonPath page) {
        return addresses(page).stream().map(QueryCalls::path).toList();
    }

    /** The folder and the slug of each object of every page, in the order handed out. */
    static List<String> paths(List<JsonPath> pages) {
        return pages.stream().flatMap(page -> paths(page).stream()).toList();
    }

    private static String path(String address) {
        String[] parts = address.split("/");
        return parts[parts.length - 2] + "/" + parts[parts.length - 1];
    }

    /**
     * Lays down, past every policy, the document {@code slug} in {@code folder}
     * of the scope {@code scopeId} of {@code tenant}, with the columns
     * {@code columns} over the defaults of a live document of version 1, and
     * the tags {@code tags} attached to it; where the address holds a
     * document already, nothing.
     */
    static void seeded(String tenant, String scopeId, String folder, String slug, Map<String, String> columns,
                       List<String> tags) {
        Map<String, String> values = new LinkedHashMap<>();
        values.put("title", "'Title of " + slug + "'");
        values.put("purpose", "'What " + slug + " is for.'");
        values.put("language", "'en'");
        values.put("existence", "'live'");
        values.put("version", "1");
        values.put("conflict_token", "'2026-12-14T06:00:00Z'");
        values.put("created_at", "'2026-12-14T06:00:00Z'");
        values.put("updated_at", "'2026-12-14T06:00:00Z'");
        values.putAll(columns);
        DatabaseResource.execute("INSERT INTO documents.document (id, tenant_id, scope_id, folder, slug, "
            + String.join(", ", values.keySet()) + ") VALUES (gen_random_uuid(), '" + tenant + "', '" + scopeId
            + "', '" + folder + "', '" + slug + "', " + String.join(", ", values.values())
            + ") ON CONFLICT DO NOTHING");
        for (String tag : tags) {
            DatabaseResource.execute("INSERT INTO documents.tag_attachment (id, tenant_id, scope_id, document_id, "
                + "section_id, token, created_at) SELECT gen_random_uuid(), d.tenant_id, d.scope_id, d.id, NULL, '"
                + tag + "', now() FROM documents.document d WHERE d.tenant_id = '" + tenant + "' AND d.scope_id = '"
                + scopeId + "' AND d.folder = '" + folder + "' AND d.slug = '" + slug + "' ON CONFLICT DO NOTHING");
        }
    }

    /** {@link #seeded} in the bound tenant. */
    static void seeded(String scopeId, String folder, String slug, Map<String, String> columns, List<String> tags) {
        seeded(DatabaseResource.TENANT, scopeId, folder, slug, columns, tags);
    }

    /**
     * The folder and the slug of the documents of the scope {@code scopeId}
     * that {@code where} selects, in {@code order}, as the store holds them
     * and the runtime role reads them bound to the tenant and the writer:
     * the expectation of a walk, read beside the service and not through it.
     */
    static List<String> stored(String scopeId, String where, String order) {
        String joined = DatabaseResource.textAsRuntime(DatabaseResource.TENANT, DatabaseResource.WRITER,
            "SELECT string_agg(folder || '/' || slug, ',' " + order + ") FROM document d WHERE scope_id = '"
                + scopeId + "' AND (" + where + ")");
        return joined == null || joined.isEmpty() ? List.of() : List.of(joined.split(","));
    }
}
