/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.contract;

import ai.kumbuka.documents.DatabaseResource;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.restassured.path.json.JsonPath;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;

import java.util.LinkedHashMap;
import java.util.Map;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The calls the contract tests of the sections make, on REST and on MCP, in the
 * scope every member sees and its folder default; the bodies written by
 * Jackson, so that a body with a control character or of 64 KB travels as it
 * is. It holds no test.
 */
final class SectionCalls {

    static final String SCOPE = DatabaseResource.VISIBLE;
    static final String FOLDER = "/api/" + SCOPE + "/default";

    private static final ObjectMapper JSON = new ObjectMapper();

    private SectionCalls() {
    }

    /** Lays down a document in the language {@code language} and answers the answer of its create. */
    static JsonPath document(String slug, String language) {
        Response created = json().body(text(Map.of("slug", slug, "fields", Map.of("title", "The guide", "purpose",
            "A guide to begin with.", "language", language)))).post(FOLDER);
        assertThat(created.statusCode()).as(created.asString()).isEqualTo(201);
        return created.jsonPath();
    }

    /** Lays down a document in English. */
    static JsonPath document(String slug) {
        return document(slug, "en");
    }

    /** The answer of a write on REST: {@code PUT} on the section path, the token in If-Match where given. */
    static Response write(String document, String section, String token, Map<String, Object> fields) {
        RequestSpecification call = json().body(text(Map.of("fields", fields)));
        if (token != null) {
            call = call.header("If-Match", "\"" + token + "\"");
        }
        return call.put(FOLDER + "/" + document + "/" + section);
    }

    /** Lays down a section with a title and a body, and answers the answer of the write. */
    static JsonPath laid(String document, String section, String title, String body) {
        Response written = write(document, section, null, Map.of("title", title, "body", body));
        assertThat(written.statusCode()).as(written.asString()).isEqualTo(201);
        return written.jsonPath();
    }

    /** The answer of a remove on REST: {@code POST .../{section}:remove}, the token in If-Match where given. */
    static Response remove(String document, String section, String token) {
        RequestSpecification call = json();
        if (token != null) {
            call = call.header("If-Match", "\"" + token + "\"");
        }
        return call.post(FOLDER + "/" + document + "/" + section + ":remove");
    }

    /** The answer of an edit on REST with {@code fields}, under {@code token}. */
    static Response edit(String document, String token, Map<String, Object> fields) {
        return json().header("If-Match", "\"" + token + "\"").body(text(Map.of("fields", fields)))
            .patch(FOLDER + "/" + document);
    }

    /** A read on REST with {@code include}, of a document or of a section where {@code section} is given. */
    static Response read(String document, String section, String include) {
        return given().queryParam("include", include)
            .get(FOLDER + "/" + document + (section == null ? "" : "/" + section));
    }

    /** A section read with include=meta, answered 200. */
    static JsonPath section(String document, String section) {
        Response read = read(document, section, "meta");
        assertThat(read.statusCode()).as(read.asString()).isEqualTo(200);
        return read.jsonPath();
    }

    /** A document read with include=meta, answered 200. */
    static JsonPath head(String document) {
        Response read = read(document, null, "meta");
        assertThat(read.statusCode()).as(read.asString()).isEqualTo(200);
        return read.jsonPath();
    }

    /** The address of a section, as an answer names it. */
    static String address(String document, String section) {
        return "documents://" + SCOPE + "/default/" + document + "/" + section;
    }

    /** A call of the tool {@code tool} with {@code arguments}. */
    static Response mcp(String tool, Map<String, Object> arguments) {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("name", tool);
        params.put("arguments", arguments);
        return json().body(text(Map.of("jsonrpc", "2.0", "id", 1, "method", "tools/call", "params", params)))
            .post("/mcp");
    }

    /** Version, time and token of the document {@code slug} as the store holds them. */
    static String storedDocument(String slug) {
        String stored = DatabaseResource.textAsRuntime(DatabaseResource.TENANT, DatabaseResource.WRITER,
            "SELECT version || '|' || updated_at::text || '|' || conflict_token::text FROM document WHERE slug = '"
                + slug + "' AND folder = 'default'");
        assertThat(stored).as("the document " + slug + " in the store").isNotEmpty();
        return stored;
    }

    /** Version, time, token and ordinal of the section {@code section} of the document {@code slug} as the store holds them. */
    static String storedSection(String slug, String section) {
        return DatabaseResource.textAsRuntime(DatabaseResource.TENANT, DatabaseResource.WRITER,
            "SELECT s.version || '|' || s.updated_at::text || '|' || s.conflict_token::text || '|' || s.ordinal "
                + "FROM section s JOIN document d ON d.id = s.document_id WHERE d.slug = '" + slug
                + "' AND d.folder = 'default' AND s.slug = '" + section + "'");
    }

    /**
     * The first column of the first row of {@code query} as the runtime role
     * reads it, as text; fails loudly, naming {@code what}, where the store
     * answers no row or no value.
     */
    static String storedRow(String query, String what) {
        String row = DatabaseResource.textAsRuntime(DatabaseResource.TENANT, DatabaseResource.WRITER, query);
        assertThat(row).as(what + " in the store").isNotEmpty();
        return row;
    }

    /** The count of {@code what} as the runtime role reads it. */
    static long count(String what) {
        return DatabaseResource.asRuntime(DatabaseResource.TENANT, DatabaseResource.WRITER, what);
    }

    /**
     * Sets, as the migrator bound to the tenant and past the verb trash, the
     * document {@code slug} into the trash: for the tests of the reads and the
     * refusals that need the state, and not the call that sets it.
     */
    static void trash(String slug) {
        DatabaseResource.asMigratorInTenant("UPDATE documents.document SET existence = 'trashed', trashed_by = '"
            + DatabaseResource.WRITER + "', trashed_at = updated_at WHERE slug = '" + slug + "' AND folder = 'default'");
    }

    /**
     * Sets, as the migrator bound to the tenant and past the verbs curate and
     * protect, a column of the section {@code section} of the document
     * {@code slug}: {@code availability = 'archived'} or {@code protected =
     * true}, and back, which no call of the content surface does for the
     * protection.
     */
    static void freeze(String slug, String section, String assignment) {
        DatabaseResource.asMigratorInTenant("UPDATE documents.section s SET " + assignment + " FROM "
            + "documents.document d WHERE d.id = s.document_id AND d.slug = '" + slug + "' AND d.folder = 'default' "
            + "AND s.slug = '" + section + "'");
    }

    static RequestSpecification json() {
        return given().contentType("application/json");
    }

    static String text(Object value) {
        try {
            return JSON.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("a test body cannot be written as JSON", e);
        }
    }
}
