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
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.sql.SQLException;
import java.util.List;

import static ai.kumbuka.documents.DatabaseResource.OTHER_ID;
import static ai.kumbuka.documents.DatabaseResource.OTHER_MEMBER;
import static ai.kumbuka.documents.DatabaseResource.OTHER_TENANT;
import static ai.kumbuka.documents.DatabaseResource.PRIVATE_ID;
import static ai.kumbuka.documents.DatabaseResource.TENANT;
import static ai.kumbuka.documents.DatabaseResource.VISIBLE_ID;
import static ai.kumbuka.documents.DatabaseResource.WRITER;
import static ai.kumbuka.documents.schema.SchemaRows.FOLDER;
import static ai.kumbuka.documents.schema.SchemaRows.definition;
import static ai.kumbuka.documents.schema.SchemaRows.document;
import static ai.kumbuka.documents.schema.SchemaRows.documentCarrying;
import static ai.kumbuka.documents.schema.SchemaRows.fieldValue;
import static ai.kumbuka.documents.schema.SchemaRows.folder;
import static ai.kumbuka.documents.schema.SchemaRows.id;
import static ai.kumbuka.documents.schema.SchemaRows.item;
import static ai.kumbuka.documents.schema.SchemaRows.member;
import static ai.kumbuka.documents.schema.SchemaRows.schemaVersion;
import static ai.kumbuka.documents.schema.SchemaRows.section;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The guards of the values of declared fields (V10; REA-0002 S3, S4; the data
 * model of both editions, section 4), held by the database under the runtime
 * role and its grants (C19.4, C22.3): a session of one tenant reads no value
 * and no element of another; a value and an element are laid down and
 * deleted only in a scope the bound subject sees; the runtime role updates neither, so a field
 * is written as a whole; a value belongs to a field definition that is a
 * member of the schema version its owner carries ("applicable schema"), held
 * by a trigger, not by the service alone; a document carries only a schema
 * version of its own folder and its own scope, and none in {@code default};
 * a value of a section is held to the version of its document; a value has exactly
 * one owner; and a document deleted, as the emptying of the trash deletes it,
 * takes its values and their elements with it, a section as well. Observed
 * red on every build and put back (C22.4): the row level security of both
 * relations switched off, the restrictive policies for INSERT and for DELETE
 * of each dropped, UPDATE granted on both, the composite key of the schema
 * version of a document dropped,
 * the trigger of the applicable schema dropped, the trigger of the schema
 * version of a document dropped, the check of {@code default} dropped, and the
 * check of the one owner dropped. Every statement of the runtime role runs in
 * a transaction of its own that is rolled back
 * ({@link DatabaseResource#asRuntime}); the state a check needs is laid down
 * past every policy beforehand.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
class FieldValueGuardIT {

    private static final List<String> TABLES = List.of("field_value", "field_value_item");
    private static final String APPLICABLE = "a field value belongs to a member of the schema version its owner "
        + "carries";
    private static final String OWN_FOLDER = "a document carries only a schema version of its own folder";
    private static final String SCOPE_VISIBLE = "scope_id IN (SELECT visible.scope_id FROM platform.scope_access "
        + "visible)";

    @AfterEach
    void clear() {
        SchemaRows.clear();
    }

    /** The ids of a folder with a schema version, a member, a definition outside it, a document and a value. */
    private record Seeded(String folder, String version, String member, String stranger, String document,
                          String value) {
    }

    /**
     * Lays down, past every policy, the folder {@link SchemaRows#FOLDER} of
     * {@code scope} with schema version 1 and the member {@code note}, the
     * definition {@code stranger} of the folder outside that version, a
     * document carrying the version and the value of {@code note} on it with
     * one element.
     */
    private static Seeded seeded(String tenant, String scope) {
        Seeded rows = new Seeded(id(), id(), id(), id(), id(), id());
        String note = id();
        DatabaseResource.executeInOne(folder(rows.folder(), tenant, scope, FOLDER),
            schemaVersion(rows.version(), tenant, scope, rows.folder(), 1),
            definition(note, tenant, scope, rows.folder(), "note"),
            definition(rows.stranger(), tenant, scope, rows.folder(), "stranger"),
            member(rows.member(), tenant, scope, rows.version(), note, 0));
        DatabaseResource.execute(documentCarrying(rows.document(), tenant, scope, rows.version()),
            fieldValue(rows.value(), tenant, scope, rows.document(), null, note),
            item(id(), tenant, scope, rows.value(), 0, "seeded"));
        return rows;
    }

    /** The definition of {@code note} of the folder of {@code rows}. */
    private static String note(Seeded rows) {
        return DatabaseResource.textAsRuntime(TENANT, WRITER, "SELECT field_definition_id::text FROM "
            + "schema_version_field WHERE id = '" + rows.member() + "'");
    }

    @Test
    void a_session_of_one_tenant_reads_no_value_and_no_element_of_another() {
        seeded(OTHER_TENANT, OTHER_ID);
        for (String table : TABLES) {
            String count = "SELECT count(*) FROM " + table + " WHERE tenant_id = '" + OTHER_TENANT + "' AND scope_id "
                + "= '" + OTHER_ID + "'";
            assertThat(DatabaseResource.asRuntime(OTHER_TENANT, OTHER_MEMBER, count))
                .as("the row of the other tenant in " + table + " stands, in its own session").isEqualTo(1);
            assertThat(DatabaseResource.asRuntime(TENANT, WRITER, count))
                .as("a session of the bound tenant reads no row of the other in " + table).isZero();

            DatabaseResource.asMigrator("ALTER TABLE documents." + table + " DISABLE ROW LEVEL SECURITY");
            try {
                assertThat(DatabaseResource.asRuntime(TENANT, WRITER, count))
                    .as("RED STATE: without row level security on " + table + ", a session of the bound tenant "
                        + "reads the row of the other tenant").isEqualTo(1);
            } finally {
                DatabaseResource.asMigrator("ALTER TABLE documents." + table + " ENABLE ROW LEVEL SECURITY");
            }
            assertThat(DatabaseResource.asRuntime(TENANT, WRITER, count))
                .as("the policy of " + table + " is back in force").isZero();
        }
    }

    @Test
    void a_value_and_an_element_in_a_scope_the_subject_does_not_see_are_refused() {
        Seeded hidden = seeded(TENANT, PRIVATE_ID);
        String note = DatabaseResource.textAsRuntime(TENANT, WRITER, "SELECT field_definition_id::text FROM "
            + "schema_version_field WHERE id = '" + hidden.member() + "'");
        String other = id();
        DatabaseResource.execute(documentCarrying(other, TENANT, PRIVATE_ID, hidden.version()));
        List<String> inserts = List.of(fieldValue(id(), TENANT, PRIVATE_ID, other, null, note),
            item(id(), TENANT, PRIVATE_ID, hidden.value(), 1, "private"));
        String refusal = "new row violates row-level security policy";
        for (int index = 0; index < TABLES.size(); index++) {
            String table = TABLES.get(index);
            String insert = inserts.get(index);
            String policy = table + "_scope_visible";
            assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, insert))
                .as("a row of " + table + " in the private scope of another member").hasMessageContaining(refusal);

            DatabaseResource.asMigrator("DROP POLICY " + policy + " ON documents." + table);
            try {
                assertThat(DatabaseResource.asRuntime(TENANT, WRITER, insert))
                    .as("RED STATE: without the policy " + policy + ", the database lays a row of " + table
                        + " down in a scope the subject does not see").isEqualTo(1);
            } finally {
                DatabaseResource.asMigrator("CREATE POLICY " + policy + " ON documents." + table + " AS RESTRICTIVE "
                    + "FOR INSERT WITH CHECK (" + SCOPE_VISIBLE + ")");
            }
            assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, insert))
                .as("the policy " + policy + " is back in force").hasMessageContaining(refusal);
        }
    }

    @Test
    void a_delete_reaches_no_value_and_no_element_of_a_scope_the_subject_does_not_see() {
        Seeded hidden = seeded(TENANT, PRIVATE_ID);
        Seeded seen = seeded(TENANT, VISIBLE_ID);
        for (String table : TABLES) {
            String column = "field_value".equals(table) ? "id" : "field_value_id";
            String hiddenDelete = "DELETE FROM " + table + " WHERE " + column + " = '" + hidden.value() + "'";
            String seenDelete = "DELETE FROM " + table + " WHERE " + column + " = '" + seen.value() + "'";
            String policy = table + "_scope_visible_delete";
            assertThat(DatabaseResource.asRuntime(TENANT, WRITER, hiddenDelete))
                .as("a DELETE of " + table + " in the private scope of another member deletes nothing").isZero();
            assertThat(DatabaseResource.asRuntime(TENANT, WRITER, seenDelete))
                .as("the same DELETE in the visible scope deletes the row").isEqualTo(1);

            DatabaseResource.asMigrator("DROP POLICY " + policy + " ON documents." + table);
            try {
                assertThat(DatabaseResource.asRuntime(TENANT, WRITER, hiddenDelete))
                    .as("RED STATE: without the policy " + policy + ", the runtime role deletes a row of " + table
                        + " in a scope the subject does not see").isEqualTo(1);
            } finally {
                DatabaseResource.asMigrator("CREATE POLICY " + policy + " ON documents." + table + " AS RESTRICTIVE "
                    + "FOR DELETE USING (" + SCOPE_VISIBLE + ")");
            }
            assertThat(DatabaseResource.asRuntime(TENANT, WRITER, hiddenDelete))
                .as("the policy " + policy + " is back in force").isZero();
        }
    }

    @Test
    void a_value_of_a_section_is_held_to_the_version_of_its_document_and_goes_with_the_section() {
        Seeded rows = seeded(TENANT, VISIBLE_ID);
        String section = id();
        DatabaseResource.execute(section(section, TENANT, VISIBLE_ID, rows.document(), "valued", 1));
        assertThat(DatabaseResource.asRuntime(TENANT, WRITER, fieldValue(id(), TENANT, VISIBLE_ID, null, section,
            note(rows)))).as("a member of the version of the document of the section").isEqualTo(1);
        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, fieldValue(id(), TENANT, VISIBLE_ID, null,
            section, rows.stranger()))).as("a definition outside that version").hasMessageContaining(APPLICABLE);

        String value = id();
        DatabaseResource.execute(fieldValue(value, TENANT, VISIBLE_ID, null, section, note(rows)),
            item(id(), TENANT, VISIBLE_ID, value, 0, "of the section"));
        DatabaseResource.execute("DELETE FROM documents.section WHERE id = '" + section + "'");
        assertThat(DatabaseResource.countPastPolicies("SELECT count(*) FROM documents.field_value WHERE id = '"
            + value + "'")).as("the value went with its section").isZero();
        assertThat(DatabaseResource.countPastPolicies("SELECT count(*) FROM documents.field_value_item WHERE "
            + "field_value_id = '" + value + "'")).as("and its element with it").isZero();
    }

    @Test
    void a_schema_version_of_another_scope_is_refused_by_the_composite_key_first() {
        Seeded hidden = seeded(TENANT, PRIVATE_ID);
        String crossing = documentCarrying(id(), TENANT, VISIBLE_ID, hidden.version());
        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, crossing))
            .as("a document of the visible scope carrying the version of another scope")
            .hasMessageContaining("fk_document_schema_version_scope");

        DatabaseResource.asMigrator("ALTER TABLE documents.document DROP CONSTRAINT fk_document_schema_version_scope");
        try {
            assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, crossing))
                .as("RED STATE: without the composite key the refusal falls to the trigger, the second wall")
                .hasMessageContaining(OWN_FOLDER);
        } finally {
            DatabaseResource.asMigrator("ALTER TABLE documents.document ADD CONSTRAINT fk_document_schema_version_scope "
                + "FOREIGN KEY (schema_version_id, scope_id) REFERENCES documents.schema_version (id, scope_id)");
        }
        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, crossing))
            .as("the key is back in force").hasMessageContaining("fk_document_schema_version_scope");
    }

    @Test
    void the_runtime_role_updates_no_value_and_no_element_so_a_field_is_written_as_a_whole() {
        Seeded rows = seeded(TENANT, VISIBLE_ID);
        List<String> updates = List.of("UPDATE field_value SET field_definition_id = '" + rows.stranger() + "' WHERE "
            + "id = '" + rows.value() + "'", "UPDATE field_value_item SET value = 'changed' WHERE field_value_id = '"
            + rows.value() + "'");
        for (int index = 0; index < TABLES.size(); index++) {
            String table = TABLES.get(index);
            String update = updates.get(index);
            assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, update))
                .as("an UPDATE of " + table).hasCauseInstanceOf(SQLException.class)
                .satisfies(failure -> assertThat(((SQLException) failure.getCause()).getSQLState())
                    .as("insufficient_privilege").isEqualTo("42501"));

            DatabaseResource.asMigrator("GRANT UPDATE ON documents." + table + " TO " + DatabaseResource.RUNTIME);
            try {
                assertThat(DatabaseResource.asRuntime(TENANT, WRITER, update))
                    .as("RED STATE: with UPDATE granted on " + table + ", the runtime role changes a row in place, "
                        + "which no trigger refuses").isEqualTo(1);
            } finally {
                DatabaseResource.asMigrator("REVOKE UPDATE ON documents." + table + " FROM "
                    + DatabaseResource.RUNTIME);
            }
            assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, update))
                .as("the grants are back without UPDATE on " + table).hasMessageContaining("permission denied");
        }
    }

    @Test
    void a_value_belongs_to_a_member_of_the_schema_version_its_owner_carries() {
        Seeded rows = seeded(TENANT, VISIBLE_ID);
        String elsewhere = id();
        String elsewhereVersion = id();
        String elsewhereNote = id();
        DatabaseResource.executeInOne(folder(elsewhere, TENANT, VISIBLE_ID, FOLDER + "-elsewhere"),
            schemaVersion(elsewhereVersion, TENANT, VISIBLE_ID, elsewhere, 1),
            definition(elsewhereNote, TENANT, VISIBLE_ID, elsewhere, "note"),
            member(id(), TENANT, VISIBLE_ID, elsewhereVersion, elsewhereNote, 0));
        String plain = id();
        DatabaseResource.execute(document(plain, TENANT, VISIBLE_ID));
        String outside = fieldValue(id(), TENANT, VISIBLE_ID, rows.document(), null, rows.stranger());

        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, outside))
            .as("a definition of the folder outside the version the document carries").hasMessageContaining(APPLICABLE);
        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, fieldValue(id(), TENANT, VISIBLE_ID,
            rows.document(), null, elsewhereNote))).as("a member of a version of another folder")
            .hasMessageContaining(APPLICABLE);
        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, fieldValue(id(), TENANT, VISIBLE_ID,
            plain, null, note(rows)))).as("a document without a schema version").hasMessageContaining(APPLICABLE);
        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, "UPDATE document SET schema_version_id = '"
            + elsewhereVersion + "', folder = '" + FOLDER + "-elsewhere' WHERE id = '" + rows.document() + "'"))
            .as("the document moved to another folder and its version, its value outside that version")
            .hasMessageContaining(APPLICABLE);

        DatabaseResource.asMigrator("DROP TRIGGER field_value_applicable ON documents.field_value");
        try {
            assertThat(DatabaseResource.asRuntime(TENANT, WRITER, outside))
                .as("RED STATE: without the trigger the database lays a value down on a definition outside the "
                    + "version its owner carries").isEqualTo(1);
        } finally {
            DatabaseResource.asMigrator("CREATE TRIGGER field_value_applicable AFTER INSERT ON documents.field_value "
                + "FOR EACH ROW EXECUTE FUNCTION documents.field_value_applicable()");
        }
        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, outside))
            .as("the trigger is back in force").hasMessageContaining(APPLICABLE);
    }

    @Test
    void a_document_carries_only_a_schema_version_of_its_own_folder_and_none_in_default() {
        Seeded rows = seeded(TENANT, VISIBLE_ID);
        String elsewhere = id();
        String elsewhereVersion = id();
        DatabaseResource.executeInOne(folder(elsewhere, TENANT, VISIBLE_ID, FOLDER + "-elsewhere"),
            schemaVersion(elsewhereVersion, TENANT, VISIBLE_ID, elsewhere, 1));
        String foreign = documentCarrying(id(), TENANT, VISIBLE_ID, elsewhereVersion);

        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, foreign))
            .as("a document of the folder schema-probe with a version of another folder")
            .hasMessageContaining(OWN_FOLDER);
        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, "UPDATE document SET schema_version_id = '"
            + elsewhereVersion + "' WHERE id = '" + rows.document() + "'"))
            .as("an update to a version of another folder").hasMessageContaining(OWN_FOLDER);
        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, "UPDATE document SET schema_version_id = "
            + "NULL WHERE id = '" + rows.document() + "'"))
            .as("an update that leaves the value of the document without its version").hasMessageContaining(APPLICABLE);

        DatabaseResource.asMigrator("DROP TRIGGER document_schema_version_held ON documents.document");
        try {
            assertThat(DatabaseResource.asRuntime(TENANT, WRITER, foreign))
                .as("RED STATE: without the trigger the database lays a document down carrying the version of "
                    + "another folder").isEqualTo(1);
        } finally {
            DatabaseResource.asMigrator("CREATE TRIGGER document_schema_version_held AFTER INSERT OR UPDATE OF "
                + "schema_version_id, folder, scope_id ON documents.document FOR EACH ROW EXECUTE FUNCTION "
                + "documents.document_schema_version_held()");
        }
        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, foreign))
            .as("the trigger is back in force").hasMessageContaining(OWN_FOLDER);

        String scope = DatabaseResource.scope("guard-values-default");
        String row = id();
        String version = id();
        DatabaseResource.executeInOne(folder(row, TENANT, scope, "default"), schemaVersion(version, TENANT, scope, row,
            1));
        String inDefault = "INSERT INTO document (id, tenant_id, scope_id, folder, slug, title, purpose, language, "
            + "existence, version, conflict_token, created_at, updated_at, schema_version_id) VALUES ('" + id()
            + "', '" + TENANT + "', '" + scope + "', 'default', 'schema-default', 't', 'p', 'en', 'live', 1, "
            + SchemaRows.TIME + ", " + SchemaRows.TIME + ", " + SchemaRows.TIME + ", '" + version + "')";
        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, inDefault))
            .as("a document of default with a version of a row named default")
            .hasMessageContaining("ck_document_schema_version_not_default");
        DatabaseResource.asMigrator("ALTER TABLE documents.document DROP CONSTRAINT "
            + "ck_document_schema_version_not_default");
        try {
            assertThat(DatabaseResource.asRuntime(TENANT, WRITER, inDefault))
                .as("RED STATE: without the check the database lays a document of default down with a schema "
                    + "version").isEqualTo(1);
        } finally {
            DatabaseResource.asMigrator("ALTER TABLE documents.document ADD CONSTRAINT "
                + "ck_document_schema_version_not_default CHECK (schema_version_id IS NULL OR folder <> 'default')");
            DatabaseResource.execute("DELETE FROM documents.schema_version WHERE id = '" + version + "'",
                "DELETE FROM documents.folder WHERE id = '" + row + "'");
        }
    }

    @Test
    void a_value_has_exactly_one_owner_and_goes_with_it() {
        Seeded rows = seeded(TENANT, VISIBLE_ID);
        String note = note(rows);
        String section = id();
        DatabaseResource.execute(section(section, TENANT, VISIBLE_ID, rows.document(), "owned", 1),
            "DELETE FROM documents.field_value WHERE id = '" + rows.value() + "'");
        String both = fieldValue(id(), TENANT, VISIBLE_ID, rows.document(), section, note);

        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, both)).as("a value of two owners")
            .hasMessageContaining("ck_field_value_one_owner");
        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, fieldValue(id(), TENANT, VISIBLE_ID, null,
            null, note))).as("a value of no owner").hasMessageContaining("ck_field_value_one_owner");

        DatabaseResource.asMigrator("ALTER TABLE documents.field_value DROP CONSTRAINT ck_field_value_one_owner");
        try {
            assertThat(DatabaseResource.asRuntime(TENANT, WRITER, both))
                .as("RED STATE: without the check the database lays a value down on two owners").isEqualTo(1);
        } finally {
            DatabaseResource.asMigrator("ALTER TABLE documents.field_value ADD CONSTRAINT ck_field_value_one_owner "
                + "CHECK (num_nonnulls(document_id, section_id) = 1)");
        }
        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, both)).as("the check is back in force")
            .hasMessageContaining("ck_field_value_one_owner");

        String value = id();
        DatabaseResource.execute(fieldValue(value, TENANT, VISIBLE_ID, rows.document(), null, note),
            item(id(), TENANT, VISIBLE_ID, value, 0, "of the document"));
        DatabaseResource.execute("DELETE FROM documents.document WHERE id = '" + rows.document() + "'");
        assertThat(DatabaseResource.countPastPolicies("SELECT count(*) FROM documents.field_value WHERE id = '"
            + value + "'")).as("the value went with its document").isZero();
        assertThat(DatabaseResource.countPastPolicies("SELECT count(*) FROM documents.field_value_item WHERE "
            + "field_value_id = '" + value + "'")).as("and its element with it").isZero();
    }
}
