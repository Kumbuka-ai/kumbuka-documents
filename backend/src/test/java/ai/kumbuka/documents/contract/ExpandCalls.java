/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.contract;

import ai.kumbuka.documents.DatabaseResource;
import ai.kumbuka.documents.contract.QueryCalls.Way;
import io.restassured.path.json.JsonPath;
import io.restassured.response.Response;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The calls the tests of {@code expand} make, each in a scope of its own and
 * its folder default: a document and a section laid down through the
 * service, the edges of an object read with {@code include=refs}, a query on
 * each way in, and the expansion of a page rendered as lines of text, one per
 * object, branch and edge, so that a test compares a whole expansion with
 * one literal. Every helper fails loudly where the call is refused; it holds
 * no test.
 */
final class ExpandCalls {

    private ExpandCalls() {
    }

    /** The address of the folder default of {@code scope}, which every address of the tests begins with. */
    static String own(String scope) {
        return "documents://" + scope + "/default/";
    }

    /** Lays down the document {@code slug} in the folder default of {@code scope}. */
    static void document(String scope, String slug) {
        Response created = SectionCalls.json().body(SectionCalls.text(Map.of("slug", slug, "fields", Map.of("title",
            "Title of " + slug, "purpose", "What " + slug + " is for.", "language", "en"))))
            .post("/api/" + scope + "/default");
        assertThat(created.statusCode()).as(created.asString()).isEqualTo(201);
    }

    /** Lays down the section {@code section} of {@code document} with {@code body}; answers its conflict token. */
    static String section(String scope, String document, String section, String body) {
        Response written = SectionCalls.json().body(SectionCalls.text(Map.of("fields", Map.of("title",
            "Title of " + section, "body", body)))).put("/api/" + scope + "/default/" + document + "/" + section);
        assertThat(written.statusCode()).as(written.asString()).isEqualTo(201);
        return written.jsonPath().getString("conflict_token");
    }

    /** A page of a query of the folder default of {@code scope} on {@code way}, which the service answers. */
    static JsonPath page(Way way, String scope, Map<String, Object> arguments) {
        return QueryCalls.page(way, scope, "default", arguments);
    }

    /** The arguments of a query of {@code target} with {@code filter} and, where given, {@code expand}. */
    static Map<String, Object> arguments(String target, String filter, Optional<String> expand) {
        Map<String, Object> arguments = new LinkedHashMap<>();
        arguments.put("target", target);
        arguments.put("filter", filter);
        expand.ifPresent(text -> arguments.put("expand", text));
        return arguments;
    }

    /**
     * Every edge of the object at {@code path} in the folder default of
     * {@code scope}, {@code <document>} or {@code <document>/<section>}, as
     * {@code include=refs} answers it, walked over every page.
     */
    static List<Map<String, Object>> refs(String scope, String path) {
        List<Map<String, Object>> edges = new ArrayList<>();
        Optional<String> after = Optional.empty();
        int pages = 0;
        do {
            var call = given().queryParam("include", "refs");
            after.ifPresent(cursor -> call.queryParam("after", cursor));
            Response read = call.get("/api/" + scope + "/default/" + path);
            assertThat(read.statusCode()).as(read.asString()).isEqualTo(200);
            edges.addAll(read.jsonPath().getList("fields.edges"));
            after = Optional.ofNullable(read.jsonPath().getString("fields.next_cursor"));
            pages++;
        } while (after.isPresent() && pages < 20);
        return edges;
    }

    /**
     * The expansion of every object of {@code page} as lines: the object by
     * its address after {@code own}, each branch as {@code <relation>
     * remaining=<n>}, each edge as {@code <source> > <target> <state>}, with
     * {@code current=<address>} where it carries one and {@code = <address>}
     * where it shows an object, every address after {@code own}; each level
     * indented by four blanks more.
     */
    static List<String> tree(JsonPath page, String own) {
        List<String> lines = new ArrayList<>();
        List<Map<String, Object>> objects = page.getList("objects");
        for (Map<String, Object> object : objects) {
            lines.add(brief(object.get("address"), own));
            branches(object, own, "  ", lines);
        }
        return lines;
    }

    @SuppressWarnings("unchecked")
    private static void branches(Map<String, Object> object, String own, String indent, List<String> lines) {
        Map<String, Map<String, Object>> expanded = (Map<String, Map<String, Object>>) object.get("expanded");
        if (expanded == null) {
            return;
        }
        expanded.forEach((relation, branch) -> {
            lines.add(indent + relation + " remaining=" + branch.get("remaining"));
            for (Map<String, Object> edge : (List<Map<String, Object>>) branch.get("edges")) {
                Map<String, Object> shown = (Map<String, Object>) edge.get("object");
                lines.add(indent + "  " + brief(edge.get("source"), own) + " > " + brief(edge.get("target"), own)
                    + " " + edge.get("state") + (edge.containsKey("current") ? " current="
                    + brief(edge.get("current"), own) : "") + (shown == null ? "" : " = "
                    + brief(shown.get("address"), own)));
                if (shown != null) {
                    branches(shown, own, indent + "    ", lines);
                }
            }
        });
    }

    private static String brief(Object address, String own) {
        String text = String.valueOf(address);
        return text.startsWith(own) ? text.substring(own.length()) : text;
    }

    /** {@code map} without the member {@code member}, at every depth of maps and lists. */
    @SuppressWarnings("unchecked")
    static Object without(Object value, String member) {
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> copy = new LinkedHashMap<>();
            ((Map<String, Object>) map).forEach((key, inner) -> {
                if (!key.equals(member)) {
                    copy.put(key, without(inner, member));
                }
            });
            return copy;
        }
        if (value instanceof List<?> list) {
            return list.stream().map(inner -> without(inner, member)).toList();
        }
        return value;
    }

    /**
     * Sets, as the migrator bound to the tenant and past the verb trash, the
     * document {@code slug} of the scope {@code scopeId} into the trash.
     */
    static void trash(String scopeId, String slug) {
        DatabaseResource.asMigratorInTenant("UPDATE documents.document SET existence = 'trashed', trashed_by = '"
            + DatabaseResource.WRITER + "', trashed_at = updated_at WHERE slug = '" + slug + "' AND folder = 'default'"
            + " AND scope_id = '" + scopeId + "'");
    }
}
