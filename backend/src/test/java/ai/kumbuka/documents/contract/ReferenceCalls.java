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
import io.restassured.specification.RequestSpecification;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The calls the contract tests of the edges of the reference fields make, on
 * REST and on MCP: a scope with the folder {@code people}, which holds the
 * targets, and a folder declared with fields of type {@code ref}; a read of
 * the edges of a document or a section of any folder with
 * {@code include=refs}, page by page and walked over every page; and the
 * edges the store holds, read under the runtime role. Every helper that needs
 * a call to succeed fails loudly where it is refused; it holds no test.
 */
final class ReferenceCalls {

    /** The folder of the targets of every test. */
    static final String PEOPLE = "people";

    private ReferenceCalls() {
    }

    /**
     * Lays down the scope {@code scope}, its folder {@link #PEOPLE} without a
     * schema, and its folder {@code folder} with a schema version of
     * {@code fields}; answers the technical identity of the scope.
     */
    static String ready(String scope, String folder, String fields) {
        String scopeId = DatabaseResource.scope(scope);
        if (FolderCalls.read(scope, PEOPLE).statusCode() == 404) {
            FolderCalls.declared(scope, PEOPLE);
        }
        ValueCalls.declared(scope, folder, fields);
        return scopeId;
    }

    /** The complete address of {@code path}, {@code <folder>/<document>[/<section>]}, in {@code scope}. */
    static String address(String scope, String path) {
        return "documents://" + scope + "/" + path;
    }

    /** A page of the edges of the object at {@code path} of {@code scope}, after {@code after} where given. */
    static MoveCalls.Answer refs(Surface surface, String scope, String path, Optional<String> after) {
        if (surface == Surface.REST) {
            RequestSpecification call = given().redirects().follow(false).queryParam("include", "refs");
            after.ifPresent(cursor -> call.queryParam("after", cursor));
            return MoveCalls.rest(call.get("/api/" + scope + "/" + path));
        }
        Map<String, Object> arguments = new LinkedHashMap<>();
        arguments.put("address", address(scope, path));
        arguments.put("include", "refs");
        after.ifPresent(cursor -> arguments.put("after", cursor));
        return MoveCalls.mcp("documents_read", arguments);
    }

    /** A page of the edges that the service answers and does not refuse. */
    static JsonPath page(Surface surface, String scope, String path, Optional<String> after) {
        MoveCalls.Answer answer = refs(surface, scope, path, after);
        assertThat(answer.refused()).as(answer.raw()).isFalse();
        assertThat(answer.body().getList("fields.edges")).as("the edges of the page: " + answer.raw()).isNotNull();
        return answer.body();
    }

    /**
     * Every edge of the object at {@code path} of {@code scope}, walked from
     * the first page by the cursors, each as one line of {@link #lines}; fails
     * loudly where the walk does not end within 20 pages.
     */
    static List<String> walk(Surface surface, String scope, String path) {
        List<String> lines = new ArrayList<>();
        Optional<String> after = Optional.empty();
        int pages = 0;
        do {
            JsonPath page = page(surface, scope, path, after);
            lines.addAll(lines(page));
            after = Optional.ofNullable(page.getString("fields.next_cursor"));
            pages++;
        } while (after.isPresent() && pages < 20);
        assertThat(after).as("the walk of the edges of " + path + " ends within 20 pages").isEmpty();
        return lines;
    }

    /**
     * The edges of one page, each as one line {@code direction source target
     * origin field inverse state}, {@code -} for a member the edge does not
     * carry.
     */
    static List<String> lines(JsonPath page) {
        List<Map<String, Object>> edges = page.getList("fields.edges");
        return edges.stream().map(ReferenceCalls::line).toList();
    }

    /** One edge as {@link #lines} writes it. */
    static String line(Map<String, Object> edge) {
        return edge.get("direction") + " " + edge.get("source") + " " + edge.get("target") + " "
            + edge.get("origin") + " " + edge.getOrDefault("field", "-") + " " + edge.getOrDefault("inverse", "-")
            + " " + edge.get("state");
    }

    /**
     * The edges the store holds that go out from the document {@code slug} of
     * {@code folder} of the scope {@code scopeId}, or from its section
     * {@code section} where given, read under the runtime role, each as
     * {@code target origin field state}, the field by the name of the field
     * definition the edge names and {@code -} where it names none; in the
     * order of target, origin and field.
     */
    static List<String> stored(String scopeId, String folder, String slug, String section) {
        String owner = section == null
            ? "e.document_id = (SELECT id FROM document WHERE scope_id = '" + scopeId + "' AND folder = '" + folder
                + "' AND slug = '" + slug + "')"
            : "e.section_id = (SELECT s.id FROM section s JOIN document d ON d.id = s.document_id WHERE d.scope_id = '"
                + scopeId + "' AND d.folder = '" + folder + "' AND d.slug = '" + slug + "' AND s.slug = '" + section
                + "')";
        String text = DatabaseResource.textAsRuntime(DatabaseResource.TENANT, DatabaseResource.WRITER,
            "SELECT string_agg(e.target_address || ' ' || e.origin || ' ' || coalesce(f.name, '-') || ' ' || e.state, "
                + "',' ORDER BY e.target_address, e.origin, coalesce(f.name, '-')) FROM edge e LEFT JOIN "
                + "field_definition f ON f.id = e.field_definition_id AND f.scope_id = e.scope_id WHERE "
                + "e.scope_id = '" + scopeId + "' AND " + owner);
        return text == null || text.isEmpty() ? List.of() : List.of(text.split(","));
    }

    /**
     * The identities and the times of the edges of origin {@code field} of
     * the owner {@link #stored} names, each as {@code id created_at}, in the
     * order of their identities: what a write that changes no value leaves
     * as it stands.
     */
    static List<String> identities(String scopeId, String folder, String slug, String section, String origin) {
        String owner = section == null
            ? "e.document_id = (SELECT id FROM document WHERE scope_id = '" + scopeId + "' AND folder = '" + folder
                + "' AND slug = '" + slug + "')"
            : "e.section_id = (SELECT s.id FROM section s JOIN document d ON d.id = s.document_id WHERE d.scope_id = '"
                + scopeId + "' AND d.folder = '" + folder + "' AND d.slug = '" + slug + "' AND s.slug = '" + section
                + "')";
        String text = DatabaseResource.textAsRuntime(DatabaseResource.TENANT, DatabaseResource.WRITER,
            "SELECT string_agg(e.id::text || ' ' || e.created_at::text, ',' ORDER BY e.id) FROM edge e WHERE "
                + "e.scope_id = '" + scopeId + "' AND e.origin = '" + origin + "' AND " + owner);
        return text == null || text.isEmpty() ? List.of() : List.of(text.split(","));
    }

    /** How many edges of the scope {@code scopeId} the store holds, past every policy. */
    static long edges(String scopeId) {
        return DatabaseResource.countPastPolicies("SELECT count(*) FROM documents.edge WHERE scope_id = '" + scopeId
            + "'");
    }
}
