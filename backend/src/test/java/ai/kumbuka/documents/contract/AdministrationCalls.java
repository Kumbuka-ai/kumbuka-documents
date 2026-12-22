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

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The calls of the administration surface the contract tests make -- restore,
 * unprotect and empty, on REST, the one surface that carries them -- in the
 * folder default of the scope every member sees, and the rows of the store
 * they compare before and after a call. Every helper fails loudly where the
 * store answers nothing or a call it needs is refused; it holds no test.
 */
final class AdministrationCalls {

    /** The path of the administration surface of the scope every member sees. */
    static final String ADMIN = "/api/" + SectionCalls.SCOPE + "/admin";

    private AdministrationCalls() {
    }

    /** A restore of the document {@code document}, under {@code token} and with {@code key} where given. */
    static MoveCalls.Answer restore(String document, String token, String key) {
        return restoreIn(SectionCalls.SCOPE, document, token, key);
    }

    /** A restore of the document {@code document} of the folder default of {@code scope}. */
    static MoveCalls.Answer restoreIn(String scope, String document, String token, String key) {
        return MoveCalls.rest(headers(token, key).post("/api/" + scope + "/admin/default/" + document + ":restore"));
    }

    /** An unprotect of the section path {@code path}, under {@code token} and with {@code key} where given. */
    static MoveCalls.Answer unprotect(String path, String token, String key) {
        return unprotectIn(SectionCalls.SCOPE, path, token, key);
    }

    /** An unprotect of the section path {@code path} of the folder default of {@code scope}. */
    static MoveCalls.Answer unprotectIn(String scope, String path, String token, String key) {
        return MoveCalls.rest(headers(token, key).post("/api/" + scope + "/admin/default/" + path + ":unprotect"));
    }

    /** An emptying of the trash of the scope every member sees, of the documents {@code documents}. */
    static MoveCalls.Answer empty(List<String> documents) {
        return emptyIn(SectionCalls.SCOPE, Map.of("addresses", documents.stream().map(MoveCalls::address).toList()));
    }

    /** An emptying of the trash of {@code scope} with {@code body} as its body. */
    static MoveCalls.Answer emptyIn(String scope, Object body) {
        return MoveCalls.rest(SectionCalls.json().redirects().follow(false).body(SectionCalls.text(body))
            .post("/api/" + scope + "/admin/trash:empty"));
    }

    /** Lays down the document {@code document}, moves it into the trash, and answers its token there. */
    static String trashed(String document) {
        String token = SectionCalls.document(document).getString("conflict_token");
        return LifecycleCalls.answered(Surface.REST, LifecycleCalls.trash(Surface.REST, document, token)).body()
            .getString("conflict_token");
    }

    /** Lays down a section and protects it, and answers its token as it then stands. */
    static String protectedSection(String document, String section) {
        String token = SectionCalls.laid(document, section, "Intro", "Body").getString("conflict_token");
        return LifecycleCalls.answered(Surface.REST, LifecycleCalls.protect(Surface.REST, document + "/" + section,
            token)).body().getString("conflict_token");
    }

    /** That {@code answer} is the refusal {@code reason} on REST, with {@code status}, naming {@code call}. */
    static void refused(MoveCalls.Answer answer, String reason, int status, String call) {
        MoveCalls.refused(Surface.REST, answer, reason, status);
        if (!"NOT_FOUND".equals(reason)) {
            assertThat(answer.body().getString("data.attempted")).as(answer.raw()).isEqualTo(call);
        }
    }

    /** The internal identity of the document {@code document} of the folder default; fails loudly where none stands. */
    static String id(String document) {
        return SectionCalls.storedRow("SELECT id::text FROM document WHERE slug = '" + document
            + "' AND folder = 'default' AND scope_id = '" + DatabaseResource.VISIBLE_ID + "'", "the document "
            + document);
    }

