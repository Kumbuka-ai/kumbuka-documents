/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.schema;

import ai.kumbuka.documents.DatabaseResource;
import ai.kumbuka.documents.WithoutRealm;
import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.SQLException;

import static ai.kumbuka.documents.DatabaseResource.TENANT;
import static ai.kumbuka.documents.DatabaseResource.WRITER;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * What the catalogue of the schema documents holds, read relation by relation
 * so that a relation a later migration adds is judged on the day it ships
 * (the data model of both editions, section 4; C19.4, C20.1):
 *
 * <ul>
 *   <li>every column of a date or time type is {@code timestamptz}, an instant
 *       in UTC;</li>
 *   <li>the existence state lies in {@code document.existence} and
 *       {@code section.existence} and in no other column;</li>
 *   <li>the runtime role holds on each relation exactly the privileges the
 *       verbs and the calls of the administration surface need, in both
 *       directions: DELETE on a document for the emptying of the trash (V5)
 *       and for nothing else;</li>
 *   <li>the runtime role may update exactly the columns {@code withdrawn},
 *       {@code conflict_token}, {@code updated_at} and
 *       {@code first_document_at} of {@code folder} (V8) and its
 *       {@code selector}, {@code title} and {@code purpose} (V9), and no
 *       other; and of the five relations of the schema versions (V9) the
 *       column {@code acyclic_from_version} of {@code field_definition}
 *       alone; of the values of declared fields and their elements (V10) no
 *       column.</li>
 * </ul>
 *
 * <p>The migration history {@code flyway_schema_history} lies in the schema
 * as well; it is Flyway's table, which the service neither writes nor reads,
 * and is left out of every reading. None of the six tests begins with a
 * refusal: each first reads the catalogue as it stands.
 *
 * <p>The columns are read from {@code information_schema} as the migrator, the
 * owner of every relation, since {@code information_schema} shows a role only
 * the columns it holds a privilege on. The red state of these two readings is a
 * table planted in a transaction of the migrator and read in it before it is
 * rolled back, so that nothing of it outlives the test.
 *
 * <p>The privileges are read from {@code pg_catalog} with
 * {@code has_table_privilege} in a session of the runtime role, the table
 * privileges of every relation; {@code has_table_privilege} does not count a
 * privilege granted on columns alone, so the column grants of UPDATE on
 * {@code folder} and the relations of the schema versions are read with
 * {@code has_column_privilege}, column by column,
 * in a session of the runtime role as well. Their red state is a change of the
 * grants by the migrator, privileges granted beyond the verbs and privileges
 * withdrawn that a verb needs, UPDATE granted on the column {@code created_at}
 * of a folder, on the type of a field definition and on the number of a
 * schema version,
 * each put back in a finally and the reading observed as before again. Each guard is observed red on every build
 * (C22.4).
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
class SchemaCatalogueGuardIT {

    private static final String HISTORY = "flyway_schema_history";

    private static final String TIME_COLUMNS_NOT_UTC = "SELECT coalesce(string_agg(table_name || '.' || column_name "
        + "|| ' ' || data_type, ', ' ORDER BY table_name, column_name), '') FROM information_schema.columns "
        + "WHERE table_schema = 'documents' AND table_name <> '" + HISTORY + "' AND data_type IN ('date', "
        + "'timestamp without time zone', 'time without time zone', 'time with time zone')";

    private static final String UTC_COLUMNS = "SELECT string_agg(table_name || '.' || column_name, ', ' "
        + "ORDER BY table_name, column_name) FROM information_schema.columns WHERE table_schema = 'documents' "
        + "AND table_name <> '" + HISTORY + "' AND data_type = 'timestamp with time zone'";

    private static final String EXISTENCE_COLUMNS = "SELECT string_agg(table_name || '.' || column_name, ', ' "
        + "ORDER BY table_name, column_name) FROM information_schema.columns WHERE table_schema = 'documents' "
        + "AND table_name <> '" + HISTORY + "' AND column_name = 'existence'";

