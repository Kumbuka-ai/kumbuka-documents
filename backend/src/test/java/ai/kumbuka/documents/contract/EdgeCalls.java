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
import io.restassured.path.json.JsonPath;
import io.restassured.response.Response;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The calls the contract tests of the edges make, on REST and on MCP alike, in
 * the scope every member sees and its folder default: a write of a section, a
 * read of the edges of a document or a section and the walk over all their
 * pages, and the edges and attachment references the store holds. Every helper
 * fails loudly where the call is refused or the walk does not end; it holds no
 * test.
 */
final class EdgeCalls {

    /** The prefix of every address of a document in the scope the tests write in. */
    static final String OWN = "documents://" + SectionCalls.SCOPE + "/default/";

    private EdgeCalls() {
    }

    /** A write of {@code fields} on the section {@code section} of {@code document}, under {@code token} where given. */
    static OutlineCalls.Answer write(Surface surface, String document, String section, String token,
                                     Map<String, Object> fields) {
        if (surface == Surface.REST) {
            Response answer = SectionCalls.write(document, section, token, fields);
            return new OutlineCalls.Answer(answer.statusCode(), answer.statusCode() >= 400, answer.jsonPath(),
                answer.asString());
        }
        Map<String, Object> arguments = new LinkedHashMap<>();
        arguments.put("address", SectionCalls.address(document, section));
        if (token != null) {
            arguments.put("conflict_token", token);
        }
        arguments.put("fields", fields);
        Response answer = SectionCalls.mcp("documents_write", arguments);
        assertThat(answer.statusCode()).as(answer.asString()).isEqualTo(200);
        JsonPath result = answer.jsonPath();
        return new OutlineCalls.Answer(200, result.getBoolean("result.isError"),
            new JsonPath(SectionCalls.text(result.getMap("result.structuredContent"))), answer.asString());
    }

    /** A write that the service takes; answers the conflict token of the section it wrote. */
    static String written(Surface surface, String document, String section, String token,
                          Map<String, Object> fields) {
        OutlineCalls.Answer answer = write(surface, document, section, token, fields);
        assertThat(answer.refused()).as(answer.raw()).isFalse();
        String written = answer.body().getString("conflict_token");
        assertThat(written).as("the conflict token of the section written: " + answer.raw()).isNotBlank();
        return written;
    }

    /** A read of the edges of {@code document}, or of its section {@code section} where given. */
    static OutlineCalls.Answer refs(Surface surface, String document, Optional<String> section,
                                    Optional<String> after) {
        return section.isPresent() ? OutlineCalls.readSection(surface, document, section.get(), "refs", after)
            : OutlineCalls.read(surface, document, "refs", after);
    }

    /** A page of the edges the service answers and does not refuse. */
    static JsonPath page(Surface surface, String document, Optional<String> section, Optional<String> after) {
        OutlineCalls.Answer answer = refs(surface, document, section, after);
        assertThat(answer.refused()).as(answer.raw()).isFalse();
        assertThat(answer.body().getList("fields.edges")).as("the edges of the page: " + answer.raw()).isNotNull();
        return answer.body();
    }

    /**
     * Every edge of the object, walked from the first page by the cursors, each
     * as one line {@code direction source target origin state}. The walk stops
     * at {@value OutlineCalls#MOST_PAGES} pages and fails loudly where a cursor
     * stands after them.
     */
    static List<String> walk(Surface surface, String document, Optional<String> section) {
        List<String> lines = new ArrayList<>();
        Optional<String> after = Optional.empty();
        int pages = 0;
        do {
            JsonPath page = page(surface, document, section, after);
            lines.addAll(lines(page));
            after = Optional.ofNullable(page.getString("fields.next_cursor"));
            pages++;
        } while (after.isPresent() && pages < OutlineCalls.MOST_PAGES);
        assertThat(after).as("the walk of the edges of " + document + " ends within " + OutlineCalls.MOST_PAGES
            + " pages").isEmpty();
        return lines;
    }

    /** The edges of one page, each as one line {@code direction source target origin state}. */
    static List<String> lines(JsonPath page) {
        List<Map<String, Object>> edges = page.getList("fields.edges");
        return edges.stream().map(edge -> edge.get("direction") + " " + edge.get("source") + " "
            + edge.get("target") + " " + edge.get("origin") + " " + edge.get("state")).toList();
    }

    /**
     * The edges of the section {@code section} of {@code document} as the store
     * holds them, each as {@code target state origin}, by target; empty where
     * it holds none.
     */
    static List<String> stored(String document, String section) {
        return split(DatabaseResource.textAsRuntime(DatabaseResource.TENANT, DatabaseResource.WRITER,
            "SELECT string_agg(e.target_address || ' ' || e.state || ' ' || e.origin, ',' ORDER BY e.target_address,"
                + " e.id) FROM edge e JOIN section s ON s.id = e.section_id JOIN document d ON d.id = s.document_id"
                + " WHERE d.slug = '" + document + "' AND d.folder = 'default' AND s.slug = '" + section + "'"));
    }

    /** The identities of the edges of the section {@code section} of {@code document}, in their order. */
    static List<String> storedIdentities(String document, String section) {
        return split(DatabaseResource.textAsRuntime(DatabaseResource.TENANT, DatabaseResource.WRITER,
            "SELECT string_agg(e.id::text, ',' ORDER BY e.id) FROM edge e JOIN section s ON s.id = e.section_id"
                + " JOIN document d ON d.id = s.document_id WHERE d.slug = '" + document + "' AND d.folder ="
                + " 'default' AND s.slug = '" + section + "'"));
    }

    /**
     * The attachment references of the section {@code section} of
     * {@code document}, each as {@code kind sha256}, by kind and digest.
     */
    static List<String> references(String document, String section) {
        return split(DatabaseResource.textAsRuntime(DatabaseResource.TENANT, DatabaseResource.WRITER,
            "SELECT string_agg(r.kind || ' ' || r.sha256, ',' ORDER BY r.kind, r.sha256) FROM attachment_reference r"
                + " JOIN section s ON s.id = r.section_id JOIN document d ON d.id = s.document_id WHERE d.slug = '"
                + document + "' AND d.folder = 'default' AND s.slug = '" + section + "'"));
    }

    /** How many rows of {@code table} carry {@code column} equal to {@code value}, as the runtime role reads them. */
    static long count(String table, String column, String value) {
        return SectionCalls.count("SELECT count(*) FROM " + table + " WHERE " + column + " = '" + value + "'");
    }

    private static List<String> split(String joined) {
        return joined.isEmpty() ? List.of() : List.of(joined.split(",", -1));
    }
}
