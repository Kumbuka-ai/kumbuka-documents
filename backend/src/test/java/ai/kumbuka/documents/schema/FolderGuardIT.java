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

import static ai.kumbuka.documents.DatabaseResource.OTHER_ID;
import static ai.kumbuka.documents.DatabaseResource.OTHER_TENANT;
import static ai.kumbuka.documents.DatabaseResource.PRIVATE_ID;
import static ai.kumbuka.documents.DatabaseResource.TENANT;
import static ai.kumbuka.documents.DatabaseResource.VISIBLE_ID;
import static ai.kumbuka.documents.DatabaseResource.WRITER;
import static ai.kumbuka.documents.schema.SchemaRows.folder;
import static ai.kumbuka.documents.schema.SchemaRows.id;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The invariants of the folder row that the database holds (V3, V8; the data
 * model of both editions, section 3; REA-0001 S4, D8; REA-0002 S1): one row
 * per selector and scope, none for the reserved selectors admin and trash,
 * while default stays admissible as a row; no row is ever deleted by the
 * runtime role, which holds no DELETE on the table; a row is laid down only in
 * a scope the bound tenant and subject see, an UPDATE reaches and leaves a row
 * only in such a scope and changes nothing without a bound subject, and no
 * session of one tenant reads or changes a row of another.
 *
 * <p>The runtime role holds SELECT and INSERT on the table and UPDATE on the
 * columns withdrawn, conflict_token, updated_at and first_document_at (V8) and
 * selector, title and purpose (V9), so each check is judged as folder_create,
 * folder_withdraw, folder_restore and folder_declare meet it, under the
 * runtime role and its grants; the red states change the
 * schema or the grants as the migrator for one assertion and put them back.
 * {@link SchemaCatalogueGuardIT} reads the grants back. Each guard is observed
 * red on every build and put back (C22.4).
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
class FolderGuardIT {

    private static final String TABLE = "documents.folder";

    /** The restrictive policy for UPDATE of V8, as the red states put it back. */
    private static final String UPDATE_POLICY = "CREATE POLICY folder_scope_visible_update ON " + TABLE
        + " AS RESTRICTIVE FOR UPDATE USING (scope_id IN (SELECT visible.scope_id FROM platform.scope_access "
        + "visible)) WITH CHECK (scope_id IN (SELECT visible.scope_id FROM platform.scope_access visible))";

    private static final String DROP_UPDATE_POLICY = "DROP POLICY folder_scope_visible_update ON " + TABLE;

    @AfterEach
    void clear() {
        SchemaRows.clear();
    }