    /** Each relation of the schema with the table privileges the runtime role holds on it. */
    private static final String PRIVILEGES = "SELECT string_agg(c.relname || '=' || coalesce((SELECT string_agg(p, "
        + "' ' ORDER BY o) FROM unnest(ARRAY['SELECT', 'INSERT', 'UPDATE', 'DELETE', 'TRUNCATE', 'REFERENCES', "
        + "'TRIGGER']) WITH ORDINALITY AS privilege(p, o) WHERE has_table_privilege('" + DatabaseResource.RUNTIME
        + "', c.oid, p)), ''), '; ' ORDER BY c.relname) FROM pg_catalog.pg_class c JOIN pg_catalog.pg_namespace n "
        + "ON n.oid = c.relnamespace WHERE n.nspname = 'documents' AND c.relkind IN ('r', 'p', 'v', 'm', 'f') "
        + "AND c.relname <> '" + HISTORY + "'";

    /**
     * The privileges the verbs need, relation by relation: create, edit, trash
     * and restore on a document, and DELETE for the emptying of the trash (V1,
     * V2, V5); the idempotency
     * ledger (V1); write, the edit of the order, curate, protect and remove on a
     * section, and unprotect; the read of the folder row (V3) and its insert by
     * folder_create, never its deletion (V8) -- its update by folder_withdraw,
     * folder_restore and the create of the first document of a folder is a
     * grant on four columns, which has_table_privilege does not count and
     * {@link #the_runtime_role_updates_exactly_the_columns_of_a_folder_the_service_changes}
     * reads;
     * tag_attach and tag_detach (V3); the edges and attachment
     * references write derives anew, read and replaced, never updated; the
     * redirects move leaves, collapses and replaces; the export job started,
     * read, advanced and deleted (V4); the machine fields derive lays down,
     * writes anew and deletes, and a read with include=meta reads (V6); the
     * schema versions, field definitions, memberships, choice values and
     * target folders folder_declare lays down and folder_read reads, never
     * deleted -- the one UPDATE, of field_definition.acyclic_from_version, is
     * a column grant (V9); the values of declared fields and their elements
     * create and edit lay down and read reads, never updated, and edit
     * deletes a value where it writes a field anew or removes it, its
     * elements going with it by the cascade of their foreign key, so that the
     * runtime role deletes no element itself (V10).
     */
    private static final String GRANTED = "attachment_reference=SELECT INSERT DELETE; "
        + "document=SELECT INSERT UPDATE DELETE; edge=SELECT INSERT DELETE; "
        + "export_job=SELECT INSERT UPDATE DELETE; field_definition=SELECT INSERT; "
        + "field_value=SELECT INSERT DELETE; field_value_item=SELECT INSERT; folder=SELECT INSERT; "
        + "idempotency_key=SELECT INSERT DELETE; "
        + "machine_field=SELECT INSERT UPDATE DELETE; redirect=SELECT INSERT UPDATE DELETE; "
        + "schema_choice_value=SELECT INSERT; schema_target_folder=SELECT INSERT; schema_version=SELECT INSERT; "
        + "schema_version_field=SELECT INSERT; "
        + "section=SELECT INSERT UPDATE DELETE; tag_attachment=SELECT INSERT DELETE";

    @Test
    void every_time_column_holds_an_instant_in_utc() throws SQLException {
        assertThat(catalogue(UTC_COLUMNS))
            .as("the reading finds the time columns of the schema")
            .contains("section.valid_from", "section.valid_until", "section.conflict_token", "folder.created_at",
                "tag_attachment.created_at", "document.trashed_at", "machine_field.written_at");
        assertThat(catalogue(TIME_COLUMNS_NOT_UTC)).as("a column of a date or time type other than timestamptz")
            .isEmpty();

        assertThat(planted("CREATE TABLE documents.schema_red_time (id uuid, tenant_id uuid, stamped timestamp)",
                TIME_COLUMNS_NOT_UTC))
            .as("RED STATE: a planted column of type timestamp without time zone is found by the reading")
            .isEqualTo("schema_red_time.stamped timestamp without time zone");
        assertThat(catalogue(TIME_COLUMNS_NOT_UTC)).as("the plant is rolled back, the schema is clean again")
            .isEmpty();
    }

