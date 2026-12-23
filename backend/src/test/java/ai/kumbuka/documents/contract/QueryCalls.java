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
 * every page, and the rows of the documents, their sections, their tags and
 * their machine-maintained summaries laid down past every policy, so that a
 * test chooses every value a filter compares.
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

    /** The folder, the slug of the document and the slug of each section of a page, as {@code folder/document/section}. */
    static List<String> sectionPaths(JsonPath page) {
        return addresses(page).stream().map(QueryCalls::sectionPath).toList();
    }

    /** The folder, the slug of the document and the slug of each section of every page, in the order handed out. */
    static List<String> sectionPaths(List<JsonPath> pages) {
        return pages.stream().flatMap(page -> sectionPaths(page).stream()).toList();
    }

    private static String sectionPath(String address) {
        String[] parts = address.split("/");
        return parts[parts.length - 3] + "/" + parts[parts.length - 2] + "/" + parts[parts.length - 1];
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
     * Lays down, past every policy, the section {@code slug} of the document
     * {@code document} in {@code folder} of the scope {@code scopeId} of
     * {@code tenant}, behind the last section of the document, with the
     * columns {@code columns} over the defaults of a live, active, unprotected
     * section of version 1 without a validity window, and the tags
     * {@code tags} attached to the section itself; where the document holds a
     * section of that slug already, no second one (the ordinal is a deferred
     * constraint, which no {@code ON CONFLICT} can name).
     */
    static void seededSection(String tenant, String scopeId, String folder, String document, String slug,
                              Map<String, String> columns, List<String> tags) {
        Map<String, String> values = new LinkedHashMap<>();
        values.put("title", "'Title of " + slug + "'");
        values.put("body", "'Body of " + slug + ".'");
        values.put("language_effective", "'en'");
        values.put("availability", "'active'");
        values.put("protected", "false");
        values.put("existence", "'live'");
        values.put("version", "1");
        values.put("conflict_token", "'2026-12-14T06:00:00Z'");
        values.put("created_at", "'2026-12-14T06:00:00Z'");
        values.put("updated_at", "'2026-12-14T06:00:00Z'");
        values.putAll(columns);
        String owner = " FROM documents.document d WHERE d.tenant_id = '" + tenant + "' AND d.scope_id = '" + scopeId
            + "' AND d.folder = '" + folder + "' AND d.slug = '" + document + "'";
        DatabaseResource.execute("INSERT INTO documents.section (id, tenant_id, scope_id, document_id, slug, ordinal, "
            + String.join(", ", values.keySet()) + ") SELECT gen_random_uuid(), d.tenant_id, d.scope_id, d.id, '" + slug
            + "', (SELECT coalesce(max(o.ordinal), 0) + 1 FROM documents.section o WHERE o.document_id = d.id), "
            + String.join(", ", values.values()) + owner + " AND NOT EXISTS (SELECT 1 FROM documents.section x WHERE "
            + "x.document_id = d.id AND x.slug = '" + slug + "')");
        for (String tag : tags) {
            DatabaseResource.execute("INSERT INTO documents.tag_attachment (id, tenant_id, scope_id, document_id, "
                + "section_id, token, created_at) SELECT gen_random_uuid(), s.tenant_id, s.scope_id, NULL, s.id, '"
                + tag + "', now() FROM documents.section s WHERE s.slug = '" + slug + "' AND s.document_id = (SELECT "
                + "d.id" + owner + ") ON CONFLICT DO NOTHING");
        }
    }

    /** {@link #seededSection(String, String, String, String, String, Map, List)} in the bound tenant. */
    static void seededSection(String scopeId, String folder, String document, String slug, Map<String, String> columns,
                              List<String> tags) {
        seededSection(DatabaseResource.TENANT, scopeId, folder, document, slug, columns, tags);
    }

    /**
     * Lays down, past every policy, the machine field {@code name} derived
     * from the version {@code inputVersion} on the document {@code document} in
     * {@code folder} of the scope {@code scopeId} of the bound tenant, or on its
     * section {@code section} where one is named; where the owner carries the
     * field already, its input version is written anew.
     */
    static void derived(String scopeId, String folder, String document, Optional<String> section, String name,
                        long inputVersion) {
        String owner = "(SELECT d.id FROM documents.document d WHERE d.tenant_id = '" + DatabaseResource.TENANT
            + "' AND d.scope_id = '" + scopeId + "' AND d.folder = '" + folder + "' AND d.slug = '" + document + "')";
        String value = "summary".equals(name) ? "'\"a summary\"'" : "'[\"topic:a\"]'";
        String columns = "INSERT INTO documents.machine_field (id, tenant_id, scope_id, document_id, section_id, name, "
            + "value, written_by, model, node, witnessed, input_version, written_at) ";
        String rest = "'" + name + "', " + value + "::jsonb, '" + DatabaseResource.WRITER + "', 'probe-model', NULL, "
            + "false, " + inputVersion + ", now()";
        DatabaseResource.execute(section.map(slug -> columns + "SELECT gen_random_uuid(), s.tenant_id, s.scope_id, "
                + "NULL, s.id, " + rest + " FROM documents.section s WHERE s.document_id = " + owner + " AND s.slug = '"
                + slug + "' ON CONFLICT (section_id, name) DO UPDATE SET input_version = EXCLUDED.input_version")
            .orElse(columns + "SELECT gen_random_uuid(), '" + DatabaseResource.TENANT + "', '" + scopeId + "', "
                + owner + ", NULL, " + rest + " ON CONFLICT (document_id, name) DO UPDATE SET input_version = "
                + "EXCLUDED.input_version"));
    }

    /**
     * The folder, the slug of the document and the slug of the sections of
     * the scope {@code scopeId} that {@code where} selects -- over the section
     * {@code s} and its document {@code d} --, in {@code order}, as the store
     * holds them and the runtime role reads them bound to the tenant and the
     * writer: the expectation of a walk, read beside the service and not
     * through it.
     */
    static List<String> storedSections(String scopeId, String where, String order) {
        String joined = DatabaseResource.textAsRuntime(DatabaseResource.TENANT, DatabaseResource.WRITER,
            "SELECT string_agg(d.folder || '/' || d.slug || '/' || s.slug, ',' " + order + ") FROM section s JOIN "
                + "document d ON d.id = s.document_id WHERE s.scope_id = '" + scopeId + "' AND (" + where + ")");
        return joined == null || joined.isEmpty() ? List.of() : List.of(joined.split(","));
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
