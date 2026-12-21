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
import io.restassured.specification.RequestSpecification;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The rows and the calls the contract tests of former addresses make: a
 * redirect laid down as the superuser, past every policy, since no call of this
 * step writes one; a move simulated as the migrator bound to the tenant, the
 * slug of a document changed and the redirect laid down; a read on REST that
 * does not follow a 308, and the same read on MCP; and the changing calls on
 * either surface. Every helper fails loudly where a statement fails or
 * changes no row; it holds no test.
 */
final class MoveCalls {

    /**
     * One answer of a call on either surface: the status on REST, 200 for
     * every MCP answer; whether it was refused; the object answer or the
     * envelope; {@code Location} on REST where the answer carries one; the
     * whole answer as it came over the wire.
     */
    record Answer(int status, boolean refused, JsonPath body, Optional<String> location, String raw) {

        /** The reason of a refusal. */
        String reason() {
            return body.getString("reason");
        }
    }

    private MoveCalls() {
    }

    /**
     * Lays down a redirect of the scope {@code scopeId} of {@code tenant} from
     * {@code former} to {@code current}, both within the scope.
     */
    static void redirect(String tenant, String scopeId, String former, String current) {
        DatabaseResource.execute("INSERT INTO documents.redirect (id, tenant_id, scope_id, former_address, "
            + "current_address, created_at, updated_at) VALUES (gen_random_uuid(), '" + tenant + "', '" + scopeId
            + "', '" + former + "', '" + current + "', now(), now())");
        assertThat(DatabaseResource.asRuntime(tenant, DatabaseResource.WRITER, "SELECT count(*) FROM redirect WHERE "
            + "scope_id = '" + scopeId + "' AND former_address = '" + former + "' AND current_address = '" + current
            + "'")).as("the redirect from " + former + " in the scope " + scopeId).isEqualTo(1L);
    }

    /** Removes every redirect from {@code former}, in every scope and tenant, past every policy. */
    static void removeRedirects(String former) {
        DatabaseResource.execute("DELETE FROM documents.redirect WHERE former_address = '" + former + "'");
        assertThat(DatabaseResource.asRuntime(DatabaseResource.OTHER_TENANT, DatabaseResource.OTHER_MEMBER,
            "SELECT count(*) FROM redirect WHERE former_address = '" + former + "'"))
            .as("no redirect from " + former + " is left in the other tenant").isZero();
    }

    /** A redirect in the folder default of the scope every member sees, from {@code former} to {@code current}. */
    static void redirect(String former, String current) {
        redirect(DatabaseResource.TENANT, DatabaseResource.VISIBLE_ID, "default/" + former, "default/" + current);
    }

    /**
     * Moves the document {@code from} of the folder default to the slug
     * {@code to}, as the verb move will: its slug changed, and a redirect from
     * the former address to the new one.
     */
    static void move(String from, String to) {
        DatabaseResource.asMigratorInTenant("UPDATE documents.document SET slug = '" + to + "' WHERE slug = '" + from
            + "' AND folder = 'default' AND scope_id = '" + DatabaseResource.VISIBLE_ID + "'");
        SectionCalls.head(to);
        redirect(from, to);
    }

    /** The complete address of {@code path} in the folder default of the scope every member sees. */
    static String address(String path) {
        return "documents://" + SectionCalls.SCOPE + "/default/" + path;
    }

    /**
     * A read of {@code path} in the folder default with {@code include}, after
     * {@code after} where given; on REST without following a redirect.
     */
    static Answer read(Surface surface, String path, String include, Optional<String> after) {
        return readIn(surface, SectionCalls.SCOPE, path, include, after);
    }

    /** A read of {@code path} in the folder default of {@code scope}, as {@link #read} makes it. */
    static Answer readIn(Surface surface, String scope, String path, String include, Optional<String> after) {
        if (surface == Surface.REST) {
            RequestSpecification call = given().redirects().follow(false).queryParam("include", include);
            after.ifPresent(cursor -> call.queryParam("after", cursor));
            return rest(call.get("/api/" + scope + "/default/" + path));
        }
        Map<String, Object> arguments = new LinkedHashMap<>();
        arguments.put("address", "documents://" + scope + "/default/" + path);
        arguments.put("include", include);
        after.ifPresent(cursor -> arguments.put("after", cursor));
        return mcp("documents_read", arguments);
    }