    @Test
    void the_existence_state_is_held_on_the_document_and_the_section_alone() throws SQLException {
        assertThat(catalogue(EXISTENCE_COLUMNS)).as("the columns that hold an existence state")
            .isEqualTo("document.existence, section.existence");

        assertThat(planted("CREATE TABLE documents.schema_red_state (id uuid, tenant_id uuid, existence text)",
                EXISTENCE_COLUMNS))
            .as("RED STATE: a planted second place of the existence state is found by the reading")
            .isEqualTo("document.existence, schema_red_state.existence, section.existence");
        assertThat(catalogue(EXISTENCE_COLUMNS)).as("the plant is rolled back, the state is held once again")
            .isEqualTo("document.existence, section.existence");
    }

    @Test
    void the_runtime_role_holds_exactly_what_the_calls_need() {
        assertThat(privileges()).as("the privileges of the runtime role, relation by relation").isEqualTo(GRANTED);

        DatabaseResource.asMigrator("GRANT DELETE ON documents.folder TO " + DatabaseResource.RUNTIME,
            "GRANT TRUNCATE ON documents.document TO " + DatabaseResource.RUNTIME,
            "GRANT UPDATE ON documents.edge TO " + DatabaseResource.RUNTIME);
        try {
            assertThat(privileges())
                .as("RED STATE: a privilege beyond the verbs, DELETE on the folder row, which no call deletes, "
                    + "TRUNCATE on a document and UPDATE on an edge, is found by the reading")
                .isEqualTo("attachment_reference=SELECT INSERT DELETE; document=SELECT INSERT UPDATE DELETE TRUNCATE; "
                    + "edge=SELECT INSERT UPDATE DELETE; export_job=SELECT INSERT UPDATE DELETE; "
                    + "field_definition=SELECT INSERT; "
                    + "field_value=SELECT INSERT DELETE; field_value_item=SELECT INSERT; "
                    + "folder=SELECT INSERT DELETE; idempotency_key=SELECT INSERT DELETE; "
                    + "machine_field=SELECT INSERT UPDATE DELETE; redirect=SELECT INSERT UPDATE DELETE; "
                    + "schema_choice_value=SELECT INSERT; schema_target_folder=SELECT INSERT; "
                    + "schema_version=SELECT INSERT; schema_version_field=SELECT INSERT; "
                    + "section=SELECT INSERT UPDATE DELETE; tag_attachment=SELECT INSERT DELETE");
        } finally {
            DatabaseResource.asMigrator("REVOKE DELETE ON documents.folder FROM " + DatabaseResource.RUNTIME,
                "REVOKE TRUNCATE ON documents.document FROM " + DatabaseResource.RUNTIME,
                "REVOKE UPDATE ON documents.edge FROM " + DatabaseResource.RUNTIME);
        }
        assertThat(privileges()).as("the grants are back as the verbs need them").isEqualTo(GRANTED);

        DatabaseResource.asMigrator("REVOKE DELETE ON documents.section FROM " + DatabaseResource.RUNTIME,
            "REVOKE DELETE ON documents.document FROM " + DatabaseResource.RUNTIME,
            "REVOKE INSERT ON documents.tag_attachment FROM " + DatabaseResource.RUNTIME,
            "REVOKE UPDATE ON documents.redirect FROM " + DatabaseResource.RUNTIME,
            "REVOKE UPDATE ON documents.machine_field FROM " + DatabaseResource.RUNTIME);
        try {
            assertThat(privileges())
                .as("RED STATE: a privilege a call needs and the role lacks, DELETE on a section for remove, DELETE "
                    + "on a document for empty, INSERT on an attachment for tag_attach and UPDATE on a redirect for "
                    + "move, and UPDATE on a machine field for derive, is found by the reading")
                .isEqualTo("attachment_reference=SELECT INSERT DELETE; document=SELECT INSERT UPDATE; "
                    + "edge=SELECT INSERT DELETE; export_job=SELECT INSERT UPDATE DELETE; "
                    + "field_definition=SELECT INSERT; "
                    + "field_value=SELECT INSERT DELETE; field_value_item=SELECT INSERT; folder=SELECT INSERT; "
                    + "idempotency_key=SELECT INSERT DELETE; machine_field=SELECT INSERT DELETE; "
                    + "redirect=SELECT INSERT DELETE; "
                    + "schema_choice_value=SELECT INSERT; schema_target_folder=SELECT INSERT; "
                    + "schema_version=SELECT INSERT; schema_version_field=SELECT INSERT; "
                    + "section=SELECT INSERT UPDATE; tag_attachment=SELECT DELETE");
        } finally {
            DatabaseResource.asMigrator("GRANT DELETE ON documents.section TO " + DatabaseResource.RUNTIME,
                "GRANT DELETE ON documents.document TO " + DatabaseResource.RUNTIME,
                "GRANT INSERT ON documents.tag_attachment TO " + DatabaseResource.RUNTIME,
                "GRANT UPDATE ON documents.redirect TO " + DatabaseResource.RUNTIME,
                "GRANT UPDATE ON documents.machine_field TO " + DatabaseResource.RUNTIME);
        }
        assertThat(privileges()).as("the grants are back as the verbs need them").isEqualTo(GRANTED);
    }

