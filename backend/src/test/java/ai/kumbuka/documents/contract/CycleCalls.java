/*
 * Copyright (c) 2027 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.contract;

import ai.kumbuka.documents.DatabaseResource;
import ai.kumbuka.documents.contract.OutlineCalls.Surface;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The calls the tests of the cycle check of the fields with {@code acyclic}
 * and of a ring on the read path make: the values of a document or a section
 * written through the service under the token it stands with, the field
 * definition of a field read from the store, and an edge of a field planted
 * directly in the database, under the runtime role with an INSERT on
 * {@code edge}, past the write and its check. {@link #edit} and
 * {@link #write} answer what the service answers, a refusal included; every
 * other helper fails loudly where its call is refused or plants other than
 * one row; it holds no test.
 */
final class CycleCalls {

    private CycleCalls() {
    }

    /** An edit of the values of the document {@code slug} of {@code folder} of {@code scope}, under its token now. */
    static MoveCalls.Answer edit(Surface surface, String scope, String folder, String slug, String values) {
        return ValueCalls.edit(surface, scope, folder, slug, ValueCalls.token(ValueCalls.read(surface, scope, folder,
            slug)), null, values);
    }

    /** An edit as {@link #edit} makes it, which must succeed. */
    static void edited(String scope, String folder, String slug, String values) {
        MoveCalls.Answer answer = edit(Surface.REST, scope, folder, slug, values);
        assertThat(answer.refused()).as("the values of " + slug + " are written: " + answer.raw()).isFalse();
    }

    /** A write of the values of the section {@code section} of {@code slug}, which stands, under its token now. */
    static MoveCalls.Answer write(Surface surface, String scope, String folder, String slug, String section,
                                  String values) {
        return ValueCalls.write(surface, scope, folder, slug, section, ValueCalls.token(ValueCalls.readSection(surface,
            scope, folder, slug, section)), null, values, null);
    }

    /** Lays down the section {@code section} of {@code slug} with {@code values}, a JSON text or none. */
    static void section(String scope, String folder, String slug, String section, String values) {
        ValueCalls.written(Surface.REST, scope, folder, slug, section, null, "{\"title\":\"Part\",\"body\":\"Text.\"}",
            values);
    }

    /** The identity of the field definition {@code field} of {@code folder} of the scope {@code scopeId}. */
    static String definition(String scopeId, String folder, String field) {
        String id = DatabaseResource.textAsRuntime(DatabaseResource.TENANT, DatabaseResource.WRITER, "SELECT f.id::text"
            + " FROM field_definition f JOIN folder o ON o.id = f.folder_id WHERE f.scope_id = '" + scopeId
            + "' AND o.selector = '" + folder + "' AND f.name = '" + field + "'");
        assertThat(id).as("the field definition " + field + " of " + folder).isNotEmpty();
        return id;
    }

    /**
     * Plants, under the runtime role of the bound tenant, with an INSERT on
     * {@code edge} and past the write, one edge of origin {@code field} of the
     * field definition {@code definition} from the document {@code source} of
     * {@code folder} of the scope {@code scopeId}, named {@code scope}, to the
     * complete address {@code target}, in the state {@code resolved}, and
     * commits it.
     */
    static void plant(String scopeId, String scope, String definition, String folder, String source, String target) {
        plantAll(scopeId, scope, definition, folder, List.<String[]>of(new String[] {source, target}));
    }

    /**
     * Plants each of {@code edges}, a source slug and a complete address, as
     * {@link #plant} does, in one transaction.
     */
    static void plantAll(String scopeId, String scope, String definition, String folder, List<String[]> edges) {
        try (Connection connection = DatabaseResource.openAsRuntime(DatabaseResource.TENANT, DatabaseResource.WRITER);
             Statement statement = connection.createStatement()) {
            for (String[] edge : edges) {
                int planted = statement.executeUpdate("INSERT INTO edge (id, tenant_id, scope_id, document_id, "
                    + "section_id, origin, field_definition_id, target_address, target_scope, state, created_at) "
                    + "SELECT gen_random_uuid(), d.tenant_id, d.scope_id, d.id, NULL, 'field', '" + definition + "', '"
                    + edge[1] + "', '" + scope + "', 'resolved', now() FROM document d WHERE d.scope_id = '" + scopeId
                    + "' AND d.folder = '" + folder + "' AND d.slug = '" + edge[0] + "'");
                assertThat(planted).as("the edge from " + edge[0] + " to " + edge[1] + " is planted").isEqualTo(1);
            }
            connection.commit();
        } catch (SQLException e) {
            throw new IllegalStateException("a statement of the test failed: " + e.getMessage(), e);
        }
    }
}
