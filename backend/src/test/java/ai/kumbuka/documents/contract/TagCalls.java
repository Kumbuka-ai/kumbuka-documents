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

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The calls the contract tests of the tags make, on REST and on MCP, in the
 * folder default of a scope: {@code tag_attach} and {@code tag_detach} on a
 * document or a section path, the body or the arguments as the test sends
 * them; and the rows of {@code tag_attachment} as the runtime role reads them,
 * so that a test can show that a refusal wrote nothing. It holds no test.
 */
final class TagCalls {

    /** A test value that stands for an argument the call leaves out. */
    static final Object ABSENT = new Object();

    private TagCalls() {
    }

    /** A tag attach of {@code tag} on {@code path} in the scope every member sees. */
    static MoveCalls.Answer attach(Surface surface, String path, String tag) {
        return call(surface, "tag_attach", SectionCalls.SCOPE, path, tag);
    }

    /** A tag detach of {@code tag} on {@code path} in the scope every member sees. */
    static MoveCalls.Answer detach(Surface surface, String path, String tag) {
        return call(surface, "tag_detach", SectionCalls.SCOPE, path, tag);
    }

    /**
     * The call {@code verb} -- {@code tag_attach} or {@code tag_detach} -- on
     * {@code path} in the folder default of {@code scope}, with {@code tag} as
     * the value of the argument {@code tag}: any JSON value, {@code null}, or
     * {@link #ABSENT}, which leaves the argument out.
     */
    static MoveCalls.Answer call(Surface surface, String verb, String scope, String path, Object tag) {
        Map<String, Object> sent = new LinkedHashMap<>();
        if (tag != ABSENT) {
            sent.put("tag", tag);
        }
        if (surface == Surface.REST) {
            return MoveCalls.rest(SectionCalls.json().redirects().follow(false).body(SectionCalls.text(sent))
                .post("/api/" + scope + "/default/" + path + ":" + verb));
        }
        Map<String, Object> arguments = new LinkedHashMap<>();
        arguments.put("address", "documents://" + scope + "/default/" + path);
        arguments.putAll(sent);
        return MoveCalls.mcp("documents_" + verb, arguments);
    }

    /** The call {@code verb} on MCP with {@code arguments} as they are. */
    static MoveCalls.Answer mcp(String verb, Map<String, Object> arguments) {
        return MoveCalls.mcp("documents_" + verb, arguments);
    }

    /** That {@code answer} is no refusal, on REST answered 200, and answers {@code tags} under {@code fields}. */
    static MoveCalls.Answer tagged(Surface surface, MoveCalls.Answer answer, List<String> tags) {
        LifecycleCalls.answered(surface, answer);
        assertThat(answer.body().getList("fields.tags")).as(answer.raw()).containsExactlyElementsOf(tags);
        return answer;
    }

    /**
     * Every row of {@code tag_attachment} of the bound tenant, as the runtime
     * role reads it: identity, owner, token and time, ordered by identity. A
     * refusal leaves it as it was.
     */
    static String attachments() {
        return DatabaseResource.textAsRuntime(DatabaseResource.TENANT, DatabaseResource.WRITER,
            "SELECT count(*) || ':' || coalesce(string_agg(id || '/' || coalesce(document_id::text, '-') || '/' "
                + "|| coalesce(section_id::text, '-') || '/' || token || '/' || created_at::text, ',' ORDER BY id), "
                + "'') FROM tag_attachment");
    }

    /** How many rows of {@code tag_attachment} the document {@code document} of the folder default owns itself. */
    static long onDocument(String document) {
        return SectionCalls.count("SELECT count(*) FROM tag_attachment t JOIN document d ON d.id = t.document_id "
            + "WHERE d.slug = '" + document + "' AND d.folder = 'default' AND d.scope_id = '"
            + DatabaseResource.VISIBLE_ID + "'");
    }

    /** How many rows of {@code tag_attachment} the section {@code section} of {@code document} owns. */
    static long onSection(String document, String section) {
        return SectionCalls.count("SELECT count(*) FROM tag_attachment t JOIN section s ON s.id = t.section_id "
            + "JOIN document d ON d.id = s.document_id WHERE d.slug = '" + document + "' AND d.folder = 'default' "
            + "AND d.scope_id = '" + DatabaseResource.VISIBLE_ID + "' AND s.slug = '" + section + "'");
    }

    /** How many rows the idempotency register of the bound tenant holds. */
    static long keys() {
        return SectionCalls.count("SELECT count(*) FROM idempotency_key");
    }

    /** Declares {@code tokens} in the scope every member sees. */
    static void declared(String... tokens) {
        for (String token : tokens) {
            DatabaseResource.declare(DatabaseResource.VISIBLE_ID, token, "declared");
        }
    }
}
