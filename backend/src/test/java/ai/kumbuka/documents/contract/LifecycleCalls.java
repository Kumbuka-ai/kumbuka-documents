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
import io.restassured.specification.RequestSpecification;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The calls of the lifecycle the contract tests make -- curate, protect and
 * trash, on REST and on MCP, in the folder default of the scope every member
 * sees -- and the rows of the store they compare before and after a call.
 * Every helper fails loudly where the store answers nothing; it holds no test.
 */
final class LifecycleCalls {

    private LifecycleCalls() {
    }

    /**
     * A curate of the section path {@code path} with {@code fields}, under
     * {@code token} where given and with {@code key} as its idempotency key
     * where given. {@code fields} may hold {@code null}, which travels as JSON
     * {@code null}.
     */
    static MoveCalls.Answer curate(Surface surface, String path, String token, Map<String, Object> fields,
                                   String key) {
        if (surface == Surface.REST) {
            return MoveCalls.rest(headers(token, key).body(SectionCalls.text(Map.of("fields", fields)))
                .post(SectionCalls.FOLDER + "/" + path + ":curate"));
        }
        Map<String, Object> arguments = arguments(path, token, key);
        arguments.put("fields", fields);
        return MoveCalls.mcp("documents_curate", arguments);
    }

    /** A curate as {@link #curate(Surface, String, String, Map, String)} makes it, without a key. */
    static MoveCalls.Answer curate(Surface surface, String path, String token, Map<String, Object> fields) {
        return curate(surface, path, token, fields, null);
    }

    /** A protect of the section path {@code path}, under {@code token} and with {@code key} where given. */
    static MoveCalls.Answer protect(Surface surface, String path, String token, String key) {
        if (surface == Surface.REST) {
            return MoveCalls.rest(headers(token, key).post(SectionCalls.FOLDER + "/" + path + ":protect"));
        }
        return MoveCalls.mcp("documents_protect", arguments(path, token, key));
    }

    /** A protect without a key. */
    static MoveCalls.Answer protect(Surface surface, String path, String token) {
        return protect(surface, path, token, null);
    }

    /** A trash of the document {@code document}, under {@code token} and with {@code key} where given. */
    static MoveCalls.Answer trash(Surface surface, String document, String token, String key) {
        if (surface == Surface.REST) {
            return MoveCalls.rest(headers(token, key).post(SectionCalls.FOLDER + "/" + document + ":trash"));
        }
        return MoveCalls.mcp("documents_trash", arguments(document, token, key));
    }

    /** A trash without a key. */
    static MoveCalls.Answer trash(Surface surface, String document, String token) {
        return trash(surface, document, token, null);
    }

    /** That {@code answer} is no refusal, and on REST answered 200. */
    static MoveCalls.Answer answered(Surface surface, MoveCalls.Answer answer) {
        assertThat(answer.refused()).as(answer.raw()).isFalse();
        if (surface == Surface.REST) {
            assertThat(answer.status()).as(answer.raw()).isEqualTo(200);
        }
        return answer;
    }

    /**
     * The row of the section {@code section} of the document {@code document}
     * as the store holds it: availability, validity window, protection,
     * existence, version, time and token. Fails loudly where no row stands.
     */
    static String sectionRow(String document, String section) {
        String row = SectionCalls.storedRow("SELECT s.availability || '|' || coalesce(s.valid_from::text, '-') || '|' "
            + "|| coalesce(s.valid_until::text, '-') || '|' || s.protected || '|' || s.existence || '|' || s.version "
            + "|| '|' || s.updated_at::text || '|' || s.conflict_token::text FROM section s JOIN document d ON d.id = "
            + "s.document_id WHERE d.slug = '" + document + "' AND d.folder = 'default' AND s.slug = '" + section
            + "'", "the section " + document + "/" + section);
        return row;
    }

    /**
     * The row of the document {@code document} as the store holds it:
     * existence, trashed_by, trashed_at, version, time and token. Fails loudly
     * where no row stands.
     */
    static String documentRow(String document) {
        return SectionCalls.storedRow("SELECT existence || '|' || coalesce(trashed_by, '-') || '|' || "
            + "coalesce(trashed_at::text, '-') || '|' || version || '|' || updated_at::text || '|' || "
            + "conflict_token::text FROM document WHERE slug = '" + document + "' AND folder = 'default'",
            "the document " + document);
    }

    /**
     * Everything that hangs on the document {@code document} and on its
     * address, as the runtime role reads it: its sections, the edges and the
     * attachment references out of it and its sections, and the redirects of
     * the scope, each set with its count and its identities and its columns in
     * order. Fails loudly where the store answers nothing.
     */
    static String hanging(String document) {
        String owner = "(SELECT d.id FROM document d WHERE d.slug = '" + document + "' AND d.folder = 'default')";
        String sections = "(SELECT s.id FROM section s WHERE s.document_id IN " + owner + ")";
        return SectionCalls.storedRow("SELECT "
            + "(SELECT count(*) || ':' || coalesce(string_agg(s.id || '/' || s.slug || '/' || s.version || '/' "
            + "|| s.conflict_token::text || '/' || s.existence, ',' ORDER BY s.id), '') FROM section s WHERE "
            + "s.document_id IN " + owner + ") || '|' || "
            + "(SELECT count(*) || ':' || coalesce(string_agg(e.id || '/' || e.target_address || '/' || e.state, ',' "
            + "ORDER BY e.id), '') FROM edge e WHERE e.document_id IN " + owner + " OR e.section_id IN " + sections
            + ") || '|' || "
            + "(SELECT count(*) || ':' || coalesce(string_agg(r.id::text, ',' ORDER BY r.id), '') FROM "
            + "attachment_reference r WHERE r.section_id IN " + sections + ") || '|' || "
            + "(SELECT count(*) || ':' || coalesce(string_agg(x.id || '/' || x.former_address || '/' || "
            + "x.current_address, ',' ORDER BY x.id), '') FROM redirect x WHERE x.scope_id = '"
            + DatabaseResource.VISIBLE_ID + "')", "the rows that hang on " + document);
    }

    private static RequestSpecification headers(String token, String key) {
        RequestSpecification call = SectionCalls.json().redirects().follow(false);
        if (token != null) {
            call = call.header("If-Match", "\"" + token + "\"");
        }
        if (key != null) {
            call = call.header("Idempotency-Key", key);
        }
        return call;
    }

    private static Map<String, Object> arguments(String path, String token, String key) {
        Map<String, Object> arguments = new LinkedHashMap<>();
        arguments.put("address", MoveCalls.address(path));
        if (token != null) {
            arguments.put("conflict_token", token);
        }
        if (key != null) {
            arguments.put("idempotency_key", key);
        }
        return arguments;
    }
}