    @Test
    void the_runtime_role_updates_exactly_the_columns_of_a_folder_the_service_changes() {
        String granted = "conflict_token first_document_at purpose selector title updated_at withdrawn";
        assertThat(updatableColumns("folder")).as("the columns of folder the runtime role may update: withdrawn, "
            + "conflict_token and updated_at for folder_withdraw, folder_restore and folder_declare, "
            + "first_document_at for the create of the first document (V8), selector, title and purpose for "
            + "folder_declare (V9)").isEqualTo(granted);

        DatabaseResource.asMigrator("GRANT UPDATE (created_at) ON documents.folder TO " + DatabaseResource.RUNTIME);
        try {
            assertThat(updatableColumns("folder"))
                .as("RED STATE: an UPDATE on created_at, a column written once by the insert, is found by the reading")
                .isEqualTo("conflict_token created_at first_document_at purpose selector title updated_at withdrawn");
        } finally {
            DatabaseResource.asMigrator("REVOKE UPDATE (created_at) ON documents.folder FROM "
                + DatabaseResource.RUNTIME);
        }
        assertThat(updatableColumns("folder")).as("the column grant is back as the calls need it").isEqualTo(granted);
    }

    @Test
    void the_runtime_role_updates_of_the_schema_versions_the_one_column_acyclic_from_version() {
        for (String table : new String[] {"schema_version", "schema_version_field", "schema_choice_value",
                "schema_target_folder"}) {
            assertThat(updatableColumns(table)).as("no column of " + table + " is updated: a schema version is "
                + "never changed (V9)").isEmpty();
        }
        assertThat(updatableColumns("field_definition")).as("of a field definition, acyclic_from_version alone, "
            + "set once by folder_declare (V9)").isEqualTo("acyclic_from_version");

        DatabaseResource.asMigrator("GRANT UPDATE (type) ON documents.field_definition TO " + DatabaseResource.RUNTIME,
            "GRANT UPDATE (number) ON documents.schema_version TO " + DatabaseResource.RUNTIME);
        try {
            assertThat(updatableColumns("field_definition"))
                .as("RED STATE: an UPDATE on the type of a field definition, which a name keeps, is found")
                .isEqualTo("acyclic_from_version type");
            assertThat(updatableColumns("schema_version"))
                .as("RED STATE: an UPDATE on the number of a schema version is found").isEqualTo("number");
        } finally {
            DatabaseResource.asMigrator("REVOKE UPDATE (type) ON documents.field_definition FROM "
                + DatabaseResource.RUNTIME, "REVOKE UPDATE (number) ON documents.schema_version FROM "
                + DatabaseResource.RUNTIME);
        }
        assertThat(updatableColumns("field_definition")).as("the column grant is back")
            .isEqualTo("acyclic_from_version");
        assertThat(updatableColumns("schema_version")).as("the version is back without UPDATE").isEmpty();
    }

