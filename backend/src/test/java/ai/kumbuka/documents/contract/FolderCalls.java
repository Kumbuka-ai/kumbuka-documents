/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.contract;

import ai.kumbuka.documents.DatabaseResource;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;

import java.util.LinkedHashMap;
import java.util.Map;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The calls of the administration surface on the folders of a scope the
 * contract tests make -- folder_create, folder_read, folder_withdraw,
 * folder_restore and folder_declare, on REST, the one surface that carries
 * them -- and the rows of
 * the store they compare. Every helper that needs a call to succeed fails
 * loudly where it is refused; it holds no test.
 */
final class FolderCalls {

    private FolderCalls() {
    }

    /** The path of the administration surface of {@code scope}. */
    static String admin(String scope) {
        return "/api/" + scope + "/admin";
    }

    /** A folder_create in {@code scope} with the members {@code selector}, {@code title} and {@code purpose}. */
    static Response create(String scope, String selector, String title, String purpose) {
        return createWith(scope, body(selector, title, purpose), null);
    }

    /** A folder_create in {@code scope} with {@code body} as its body and {@code key} where given. */
    static Response createWith(String scope, String body, String key) {
        RequestSpecification call = given().contentType("application/json").redirects().follow(false);
        if (key != null) {
            call = call.header("Idempotency-Key", key);
        }
        return call.body(body).post(admin(scope) + "/folders");
    }

    /** The body of a folder_create with the three members, each as given. */
    static String body(String selector, String title, String purpose) {
        Map<String, Object> members = new LinkedHashMap<>();
        members.put("selector", selector);
        members.put("title", title);
        members.put("purpose", purpose);
        return SectionCalls.text(members);
    }

    /** Declares the folder {@code selector} in {@code scope} and answers its conflict token. */
    static String declared(String scope, String selector) {
        Response created = create(scope, selector, "Title of " + selector, "What " + selector + " holds.");
        assertThat(created.statusCode()).as("the folder is declared: " + created.asString()).isEqualTo(201);
        return token(created);
    }

    /** Declares the folder {@code selector} in {@code scope}, withdraws it, and answers its token then. */
    static String withdrawn(String scope, String selector) {
        Response withdrawn = withdraw(scope, selector, declared(scope, selector));
        assertThat(withdrawn.statusCode()).as("the folder is withdrawn: " + withdrawn.asString()).isEqualTo(200);
        return token(withdrawn);
    }

    /** A folder_read of the folder {@code folder} of {@code scope}. */
    static Response read(String scope, String folder) {
        return given().get(admin(scope) + "/folders/" + folder);
    }

    /** A folder_withdraw of the folder {@code folder} of {@code scope}, under {@code token} where given. */
    static Response withdraw(String scope, String folder, String token) {
        return ifMatch(token).post(admin(scope) + "/" + folder + ":withdraw");
    }

    /** A folder_restore of the folder {@code folder} of {@code scope}, under {@code token} where given. */
    static Response restore(String scope, String folder, String token) {
        return ifMatch(token).post(admin(scope) + "/" + folder + ":restore");
    }

    /** A folder_declare of the folder {@code folder} of {@code scope} with {@code body}, under {@code token}. */
    static Response declare(String scope, String folder, String token, String body) {
        return ifMatch(token).body(body).post(admin(scope) + "/" + folder + ":declare");
    }

    /**
     * The body of a folder_declare: the title and the purpose of
     * {@code folder}, as {@link #declared} gives them, the new selector where
     * {@code selector} is given, and {@code fields}, a JSON object as text.
     */
    static String declaration(String folder, String selector, String fields) {
        return "{\"title\":\"Title of " + folder + "\",\"purpose\":\"What " + folder + " holds.\","
            + (selector == null ? "" : "\"selector\":\"" + selector + "\",") + "\"fields\":" + fields + "}";
    }

    /**
     * Declares {@code fields} for the folder {@code folder} of {@code scope}
     * under its token as it stands and answers the folder; fails loudly where
     * the declaration is refused.
     */
    static Response declaredWith(String scope, String folder, String fields) {
        Response declared = declare(scope, folder, token(read(scope, folder)), declaration(folder, null, fields));
        assertThat(declared.statusCode()).as("the folder is declared: " + declared.asString()).isEqualTo(200);
        return declared;
    }

    /**
     * How many rows of {@code table} -- a relation of the schema versions --
     * the folder {@code selector} of the scope {@code scopeId} holds, as the
     * runtime role reads them, bound to the bound tenant and the writer.
     */
    static long schemaRows(String scopeId, String selector, String table) {
        String folder = "(SELECT id FROM folder WHERE scope_id = '" + scopeId + "' AND selector = '" + selector + "')";
        String version = "(SELECT id FROM schema_version WHERE folder_id = " + folder + ")";
        String member = "(SELECT id FROM schema_version_field WHERE schema_version_id IN " + version + ")";
        String where = switch (table) {
            case "schema_version", "field_definition" -> "folder_id = " + folder;
            case "schema_version_field" -> "schema_version_id IN " + version;
            default -> "schema_version_field_id IN " + member;
        };
        return DatabaseResource.asRuntime(DatabaseResource.TENANT, DatabaseResource.WRITER, "SELECT count(*) FROM "
            + table + " WHERE " + where);
    }

