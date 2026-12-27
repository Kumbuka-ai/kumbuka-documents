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

import java.util.List;

import static ai.kumbuka.documents.DatabaseResource.OTHER_ID;
import static ai.kumbuka.documents.DatabaseResource.OTHER_MEMBER;
import static ai.kumbuka.documents.DatabaseResource.OTHER_TENANT;
import static ai.kumbuka.documents.DatabaseResource.PRIVATE_ID;
import static ai.kumbuka.documents.DatabaseResource.TENANT;
import static ai.kumbuka.documents.DatabaseResource.VISIBLE_ID;
import static ai.kumbuka.documents.DatabaseResource.WRITER;
import static ai.kumbuka.documents.schema.SchemaRows.choice;
import static ai.kumbuka.documents.schema.SchemaRows.definition;
import static ai.kumbuka.documents.schema.SchemaRows.folder;
import static ai.kumbuka.documents.schema.SchemaRows.id;
import static ai.kumbuka.documents.schema.SchemaRows.member;
import static ai.kumbuka.documents.schema.SchemaRows.schemaVersion;
import static ai.kumbuka.documents.schema.SchemaRows.target;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The guards of the five relations of the schema versions of a folder (V9;
 * REA-0002 S2, S7, D10), held by the database under the runtime role and its
 * grants (C19.4, C22.3): a session of one tenant reads no row of another; a
 * row is laid down only in a scope the bound subject sees; the runtime role
 * deletes no row of any of them, and updates none but
 * {@code field_definition.acyclic_from_version}, only in a scope the bound
 * subject sees; and {@code acyclic_from_version}, once set, is neither
 * changed nor emptied. Observed red on every build and put back (C22.4): the
 * row level security of each of the five relations switched off, the
 * restrictive policy for INSERT of each dropped, a DELETE granted on
 * {@code schema_choice_value}, the one relation of the five whose rows no
 * other row references, the trigger dropped, and the restrictive policy for
 * UPDATE of {@code field_definition} dropped. The refusal of a DELETE on the
 * other four and of an UPDATE of the other columns is observed here without
 * a red state; {@link SchemaCatalogueGuardIT} reads the grants back, with a
 * red state for the table privileges of all five and for an UPDATE granted on
 * {@code field_definition.type} and {@code schema_version.number}. Every
 * statement of the runtime role runs in a transaction of its own that is
 * rolled back ({@link DatabaseResource#asRuntime}), so a state a check needs
 * -- a definition a membership names, a version from which acyclic holds --
 * is laid down past every policy beforehand.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
class SchemaVersionGuardIT {

    private static final List<String> TABLES = List.of("schema_version", "field_definition", "schema_version_field",
        "schema_choice_value", "schema_target_folder");

    private static final String SCOPE_VISIBLE = "scope_id IN (SELECT visible.scope_id FROM platform.scope_access "
        + "visible)";

    private static final String TRIGGER = "CREATE TRIGGER field_definition_acyclic_once BEFORE UPDATE ON "
        + "documents.field_definition FOR EACH ROW EXECUTE FUNCTION documents.field_definition_acyclic_once()";

    @AfterEach
    void clear() {
        SchemaRows.clear();
    }

    /** The ids of a folder with a schema version, a definition, a membership, a value and a target. */
    private record Seeded(String folder, String version, String definition, String member) {
    }

    /** Lays down, past every policy, a folder of {@code scope} with one row in each of the five relations. */
    private static Seeded seeded(String tenant, String scope, String selector) {
        Seeded rows = new Seeded(id(), id(), id(), id());
        DatabaseResource.execute(folder(rows.folder(), tenant, scope, selector),
            schemaVersion(rows.version(), tenant, scope, rows.folder(), 1),
            definition(rows.definition(), tenant, scope, rows.folder(), "status"),
            member(rows.member(), tenant, scope, rows.version(), rows.definition(), 0),
            choice(id(), tenant, scope, rows.member(), selector, 0),
            target(id(), tenant, scope, rows.member(), rows.folder(), 0));
        return rows;
    }

    @Test
    void a_session_of_one_tenant_reads_no_row_of_the_schema_versions_of_another() {
        seeded(OTHER_TENANT, OTHER_ID, "schema-other-tenant");

        for (String table : TABLES) {
            String count = "SELECT count(*) FROM " + table + " WHERE tenant_id = '" + OTHER_TENANT
                + "' AND scope_id = '" + OTHER_ID + "'";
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
    void a_row_of_the_schema_versions_in_a_scope_the_subject_does_not_see_is_refused() {
        Seeded hidden = seeded(TENANT, PRIVATE_ID, "schema-private");
        String second = id();
        String other = id();
        DatabaseResource.execute(folder(second, TENANT, PRIVATE_ID, "schema-private-second"),
            definition(other, TENANT, PRIVATE_ID, hidden.folder(), "other"));
        List<String> inserts = List.of(schemaVersion(id(), TENANT, PRIVATE_ID, hidden.folder(), 2),
            definition(id(), TENANT, PRIVATE_ID, hidden.folder(), "another"),
            member(id(), TENANT, PRIVATE_ID, hidden.version(), other, 1),
            choice(id(), TENANT, PRIVATE_ID, hidden.member(), "private-second", 1),
            target(id(), TENANT, PRIVATE_ID, hidden.member(), second, 1));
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
    void the_runtime_role_deletes_no_row_of_the_schema_versions() {
        seeded(TENANT, VISIBLE_ID, "schema-kept");

        for (String table : TABLES) {
            String deletion = "DELETE FROM " + table + " WHERE scope_id = '" + VISIBLE_ID + "'";
            assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, deletion))
                .as("a schema version is never removed: the runtime role holds no DELETE on " + table)
                .hasMessageContaining("permission denied");
        }
        String values = "DELETE FROM schema_choice_value WHERE scope_id = '" + VISIBLE_ID + "' AND name = '"
            + SchemaRows.MARK + "schema-kept'";
        DatabaseResource.asMigrator("GRANT DELETE ON documents.schema_choice_value TO " + DatabaseResource.RUNTIME);
        try {
            assertThat(DatabaseResource.asRuntime(TENANT, WRITER, values))
                .as("RED STATE: with a DELETE grant the runtime role deletes a value of a schema version").isEqualTo(1);
        } finally {
            DatabaseResource.asMigrator("REVOKE DELETE ON documents.schema_choice_value FROM "
                + DatabaseResource.RUNTIME);
        }
        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, values))
            .as("the grant is gone again").hasMessageContaining("permission denied");
    }

    @Test
    void the_runtime_role_updates_no_column_of_the_schema_versions_but_acyclic_from_version() {
        Seeded rows = seeded(TENANT, VISIBLE_ID, "schema-fixed");

        for (String update : List.of("UPDATE field_definition SET type = 'number' WHERE id = '" + rows.definition()
                + "'", "UPDATE field_definition SET inverse = 'parent' WHERE id = '" + rows.definition() + "'",
                "UPDATE schema_version SET number = 7 WHERE id = '" + rows.version() + "'",
                "UPDATE schema_version_field SET required = true WHERE id = '" + rows.member() + "'")) {
            assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, update))
                .as("the runtime role changes no fixed property: " + update).hasMessageContaining("permission denied");
        }
        assertThat(DatabaseResource.asRuntime(TENANT, WRITER, "UPDATE field_definition SET acyclic_from_version = 1 "
            + "WHERE id = '" + rows.definition() + "'")).as("acyclic is added once").isEqualTo(1);
    }

    @Test
    void acyclic_from_version_once_set_is_neither_changed_nor_emptied() {
        Seeded rows = seeded(TENANT, VISIBLE_ID, "schema-acyclic");
        DatabaseResource.execute(schemaVersion(id(), TENANT, VISIBLE_ID, rows.folder(), 2));
        String set = "UPDATE field_definition SET acyclic_from_version = 1 WHERE id = '" + rows.definition() + "'";
        String change = "UPDATE field_definition SET acyclic_from_version = 2 WHERE id = '" + rows.definition() + "'";
        String empty = "UPDATE field_definition SET acyclic_from_version = NULL WHERE id = '" + rows.definition() + "'";
        String read = "SELECT coalesce(acyclic_from_version, 0) FROM field_definition WHERE id = '" + rows.definition()
            + "'";

        assertThat(DatabaseResource.asRuntime(TENANT, WRITER, set)).as("the first setting, from empty").isEqualTo(1);
        DatabaseResource.execute("UPDATE documents." + set.substring("UPDATE ".length()));
        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, change))
            .as("a second version is refused").hasMessageContaining("set once and never changed");
        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, empty))
            .as("emptying is refused").hasMessageContaining("set once and never changed");
        assertThat(DatabaseResource.asRuntime(TENANT, WRITER, read)).isEqualTo(1);

        DatabaseResource.asMigrator("DROP TRIGGER field_definition_acyclic_once ON documents.field_definition");
        try {
            assertThat(DatabaseResource.asRuntime(TENANT, WRITER, empty))
                .as("RED STATE: without the trigger the runtime role empties acyclic_from_version").isEqualTo(1);
            assertThat(DatabaseResource.asRuntime(TENANT, WRITER, change))
                .as("RED STATE: and changes it to another version").isEqualTo(1);
        } finally {
            DatabaseResource.asMigrator(TRIGGER);
        }
        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, change))
            .as("the trigger holds again").hasMessageContaining("set once and never changed");
        assertThat(DatabaseResource.asRuntime(TENANT, WRITER, read)).as("the version once set stands").isEqualTo(1);
    }

    @Test
    void an_update_of_a_field_definition_of_a_scope_the_subject_does_not_see_changes_nothing() {
        Seeded hidden = seeded(TENANT, PRIVATE_ID, "schema-unseen");
        String set = "UPDATE field_definition SET acyclic_from_version = 1 WHERE id = '" + hidden.definition() + "'";

        assertThat(DatabaseResource.asRuntime(TENANT, WRITER, set))
            .as("field_definition_scope_visible_update keeps a row of a scope the writer does not see out").isZero();
        DatabaseResource.asMigrator("DROP POLICY field_definition_scope_visible_update ON documents.field_definition");
        try {
            assertThat(DatabaseResource.asRuntime(TENANT, WRITER, set))
                .as("RED STATE: without the policy the runtime role changes a definition of a scope its subject "
                    + "does not see").isEqualTo(1);
        } finally {
            DatabaseResource.asMigrator("CREATE POLICY field_definition_scope_visible_update ON "
                + "documents.field_definition AS RESTRICTIVE FOR UPDATE USING (" + SCOPE_VISIBLE + ") WITH CHECK ("
                + SCOPE_VISIBLE + ")");
        }
        assertThat(DatabaseResource.asRuntime(TENANT, WRITER, set)).as("the policy holds again").isZero();
    }
}