    @Test
    void the_runtime_role_updates_no_column_of_a_value_and_the_schema_version_of_a_document_by_its_grants() {
        for (String table : new String[] {"field_value", "field_value_item"}) {
            assertThat(updatableColumns(table)).as("no column of " + table + " is updated: a field is written as a "
                + "whole, deleted and laid down anew (V10)").isEmpty();
        }
        assertThat(updatableColumns("document")).as("the schema version of a document lies within the grants of "
            + "UPDATE on document, the table grant of V2 and the column grant of V10").contains("schema_version_id");
        assertThat(columnGrant("schema_version_id")).as("the column grant of V10 itself, which keeps the column "
            + "granted where the table grant of V2 is narrowed to columns").isTrue();
        DatabaseResource.asMigrator("REVOKE UPDATE (schema_version_id) ON documents.document FROM "
            + DatabaseResource.RUNTIME);
        try {
            assertThat(columnGrant("schema_version_id"))
                .as("RED STATE: without the column grant of V10 the reading finds none").isFalse();
        } finally {
            DatabaseResource.asMigrator("GRANT UPDATE (schema_version_id) ON documents.document TO "
                + DatabaseResource.RUNTIME);
        }
        assertThat(columnGrant("schema_version_id")).as("the column grant is back").isTrue();

        DatabaseResource.asMigrator("GRANT UPDATE (value) ON documents.field_value_item TO "
            + DatabaseResource.RUNTIME);
        try {
            assertThat(updatableColumns("field_value_item"))
                .as("RED STATE: an UPDATE on an element, which no call changes in place, is found").isEqualTo("value");
        } finally {
            DatabaseResource.asMigrator("REVOKE UPDATE (value) ON documents.field_value_item FROM "
                + DatabaseResource.RUNTIME);
        }
        assertThat(updatableColumns("field_value_item")).as("the element is back without UPDATE").isEmpty();
    }

    /**
     * The columns of {@code documents.<table>} on which the runtime role holds
     * UPDATE, read with {@code has_column_privilege} in a session of the
     * runtime role, by name.
     */
    private static String updatableColumns(String table) {
        return DatabaseResource.textAsRuntime(TENANT, WRITER, "SELECT coalesce(string_agg(a.attname, ' ' ORDER BY "
            + "a.attname), '') FROM pg_catalog.pg_attribute a WHERE a.attrelid = 'documents." + table + "'::regclass "
            + "AND a.attnum > 0 AND NOT a.attisdropped AND has_column_privilege('" + DatabaseResource.RUNTIME
            + "', a.attrelid, a.attnum, 'UPDATE')");
    }

    /**
     * Whether the column {@code column} of {@code document} carries a grant of
     * UPDATE to the runtime role of its own, in its access list, apart from
     * the table grant {@code has_column_privilege} counts as well.
     */
    private static boolean columnGrant(String column) {
        return "true".equals(DatabaseResource.textAsRuntime(TENANT, WRITER, "SELECT EXISTS (SELECT 1 FROM "
            + "pg_catalog.pg_attribute a, unnest(a.attacl) item WHERE a.attrelid = 'documents.document'::regclass "
            + "AND a.attname = '" + column + "' AND split_part(item::text, '=', 1) = '" + DatabaseResource.RUNTIME
            + "' AND split_part(split_part(item::text, '=', 2), '/', 1) LIKE '%w%')::text"));
    }

    private static String privileges() {
        return DatabaseResource.textAsRuntime(TENANT, WRITER, PRIVILEGES);
    }

    /** Answers {@code reading} as the migrator. */
    private static String catalogue(String reading) throws SQLException {
        try (Connection connection = DatabaseResource.openAsMigrator()) {
            try {
                return SchemaRows.query(connection, reading);
            } finally {
                connection.rollback();
            }
        }
    }

    /** Plants {@code plant} as the migrator, answers {@code reading} in the same transaction, and rolls back. */
    private static String planted(String plant, String reading) throws SQLException {
        try (Connection connection = DatabaseResource.openAsMigrator()) {
            try {
                return SchemaRows.query(connection, plant, reading);
            } finally {
                connection.rollback();
            }
        }
    }
}