    /** The conflict token of an answer about a folder, from its {@code ETag}; fails loudly where it has none. */
    static String token(Response answer) {
        String etag = answer.header("ETag");
        assertThat(etag).as("the answer carries an ETag: " + answer.asString()).isNotNull();
        assertThat(etag).as("a quoted entity tag").startsWith("\"").endsWith("\"");
        return etag.substring(1, etag.length() - 1);
    }

    /**
     * The row of the folder {@code selector} of the scope {@code scopeId} as
     * the runtime role reads it, bound to the bound tenant and the writer:
     * {@code withdrawn|title|purpose|created_at|updated_at|first_document_at},
     * the times as text in UTC; empty where no row stands.
     */
    static String row(String scopeId, String selector) {
        return DatabaseResource.textAsRuntime(DatabaseResource.TENANT, DatabaseResource.WRITER, "SELECT withdrawn "
            + "|| '|' || title || '|' || purpose || '|' || " + utc("created_at") + " || '|' || " + utc("updated_at")
            + " || '|' || coalesce(" + utc("first_document_at") + ", '-') FROM folder WHERE scope_id = '" + scopeId
            + "' AND selector = '" + selector + "'");
    }

    /** The time {@code first_document_at} of the folder {@code selector} of {@code scopeId}; {@code -} where empty. */
    static String firstDocumentAt(String scopeId, String selector) {
        String stored = row(scopeId, selector);
        assertThat(stored).as("the folder row stands").isNotEmpty();
        return stored.substring(stored.lastIndexOf('|') + 1);
    }

    /** How many folder rows of the selector {@code selector} the scope {@code scopeId} holds, past every policy. */
    static long rows(String scopeId, String selector) {
        return DatabaseResource.countPastPolicies("SELECT count(*) FROM documents.folder WHERE scope_id = '"
            + scopeId + "' AND selector = '" + selector + "'");
    }

    /**
     * Lays down, past every policy, the folder {@code selector} in the scope
     * {@code scopeId} of {@code tenant}, withdrawn where {@code withdrawn},
     * under the token {@code token}: for a scope whose calls refuse a
     * declaration, such as a locked one, and for a scope or a tenant no call of
     * the writer reaches.
     */
    static void seeded(String tenant, String scopeId, String selector, boolean withdrawn, String token) {
        DatabaseResource.execute("INSERT INTO documents.folder (id, tenant_id, scope_id, selector, title, purpose, "
            + "withdrawn, conflict_token, created_at, updated_at) SELECT gen_random_uuid(), '" + tenant + "', '"
            + scopeId + "', '" + selector + "', 'Seeded', 'Laid down past the calls.', " + withdrawn + ", '" + token
            + "', '" + token + "', '" + token + "' WHERE NOT EXISTS (SELECT 1 FROM documents.folder WHERE scope_id = '"
            + scopeId + "' AND selector = '" + selector + "')");
    }

    /**
     * Lays down, past every policy, schema version 1 of the folder
     * {@code selector} in the scope {@code scopeId} of {@code tenant}, with
     * the field {@code name} of type text: for a tenant no call of the writer
     * reaches.
     */
    static void seededField(String tenant, String scopeId, String selector, String name) {
        String folder = "(SELECT id FROM documents.folder WHERE scope_id = '" + scopeId + "' AND selector = '"
            + selector + "')";
        DatabaseResource.execute("INSERT INTO documents.schema_version (id, tenant_id, scope_id, folder_id, number, "
            + "meta_schema_version, created_at) SELECT gen_random_uuid(), '" + tenant + "', '" + scopeId + "', "
            + folder + ", 1, 1, now()", "INSERT INTO documents.field_definition (id, tenant_id, scope_id, folder_id, "
            + "name, type, inverse, created_in, acyclic_from_version) SELECT gen_random_uuid(), '" + tenant + "', '"
            + scopeId + "', " + folder + ", '" + name + "', 'text', NULL, 1, NULL");
    }

    /** Lays down a document {@code slug} in the folder {@code folder} of {@code scope}; fails loudly where refused. */
    static Response document(String scope, String folder, String slug) {
        Response created = documentIn(scope, folder, slug);
        assertThat(created.statusCode()).as("the document is laid down: " + created.asString()).isEqualTo(201);
        return created;
    }

    /** A create of the document {@code slug} in the folder {@code folder} of {@code scope}. */
    static Response documentIn(String scope, String folder, String slug) {
        return given().contentType("application/json").body("{\"slug\":\"" + slug + "\",\"fields\":{\"title\":"
            + "\"Title of " + slug + "\",\"purpose\":\"Explains " + slug + ".\",\"language\":\"en\"}}")
            .post("/api/" + scope + "/" + folder);
    }

    private static RequestSpecification ifMatch(String token) {
        RequestSpecification call = given().contentType("application/json");
        return token == null ? call : call.header("If-Match", "\"" + token + "\"");
    }

    private static String utc(String column) {
        return "to_char(" + column + " AT TIME ZONE 'UTC', 'YYYY-MM-DD\"T\"HH24:MI:SS.US')";
    }
}
