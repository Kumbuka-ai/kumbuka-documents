/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.schema;

import ai.kumbuka.documents.DatabaseResource;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.UUID;

/**
 * The rows the schema tests lay down, as statements on the qualified tables of
 * the schema documents, so that the same statement runs as the superuser, which
 * seeds past every policy, and as the runtime role, which the database judges.
 *
 * <p>Every row a test commits is marked -- a document in the folder
 * {@link #FOLDER}, a section slug and a tag token beginning {@link #MARK}, a
 * folder row with the purpose {@link #FOLDER} -- and {@link #clear()} removes
 * the marked rows after each test, so that the other integration tests, which
 * list the documents of the folder default and count those of the other
 * tenant, see none of them.
 */
final class SchemaRows {

    /** The folder of every document and the purpose of every folder row a schema test lays down. */
    static final String FOLDER = "schema-probe";

    /** The prefix of every section slug and tag token a schema test lays down. */
    static final String MARK = "schema-";

    static final String TIME = "'2026-12-19T06:00:00Z'";

    private SchemaRows() {
    }

    static String id() {
        return UUID.randomUUID().toString();
    }

    static String document(String id, String tenant, String scope) {
        return "INSERT INTO documents.document (id, tenant_id, scope_id, folder, slug, title, purpose, language, "
            + "existence, version, conflict_token, created_at, updated_at) VALUES ('" + id + "', '" + tenant + "', '"
            + scope + "', '" + FOLDER + "', '" + MARK + id + "', 't', 'p', 'en', 'live', 1, " + TIME + ", " + TIME
            + ", " + TIME + ")";
    }

    static String section(String id, String tenant, String scope, String document, String slug, long ordinal) {
        return section(id, tenant, scope, document, slug, ordinal, "'active'", "'live'", "NULL", "NULL");
    }

    /** A section with the lifecycle columns given as SQL literals. */
    static String section(String id, String tenant, String scope, String document, String slug, long ordinal,
                          String availability, String existence, String validFrom, String validUntil) {
        return "INSERT INTO documents.section (id, tenant_id, scope_id, document_id, slug, ordinal, title, body, "
            + "language_effective, availability, valid_from, valid_until, protected, existence, version, "
            + "conflict_token, created_at, updated_at) VALUES ('" + id + "', '" + tenant + "', '" + scope + "', '"
            + document + "', '" + MARK + slug + "', " + ordinal + ", 't', 'b', 'en', " + availability + ", "
            + validFrom + ", " + validUntil + ", false, " + existence + ", 1, " + TIME + ", " + TIME + ", " + TIME
            + ")";
    }

    static String folder(String id, String tenant, String scope, String selector) {
        return "INSERT INTO documents.folder (id, tenant_id, scope_id, selector, title, purpose, withdrawn, "
            + "conflict_token, created_at, updated_at) VALUES ('" + id + "', '" + tenant + "', '" + scope + "', '"
            + selector + "', 't', '" + FOLDER + "', false, " + TIME + ", " + TIME + ", " + TIME + ")";
    }

    /** A tag attachment; an owner given as null is written as NULL. */
    static String tag(String id, String tenant, String scope, String document, String section, String token) {
        return "INSERT INTO documents.tag_attachment (id, tenant_id, scope_id, document_id, section_id, token, "
            + "created_at) VALUES ('" + id + "', '" + tenant + "', '" + scope + "', " + literal(document) + ", "
            + literal(section) + ", '" + MARK + token + "', " + TIME + ")";
    }

    private static String literal(String uuid) {
        return uuid == null ? "NULL" : "'" + uuid + "'";
    }

    /** Removes every row a schema test committed, past every policy. */
    static void clear() {
        DatabaseResource.execute(
            "DELETE FROM documents.tag_attachment WHERE token LIKE '" + MARK + "%'",
            "DELETE FROM documents.section WHERE slug LIKE '" + MARK + "%'",
            "DELETE FROM documents.document WHERE folder = '" + FOLDER + "'",
            "DELETE FROM documents.folder WHERE purpose = '" + FOLDER + "'");
    }

    /**
     * Runs {@code statements} on {@code connection} and answers the first column
     * of the first row of the last statement that answers rows, empty where none does.
     */
    static String query(Connection connection, String... statements) throws SQLException {
        String answer = "";
        try (Statement statement = connection.createStatement()) {
            for (String sql : statements) {
                if (statement.execute(sql)) {
                    try (ResultSet rows = statement.getResultSet()) {
                        answer = rows.next() && rows.getString(1) != null ? rows.getString(1) : "";
                    }
                }
            }
        }
        return answer;
    }
}