    /**
     * What hangs on the document of identity {@code id}, counted as the
     * runtime role reads it: the document itself, its sections, its tag
     * attachments and those of its sections, the edges out of it and its
     * sections, and the attachment references of its sections.
     */
    static String counted(String id) {
        String sections = "(SELECT s.id FROM section s WHERE s.document_id = '" + id + "')";
        return DatabaseResource.textAsRuntime(DatabaseResource.TENANT, DatabaseResource.WRITER, "SELECT "
            + "(SELECT count(*) FROM document WHERE id = '" + id + "') || '|' || "
            + "(SELECT count(*) FROM section WHERE document_id = '" + id + "') || '|' || "
            + "(SELECT count(*) FROM tag_attachment WHERE document_id = '" + id + "' OR section_id IN " + sections
            + ") || '|' || "
            + "(SELECT count(*) FROM edge WHERE document_id = '" + id + "' OR section_id IN " + sections + ") || '|' || "
            + "(SELECT count(*) FROM attachment_reference WHERE section_id IN " + sections + ")");
    }

    /** Attaches the tag {@code token} to the document {@code document}, past every policy, as no call does yet. */
    static void tagged(String document, String token) {
        DatabaseResource.execute("INSERT INTO documents.tag_attachment (id, tenant_id, scope_id, document_id, "
            + "section_id, token, created_at) SELECT gen_random_uuid(), d.tenant_id, d.scope_id, d.id, NULL, '" + token
            + "', now() FROM documents.document d WHERE d.slug = '" + document + "' AND d.folder = 'default' AND "
            + "d.scope_id = '" + DatabaseResource.VISIBLE_ID + "'",
            "INSERT INTO documents.tag_attachment (id, tenant_id, scope_id, document_id, section_id, token, "
                + "created_at) SELECT gen_random_uuid(), s.tenant_id, s.scope_id, NULL, s.id, '" + token + "', now() "
                + "FROM documents.section s JOIN documents.document d ON d.id = s.document_id WHERE d.slug = '"
                + document + "' AND d.folder = 'default' AND d.scope_id = '" + DatabaseResource.VISIBLE_ID + "'");
    }

    /**
     * Lays down, past every policy, the document {@code slug} in the trash of
     * the scope {@code scopeId} of {@code tenant}, with a protected section
     * {@code intro}, both under the token {@code token}; nothing where the
     * document stands already. For the cases whose caller may not lay them
     * down, and for the scopes no call of the caller reaches.
     */
    static void seeded(String tenant, String scopeId, String slug, String token) {
        DatabaseResource.execute("INSERT INTO documents.document (id, tenant_id, scope_id, folder, slug, title, "
            + "purpose, language, existence, trashed_by, trashed_at, version, conflict_token, created_at, updated_at) "
            + "SELECT gen_random_uuid(), '" + tenant + "', '" + scopeId + "', 'default', '" + slug + "', 't', 'p', "
            + "'en', 'trashed', '" + DatabaseResource.WRITER + "', '" + token + "', 1, '" + token + "', '" + token
            + "', '" + token + "' WHERE NOT EXISTS (SELECT 1 FROM documents.document WHERE scope_id = '" + scopeId
            + "' AND slug = '" + slug + "')");
        DatabaseResource.execute("INSERT INTO documents.section (id, tenant_id, scope_id, document_id, slug, "
            + "ordinal, title, body, language_effective, availability, protected, existence, version, "
            + "conflict_token, created_at, updated_at) SELECT gen_random_uuid(), d.tenant_id, d.scope_id, d.id, "
            + "'intro', 1, 't', 'b', 'en', 'active', true, 'live', 1, '" + token + "', '" + token + "', '" + token
            + "' FROM documents.document d WHERE d.scope_id = '" + scopeId + "' AND d.slug = '" + slug
            + "' AND NOT EXISTS (SELECT 1 FROM documents.section s WHERE s.document_id = d.id)");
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
}