    /** A write of {@code fields} on the section path {@code path}, under {@code token} where given. */
    static Answer write(Surface surface, String path, String token, Map<String, Object> fields) {
        return writeIn(surface, SectionCalls.SCOPE, path, token, fields);
    }

    /** A write as {@link #write} makes it, on the section path {@code path} in the folder default of {@code scope}. */
    static Answer writeIn(Surface surface, String scope, String path, String token, Map<String, Object> fields) {
        if (surface == Surface.REST) {
            RequestSpecification call = SectionCalls.json().redirects().follow(false)
                .body(SectionCalls.text(Map.of("fields", fields)));
            if (token != null) {
                call = call.header("If-Match", "\"" + token + "\"");
            }
            return rest(call.put("/api/" + scope + "/default/" + path));
        }
        Map<String, Object> arguments = new LinkedHashMap<>();
        arguments.put("address", "documents://" + scope + "/default/" + path);
        if (token != null) {
            arguments.put("conflict_token", token);
        }
        arguments.put("fields", fields);
        return mcp("documents_write", arguments);
    }

    /** A remove of the section path {@code path} under {@code token}. */
    static Answer remove(Surface surface, String path, String token) {
        if (surface == Surface.REST) {
            return rest(SectionCalls.json().redirects().follow(false).header("If-Match", "\"" + token + "\"")
                .post(SectionCalls.FOLDER + "/" + path + ":remove"));
        }
        return mcp("documents_remove", Map.of("address", address(path), "conflict_token", token));
    }

    /** An edit of {@code fields} on the document {@code document} under {@code token}. */
    static Answer edit(Surface surface, String document, String token, Map<String, Object> fields) {
        if (surface == Surface.REST) {
            return rest(SectionCalls.json().redirects().follow(false).header("If-Match", "\"" + token + "\"")
                .body(SectionCalls.text(Map.of("fields", fields))).patch(SectionCalls.FOLDER + "/" + document));
        }
        return mcp("documents_edit", Map.of("address", address(document), "conflict_token", token, "fields",
            fields));
    }

    /** A create of the document {@code slug} in the folder default. */
    static Answer create(Surface surface, String slug) {
        Map<String, Object> fields = Map.of("title", "The guide", "purpose", "A guide to begin with.", "language",
            "en");
        if (surface == Surface.REST) {
            return rest(SectionCalls.json().redirects().follow(false)
                .body(SectionCalls.text(Map.of("slug", slug, "fields", fields))).post(SectionCalls.FOLDER));
        }
        return mcp("documents_create", Map.of("scope", SectionCalls.SCOPE, "folder", "default", "slug", slug,
            "fields", fields));
    }

    /** That {@code answer} is the refusal {@code reason}, on REST with {@code status}. */
    static void refused(Surface surface, Answer answer, String reason, int status) {
        assertThat(answer.refused()).as(answer.raw()).isTrue();
        assertThat(answer.reason()).as(answer.raw()).isEqualTo(reason);
        if (surface == Surface.REST) {
            assertThat(answer.status()).as(answer.raw()).isEqualTo(status);
        }
    }

    /** The calls under {@code next} of an answer or of {@code data} of a refusal, each as {@code call}. */
    static List<String> next(JsonPath body, String member) {
        List<String> calls = body.getList(member + ".call");
        assertThat(calls).as("the calls under " + member + ": " + body.prettify()).isNotNull();
        return calls;
    }

    /** The answer of a call on REST, as {@link Answer} holds it. */
    static Answer rest(Response answer) {
        return new Answer(answer.statusCode(), answer.statusCode() >= 400, answer.jsonPath(),
            Optional.ofNullable(answer.header("Location")), answer.asString());
    }

    /** The answer of the tool {@code tool} with {@code arguments}, as {@link Answer} holds it; never a protocol error. */
    static Answer mcp(String tool, Map<String, Object> arguments) {
        Response answer = SectionCalls.mcp(tool, arguments);
        assertThat(answer.statusCode()).as(answer.asString()).isEqualTo(200);
        JsonPath result = answer.jsonPath();
        Map<String, Object> structured = result.getMap("result.structuredContent");
        assertThat(structured).as("the structured content of the tool result: " + answer.asString()).isNotNull();
        return new Answer(200, result.getBoolean("result.isError"), new JsonPath(SectionCalls.text(structured)),
            Optional.empty(), answer.asString());
    }
}