    @Test
    void a_second_row_for_a_selector_in_a_scope_is_refused() {
        DatabaseResource.execute(folder(id(), TENANT, VISIBLE_ID, "schema-taken"));
        String second = folder(id(), TENANT, VISIBLE_ID, "schema-taken");

        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, second))
            .as("a second row for the selector taken").hasMessageContaining("uq_folder_selector");
        assertThat(DatabaseResource.asRuntime(TENANT, WRITER, folder(id(), TENANT, VISIBLE_ID, "schema-free")))
            .as("a row for another selector of the scope").isEqualTo(1);

        DatabaseResource.asMigrator("ALTER TABLE " + TABLE + " DROP CONSTRAINT uq_folder_selector");
        try {
            assertThat(DatabaseResource.asRuntime(TENANT, WRITER, second))
                .as("RED STATE: without uq_folder_selector, a scope holds two rows for one selector")
                .isEqualTo(1);
        } finally {
            DatabaseResource.asMigrator("ALTER TABLE " + TABLE + " ADD CONSTRAINT uq_folder_selector "
                + "UNIQUE (tenant_id, scope_id, selector)");
        }
        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, second))
            .as("the selector is unique again").hasMessageContaining("uq_folder_selector");
    }

    @Test
    void the_reserved_selectors_take_no_row() {
        String admin = folder(id(), TENANT, VISIBLE_ID, "admin");
        String trash = folder(id(), TENANT, VISIBLE_ID, "trash");

        assertThat(DatabaseResource.asRuntime(TENANT, WRITER, folder(id(), TENANT, VISIBLE_ID, "default")))
            .as("default, a constant of the service, stays admissible as a row").isEqualTo(1);
        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, admin))
            .as("the reserved selector admin").hasMessageContaining("ck_folder_selector_reserved");
        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, trash))
            .as("the reserved selector trash").hasMessageContaining("ck_folder_selector_reserved");

        DatabaseResource.asMigrator("ALTER TABLE " + TABLE + " DROP CONSTRAINT ck_folder_selector_reserved");
        try {
            assertThat(DatabaseResource.asRuntime(TENANT, WRITER, admin))
                .as("RED STATE: without ck_folder_selector_reserved, admin takes a folder row").isEqualTo(1);
            assertThat(DatabaseResource.asRuntime(TENANT, WRITER, trash))
                .as("RED STATE: without ck_folder_selector_reserved, trash takes a folder row").isEqualTo(1);
        } finally {
            DatabaseResource.asMigrator("ALTER TABLE " + TABLE + " ADD CONSTRAINT ck_folder_selector_reserved "
                + "CHECK (selector NOT IN ('admin', 'trash'))");
        }
        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, admin))
            .as("admin is reserved again").hasMessageContaining("ck_folder_selector_reserved");
        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, trash))
            .as("trash is reserved again").hasMessageContaining("ck_folder_selector_reserved");
    }

    @Test
    void the_runtime_role_deletes_no_folder_row() {
        DatabaseResource.execute(folder(id(), TENANT, VISIBLE_ID, "schema-kept"));
        String deletion = "DELETE FROM folder WHERE scope_id = '" + VISIBLE_ID + "' AND selector = 'schema-kept'";

        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, deletion))
            .as("a folder is never deleted: the runtime role holds no DELETE on the table (V8)")
            .hasMessageContaining("permission denied");

        DatabaseResource.asMigrator("GRANT DELETE ON " + TABLE + " TO " + DatabaseResource.RUNTIME);
        try {
            assertThat(DatabaseResource.asRuntime(TENANT, WRITER, deletion))
                .as("RED STATE: with a DELETE grant the runtime role deletes the row of a folder").isEqualTo(1);
        } finally {
            DatabaseResource.asMigrator("REVOKE DELETE ON " + TABLE + " FROM " + DatabaseResource.RUNTIME);
        }
        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, deletion))
            .as("the grant is gone again").hasMessageContaining("permission denied");
        assertThat(DatabaseResource.countPastPolicies("SELECT count(*) FROM " + TABLE + " WHERE scope_id = '"
            + VISIBLE_ID + "' AND selector = 'schema-kept'")).as("the row stands").isEqualTo(1);
    }

    @Test
    void a_row_is_laid_down_only_in_a_scope_the_subject_sees_and_no_tenant_reaches_a_row_of_another() {
        String hidden = folder(id(), TENANT, PRIVATE_ID, "schema-hidden");
        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, hidden))
            .as("the writer does not see the private scope: folder_scope_visible refuses the row")
            .hasMessageContaining("row-level security");

        DatabaseResource.asMigrator("DROP POLICY folder_scope_visible ON " + TABLE);
        try {
            assertThat(DatabaseResource.asRuntime(TENANT, WRITER, hidden))
                .as("RED STATE: without folder_scope_visible the runtime role lays a row down in a scope its "
                    + "subject does not see").isEqualTo(1);
        } finally {
            DatabaseResource.asMigrator("CREATE POLICY folder_scope_visible ON " + TABLE + " AS RESTRICTIVE FOR "
                + "INSERT WITH CHECK (scope_id IN (SELECT visible.scope_id FROM platform.scope_access visible))");
        }
        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, hidden))
            .as("the policy holds again").hasMessageContaining("row-level security");

        String other = id();
        DatabaseResource.execute(folder(other, OTHER_TENANT, OTHER_ID, "schema-foreign"));
        String read = "SELECT count(*) FROM folder WHERE id = '" + other + "'";
        String change = "UPDATE folder SET withdrawn = true WHERE id = '" + other + "'";
        assertThat(DatabaseResource.asRuntime(TENANT, WRITER, read))
            .as("a session of the bound tenant reads no row of the other").isZero();
        assertThat(DatabaseResource.asRuntime(TENANT, WRITER, change))
            .as("nor changes one").isZero();

        DatabaseResource.asMigrator("ALTER TABLE " + TABLE + " DISABLE ROW LEVEL SECURITY");
        try {
            assertThat(DatabaseResource.asRuntime(TENANT, WRITER, read))
                .as("RED STATE: without row level security on folder, a session of the bound tenant reads the row "
                    + "of the other tenant").isEqualTo(1);
            assertThat(DatabaseResource.asRuntime(TENANT, WRITER, change))
                .as("RED STATE: and changes it").isEqualTo(1);
        } finally {
            DatabaseResource.asMigrator("ALTER TABLE " + TABLE + " ENABLE ROW LEVEL SECURITY");
        }
        assertThat(DatabaseResource.asRuntime(TENANT, WRITER, read)).as("the separation holds again").isZero();
        assertThat(DatabaseResource.countPastPolicies("SELECT count(*) FROM " + TABLE + " WHERE id = '" + other
            + "' AND NOT withdrawn")).as("the row of the other tenant is unchanged").isEqualTo(1);
    }

    @Test
    void an_update_of_a_row_of_a_scope_the_subject_does_not_see_changes_nothing() {
        String hidden = id();
        DatabaseResource.execute(folder(hidden, TENANT, PRIVATE_ID, "schema-unseen"));
        String change = "UPDATE folder SET withdrawn = true WHERE id = '" + hidden + "'";

        assertThat(DatabaseResource.asRuntime(TENANT, WRITER, change))
            .as("folder_scope_visible_update keeps the row of a scope the writer does not see out of an UPDATE")
            .isZero();
        DatabaseResource.asMigrator(DROP_UPDATE_POLICY);
        try {
            assertThat(DatabaseResource.asRuntime(TENANT, WRITER, change))
                .as("RED STATE: without folder_scope_visible_update the runtime role changes the row of a scope "
                    + "its subject does not see").isEqualTo(1);
        } finally {
            DatabaseResource.asMigrator(UPDATE_POLICY);
        }
        assertThat(DatabaseResource.asRuntime(TENANT, WRITER, change)).as("the policy holds again").isZero();
        assertThat(DatabaseResource.countPastPolicies("SELECT count(*) FROM " + TABLE + " WHERE id = '" + hidden
            + "' AND NOT withdrawn")).as("the row is unchanged").isEqualTo(1);
    }

    @Test
    void an_update_that_moves_a_row_into_a_scope_the_subject_does_not_see_is_refused() {
        String seen = id();
        DatabaseResource.execute(folder(seen, TENANT, VISIBLE_ID, "schema-moved"));
        String move = "UPDATE folder SET scope_id = '" + PRIVATE_ID + "' WHERE id = '" + seen + "'";

        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, move))
            .as("the runtime role holds no UPDATE on scope_id (V8)").hasMessageContaining("permission denied");
        DatabaseResource.asMigrator("GRANT UPDATE (scope_id) ON " + TABLE + " TO " + DatabaseResource.RUNTIME);
        try {
            assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, move))
                .as("with that column granted for the test, the WITH CHECK of folder_scope_visible_update refuses "
                    + "the row in a scope the writer does not see").hasMessageContaining("row-level security");
            DatabaseResource.asMigrator(DROP_UPDATE_POLICY);
            try {
                assertThat(DatabaseResource.asRuntime(TENANT, WRITER, move))
                    .as("RED STATE: without folder_scope_visible_update the row moves into a scope the writer does "
                        + "not see").isEqualTo(1);
            } finally {
                DatabaseResource.asMigrator(UPDATE_POLICY);
            }
            assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, move))
                .as("the policy holds again").hasMessageContaining("row-level security");
        } finally {
            DatabaseResource.asMigrator("REVOKE UPDATE (scope_id) ON " + TABLE + " FROM " + DatabaseResource.RUNTIME);
        }
        assertThat(DatabaseResource.countPastPolicies("SELECT count(*) FROM " + TABLE + " WHERE id = '" + seen
            + "' AND scope_id = '" + VISIBLE_ID + "'")).as("the row stays in its scope").isEqualTo(1);
    }

    @Test
    void an_update_without_a_bound_subject_changes_nothing() {
        String seen = id();
        DatabaseResource.execute(folder(seen, TENANT, VISIBLE_ID, "schema-unbound"));
        String change = "UPDATE folder SET withdrawn = true WHERE id = '" + seen + "'";

        assertThat(DatabaseResource.asRuntime(TENANT, WRITER, change))
            .as("bound to the writer, who sees the scope, the UPDATE the service makes passes").isEqualTo(1);
        assertThat(DatabaseResource.asRuntime(TENANT, "", change))
            .as("without a bound subject platform.scope_access answers no scope, and the UPDATE changes no row")
            .isZero();
        DatabaseResource.asMigrator(DROP_UPDATE_POLICY);
        try {
            assertThat(DatabaseResource.asRuntime(TENANT, "", change))
                .as("RED STATE: without folder_scope_visible_update an UPDATE without a bound subject changes the "
                    + "row").isEqualTo(1);
        } finally {
            DatabaseResource.asMigrator(UPDATE_POLICY);
        }
        assertThat(DatabaseResource.asRuntime(TENANT, "", change)).as("the policy holds again").isZero();
    }
}
