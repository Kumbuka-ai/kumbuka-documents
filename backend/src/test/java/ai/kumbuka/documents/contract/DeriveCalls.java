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

import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The calls the contract tests of {@code derive} make, on REST and on MCP, in
 * the folder default of a scope: a derive on a document or a section path,
 * the body or the arguments as the test sends them; the rows of
 * {@code machine_field} as the runtime role reads them, so that a test can
 * show what a call wrote and that a refusal wrote nothing; and the seed of an
 * object in a scope no call of the writer can write in. It holds no test.
 */
final class DeriveCalls {

    /** The model every derive of the tests names where a test does not name its own. */
    static final String MODEL = "probe-model";

    private DeriveCalls() {
    }

    /**
     * The members of a derive: {@code fields}, the model {@link #MODEL} and the
     * input version {@code inputVersion}; the node left out.
     */
    static Map<String, Object> sent(Map<String, Object> fields, long inputVersion) {
        Map<String, Object> sent = new LinkedHashMap<>();
        sent.put("fields", fields);
        sent.put("model", MODEL);
        sent.put("input_version", inputVersion);
        return sent;
    }

    /** One field of {@code fields} with its value, which may be {@code null}. */
    static Map<String, Object> fields(String name, Object value) {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put(name, value);
        return fields;
    }

    /** A derive of {@code fields} under {@code inputVersion} on {@code path} in the scope every member sees. */
    static MoveCalls.Answer derive(Surface surface, String path, Map<String, Object> fields, long inputVersion) {
        return call(surface, SectionCalls.SCOPE, path, sent(fields, inputVersion));
    }

    /**
     * A derive on {@code path} in the folder default of {@code scope} with
     * {@code sent} as its members, as they are: on REST the body of
     * {@code POST .../{path}:derive}, on MCP the arguments beside the address.
     */
    static MoveCalls.Answer call(Surface surface, String scope, String path, Map<String, Object> sent) {
        if (surface == Surface.REST) {
            return MoveCalls.rest(SectionCalls.json().redirects().follow(false).body(SectionCalls.text(sent))
                .post("/api/" + scope + "/default/" + path + ":derive"));
        }
        Map<String, Object> arguments = new LinkedHashMap<>();
        arguments.put("address", "documents://" + scope + "/default/" + path);
        arguments.putAll(sent);
        return MoveCalls.mcp("documents_derive", arguments);
    }

    /** The tool {@code documents_derive} with {@code arguments} as they are. */
    static MoveCalls.Answer mcp(Map<String, Object> arguments) {
        return MoveCalls.mcp("documents_derive", arguments);
    }

    /** That {@code answer} is no refusal, on REST answered 200; its body. */
    static JsonPath derived(Surface surface, MoveCalls.Answer answer) {
        LifecycleCalls.answered(surface, answer);
        return answer.body();
    }

    /**
     * Every row of {@code machine_field} of the bound tenant, as the runtime
     * role reads it: identity, owner, name, value, provenance and time,
     * ordered by identity. A refusal and a derive that changes nothing leave
     * it as it was.
     */
    static String rows() {
        return DatabaseResource.textAsRuntime(DatabaseResource.TENANT, DatabaseResource.WRITER,
            "SELECT count(*) || ':' || coalesce(string_agg(id || '/' || coalesce(document_id::text, '-') || '/' "
                + "|| coalesce(section_id::text, '-') || '/' || name || '/' || value::text || '/' || written_by || '/' "
                + "|| model || '/' || coalesce(node, '-') || '/' || witnessed || '/' || input_version || '/' "
                + "|| written_at::text, ',' ORDER BY id), '') FROM machine_field");
    }

    /** The rows of {@code machine_field} the document {@code document} of the folder default owns itself. */
    static String onDocument(String document) {
        return DatabaseResource.textAsRuntime(DatabaseResource.TENANT, DatabaseResource.WRITER,
            "SELECT count(*) || ':' || coalesce(string_agg(f.name || '/' || f.value::text || '/' || f.model || '/' "
                + "|| f.input_version || '/' || f.written_at::text, ',' ORDER BY f.name), '') FROM machine_field f "
                + "JOIN document d ON d.id = f.document_id WHERE d.slug = '" + document + "' AND d.folder = 'default' "
                + "AND d.scope_id = '" + DatabaseResource.VISIBLE_ID + "'");
    }

    /** The rows of {@code machine_field} the section {@code section} of {@code document} owns. */
    static String onSection(String document, String section) {
        return DatabaseResource.textAsRuntime(DatabaseResource.TENANT, DatabaseResource.WRITER,
            "SELECT count(*) || ':' || coalesce(string_agg(f.name || '/' || f.value::text || '/' || f.model || '/' "
                + "|| f.input_version || '/' || f.written_at::text, ',' ORDER BY f.name), '') FROM machine_field f "
                + "JOIN section s ON s.id = f.section_id JOIN document d ON d.id = s.document_id WHERE d.slug = '"
                + document + "' AND d.folder = 'default' AND d.scope_id = '" + DatabaseResource.VISIBLE_ID
                + "' AND s.slug = '" + section + "'");
    }

    /**
     * A document {@code slug} with the section {@code intro}, both at version
     * 1, in the scope {@code scopeId} of the bound tenant, laid down once,
     * past every policy: the object of a derive in a scope no call of the
     * writer can write in.
     */
    static void seed(String scopeId, String slug) {
        String time = "'2026-12-22T06:00:00Z'";
        DatabaseResource.execute("INSERT INTO documents.document (id, tenant_id, scope_id, folder, slug, title, "
            + "purpose, language, existence, version, conflict_token, created_at, updated_at) SELECT "
            + "gen_random_uuid(), '" + DatabaseResource.TENANT + "', '" + scopeId + "', 'default', '" + slug
            + "', 't', 'p', 'en', 'live', 1, " + time + ", " + time + ", " + time + " WHERE NOT EXISTS (SELECT 1 FROM "
            + "documents.document WHERE scope_id = '" + scopeId + "' AND slug = '" + slug + "')");
        DatabaseResource.execute("INSERT INTO documents.section (id, tenant_id, scope_id, document_id, slug, "
            + "ordinal, title, body, language_effective, availability, protected, existence, version, "
            + "conflict_token, created_at, updated_at) SELECT gen_random_uuid(), d.tenant_id, d.scope_id, d.id, "
            + "'intro', 1, 't', 'b', 'en', 'active', false, 'live', 1, " + time + ", " + time + ", " + time
            + " FROM documents.document d WHERE d.scope_id = '" + scopeId + "' AND d.slug = '" + slug + "' AND NOT "
            + "EXISTS (SELECT 1 FROM documents.section s WHERE s.document_id = d.id AND s.slug = 'intro')");
    }

    /** That the answer {@code body} carries no member {@code derived} under its fields. */
    static void underived(JsonPath body) {
        assertThat(body.getMap("fields")).as(body.prettify()).doesNotContainKey("derived");
    }
}
