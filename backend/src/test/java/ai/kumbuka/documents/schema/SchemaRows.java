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
 * folder row with the purpose {@link #FOLDER}, the target address of an edge,
 * the former and current address of a redirect and the requester of an export
 * job beginning {@link #MARK}, an attachment reference on a marked section,
 * and the writer of a machine field beginning {@link #MARK} -- and
 * {@link #clear()} removes
 * the marked rows after each test, so that the other integration tests, which
 * list the documents of the folder default and count those of the other
 * tenant, see none of them.
 */
final class SchemaRows {

    /** The folder of every document and the purpose of every folder row a schema test lays down. */
    static final String FOLDER = "schema-probe";

    /**
     * The prefix of every section slug, tag token, edge target address, redirect
     * address and export requester a schema test lays down.
     */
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

    /**
     * A document of {@link #FOLDER} carrying the schema version
     * {@code version}, as a create in a folder with a schema version lays it
     * down (V10).
     */
    static String documentCarrying(String id, String tenant, String scope, String version) {
        return "INSERT INTO documents.document (id, tenant_id, scope_id, folder, slug, title, purpose, language, "
            + "existence, version, conflict_token, created_at, updated_at, schema_version_id) VALUES ('" + id + "', '"
            + tenant + "', '" + scope + "', '" + FOLDER + "', '" + MARK + id + "', 't', 'p', 'en', 'live', 1, " + TIME
            + ", " + TIME + ", " + TIME + ", '" + version + "')";
    }

    /** The value of the definition {@code definition} on a document or a section, the other owner given as null. */
    static String fieldValue(String id, String tenant, String scope, String document, String section,
                             String definition) {
        return "INSERT INTO documents.field_value (id, tenant_id, scope_id, document_id, section_id, "
            + "field_definition_id) VALUES ('" + id + "', '" + tenant + "', '" + scope + "', " + literal(document)
            + ", " + literal(section) + ", '" + definition + "')";
    }

    /** The element {@code text} of the value {@code value} at {@code position}. */
    static String item(String id, String tenant, String scope, String value, int position, String text) {
        return "INSERT INTO documents.field_value_item (id, tenant_id, scope_id, field_value_id, position, value) "
            + "VALUES ('" + id + "', '" + tenant + "', '" + scope + "', '" + value + "', " + position + ", '" + text
            + "')";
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

    /** Schema version {@code number} of the folder {@code folder}, checked against meta-schema version 1. */
    static String schemaVersion(String id, String tenant, String scope, String folder, long number) {
        return "INSERT INTO documents.schema_version (id, tenant_id, scope_id, folder_id, number, meta_schema_version, "
            + "created_at) VALUES ('" + id + "', '" + tenant + "', '" + scope + "', '" + folder + "', " + number
            + ", 1, " + TIME + ")";
    }

    /** A field definition {@code name} of type text of the folder {@code folder}, arising with version 1. */
    static String definition(String id, String tenant, String scope, String folder, String name) {
        return "INSERT INTO documents.field_definition (id, tenant_id, scope_id, folder_id, name, type, inverse, "
            + "created_in, acyclic_from_version) VALUES ('" + id + "', '" + tenant + "', '" + scope + "', '" + folder
            + "', '" + name + "', 'text', NULL, 1, NULL)";
    }

    /** The membership of the definition {@code definition} in the version {@code version}, at {@code ordinal}. */
    static String member(String id, String tenant, String scope, String version, String definition, int ordinal) {
        return "INSERT INTO documents.schema_version_field (id, tenant_id, scope_id, schema_version_id, "
            + "field_definition_id, ordinal, required, many, description, maintained, resolution_obligation) "
            + "VALUES ('" + id + "', '" + tenant + "', '" + scope + "', '" + version + "', '" + definition
            + "', " + ordinal + ", false, false, NULL, 'caller', false)";
    }

    /** The choice value {@link #MARK} followed by {@code name} of the membership {@code member}, at {@code ordinal}. */
    static String choice(String id, String tenant, String scope, String member, String name, int ordinal) {
        return "INSERT INTO documents.schema_choice_value (id, tenant_id, scope_id, schema_version_field_id, name, "
            + "description, ordinal) VALUES ('" + id + "', '" + tenant + "', '" + scope + "', '" + member + "', '"
            + MARK + name + "', NULL, " + ordinal + ")";
    }

    /** The target folder {@code folder} of the membership {@code member}, at {@code ordinal}. */
    static String target(String id, String tenant, String scope, String member, String folder, int ordinal) {
        return "INSERT INTO documents.schema_target_folder (id, tenant_id, scope_id, schema_version_field_id, "
            + "folder_id, target_default, ordinal) VALUES ('" + id + "', '" + tenant + "', '" + scope + "', '" + member
            + "', '" + folder + "', false, " + ordinal + ")";
    }

    /** A tag attachment; an owner given as null is written as NULL. */
    static String tag(String id, String tenant, String scope, String document, String section, String token) {
        return "INSERT INTO documents.tag_attachment (id, tenant_id, scope_id, document_id, section_id, token, "
            + "created_at) VALUES ('" + id + "', '" + tenant + "', '" + scope + "', " + literal(document) + ", "
            + literal(section) + ", '" + MARK + token + "', " + TIME + ")";
    }

    /**
     * A machine field {@code name} of a document or a section, the other owner
     * given as null, with the text {@code "v"} as its value, written by
     * {@link #MARK} followed by {@code writer} at {@link #TIME}.
     */
    static String field(String id, String tenant, String scope, String document, String section, String name,
                        String writer) {
        return "INSERT INTO documents.machine_field (id, tenant_id, scope_id, document_id, section_id, name, value, "
            + "written_by, model, node, witnessed, input_version, written_at) VALUES ('" + id + "', '" + tenant
            + "', '" + scope + "', " + literal(document) + ", " + literal(section) + ", '" + name + "', '\"v\"', '"
            + MARK + writer + "', 'schema-model', NULL, false, 1, " + TIME + ")";
    }

    /**
     * An edge from a document or a section, the other source given as null, to
     * the target address {@link #MARK} followed by {@code target}; origin,
     * field definition and state are given as SQL literals.
     */
    static String edge(String id, String tenant, String scope, String document, String section, String origin,
                       String fieldDefinition, String state, String target) {
        return "INSERT INTO documents.edge (id, tenant_id, scope_id, document_id, section_id, origin, "
            + "field_definition_id, target_address, target_scope, state, created_at) VALUES ('" + id + "', '" + tenant
            + "', '" + scope + "', " + literal(document) + ", " + literal(section) + ", " + origin + ", "
            + fieldDefinition + ", '" + MARK + target + "', 'probe-documents', " + state + ", " + TIME + ")";
    }

    /** A prose edge from a document or a section, the other source given as null, stored unresolved. */
    static String edge(String id, String tenant, String scope, String document, String section, String target) {
        return edge(id, tenant, scope, document, section, "'prose'", "NULL", "'unresolved'", target);
    }

    /** A reference of a section to an object of the attachment store, kind and digest given as SQL literals. */
    static String reference(String id, String tenant, String scope, String section, String kind, String sha256) {
        return "INSERT INTO documents.attachment_reference (id, tenant_id, scope_id, section_id, kind, sha256, "
            + "created_at) VALUES ('" + id + "', '" + tenant + "', '" + scope + "', '" + section + "', " + kind + ", "
            + sha256 + ", " + TIME + ")";
    }

    /** A lower-case SHA-256 digest of 64 hexadecimal digits, distinct per {@code seed}. */
    static String digest(char seed) {
        return "'" + String.valueOf(seed).repeat(64) + "'";
    }

    /** A redirect from {@link #MARK} followed by {@code former} to {@link #MARK} followed by {@code current}. */
    static String redirect(String id, String tenant, String scope, String former, String current) {
        return "INSERT INTO documents.redirect (id, tenant_id, scope_id, former_address, current_address, created_at, "
            + "updated_at) VALUES ('" + id + "', '" + tenant + "', '" + scope + "', '" + MARK + former + "', '" + MARK
            + current + "', " + TIME + ", " + TIME + ")";
    }

    /**
     * An export job of the whole scope, requested by {@link #MARK} followed by
     * {@code requester}; state, the times started and finished, error and
     * archive digest given as SQL literals. It is created at {@link #TIME}.
     */
    static String export(String id, String tenant, String scope, String requester, String state, String startedAt,
                         String finishedAt, String error, String archiveDigest) {
        return "INSERT INTO documents.export_job (id, tenant_id, scope_id, state, selection, requested_by, "
            + "created_at, started_at, finished_at, error, archive_digest) VALUES ('" + id + "', '" + tenant + "', '"
            + scope + "', " + state + ", NULL, '" + MARK + requester + "', " + TIME + ", " + startedAt + ", "
            + finishedAt + ", " + error + ", " + archiveDigest + ")";
    }

    /** A waiting export job of the whole scope, as a start lays it down. */
    static String queued(String id, String tenant, String scope, String requester) {
        return export(id, tenant, scope, requester, "'queued'", "NULL", "NULL", "NULL", "NULL");
    }

    private static String literal(String uuid) {
        return uuid == null ? "NULL" : "'" + uuid + "'";
    }

    /** Removes every row a schema test committed, past every policy. */
    static void clear() {
        DatabaseResource.execute(
            "DELETE FROM documents.edge WHERE target_address LIKE '" + MARK + "%'",
            "DELETE FROM documents.redirect WHERE former_address LIKE '" + MARK + "%'",
            "DELETE FROM documents.export_job WHERE requested_by LIKE '" + MARK + "%'",
            "DELETE FROM documents.tag_attachment WHERE token LIKE '" + MARK + "%'",
            "DELETE FROM documents.machine_field WHERE written_by LIKE '" + MARK + "%'",
            "DELETE FROM documents.section WHERE slug LIKE '" + MARK + "%'",
            "DELETE FROM documents.document WHERE folder = '" + FOLDER + "'",
            "DELETE FROM documents.schema_choice_value WHERE name LIKE '" + MARK + "%'",
            "DELETE FROM documents.schema_target_folder WHERE schema_version_field_id IN (SELECT m.id FROM "
                + "documents.schema_version_field m JOIN documents.schema_version v ON v.id = m.schema_version_id "
                + "JOIN documents.folder f ON f.id = v.folder_id WHERE f.purpose = '" + FOLDER + "')",
            "DELETE FROM documents.schema_version_field WHERE schema_version_id IN (SELECT v.id FROM "
                + "documents.schema_version v JOIN documents.folder f ON f.id = v.folder_id WHERE f.purpose = '"
                + FOLDER + "')",
            "DELETE FROM documents.field_definition WHERE folder_id IN (SELECT id FROM documents.folder WHERE "
                + "purpose = '" + FOLDER + "')",
            "DELETE FROM documents.schema_version WHERE folder_id IN (SELECT id FROM documents.folder WHERE "
                + "purpose = '" + FOLDER + "')",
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
