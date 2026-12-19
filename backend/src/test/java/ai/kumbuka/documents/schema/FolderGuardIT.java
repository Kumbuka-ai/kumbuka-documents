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

import static ai.kumbuka.documents.DatabaseResource.TENANT;
import static ai.kumbuka.documents.DatabaseResource.VISIBLE_ID;
import static ai.kumbuka.documents.DatabaseResource.WRITER;
import static ai.kumbuka.documents.schema.SchemaRows.folder;
import static ai.kumbuka.documents.schema.SchemaRows.id;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The invariants of the folder row that the database holds (V3; the data
 * model of both editions, section 3; REA-0001 S4, D8): one row per selector and
 * scope, and none for the reserved selectors admin and trash, while default
 * stays admissible as a row.
 *
 * <p>The runtime role holds SELECT alone on the folder row: writing it is
 * folder administration, which brings its grant with it (REA-0002). So a
 * write of the runtime role is refused today by the missing grant before any
 * check is reached, which the first assertion of each test observes. To judge
 * the checks under the runtime role all the same, as the administration will
 * meet them, each test grants it INSERT for the test alone and revokes the
 * grant in its finally; {@link SchemaCatalogueGuardIT} reads the grants back.
 * Each guard is observed red on every build and put back (C22.4).
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
class FolderGuardIT {

    private static final String TABLE = "documents.folder";

    @AfterEach
    void clear() {
        SchemaRows.clear();
    }

    @Test
    void a_second_row_for_a_selector_in_a_scope_is_refused() {
        DatabaseResource.execute(folder(id(), TENANT, VISIBLE_ID, "taken"));
        String second = folder(id(), TENANT, VISIBLE_ID, "taken");

        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, second))
            .as("under the grants of this step, the runtime role writes no folder row")
            .hasMessageContaining("permission denied");

        DatabaseResource.asMigrator("GRANT INSERT ON " + TABLE + " TO " + DatabaseResource.RUNTIME);
        try {
            assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, second))
                .as("a second row for the selector taken").hasMessageContaining("uq_folder_selector");
            assertThat(DatabaseResource.asRuntime(TENANT, WRITER, folder(id(), TENANT, VISIBLE_ID, "free")))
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
        } finally {
            DatabaseResource.asMigrator("REVOKE INSERT ON " + TABLE + " FROM " + DatabaseResource.RUNTIME);
        }
    }

    @Test
    void the_reserved_selectors_take_no_row() {
        String admin = folder(id(), TENANT, VISIBLE_ID, "admin");
        String trash = folder(id(), TENANT, VISIBLE_ID, "trash");

        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, admin))
            .as("under the grants of this step, the runtime role writes no folder row")
            .hasMessageContaining("permission denied");

        DatabaseResource.asMigrator("GRANT INSERT ON " + TABLE + " TO " + DatabaseResource.RUNTIME);
        try {
            assertThat(DatabaseResource.asRuntime(TENANT, WRITER, folder(id(), TENANT, VISIBLE_ID, "default")))
                .as("default, a constant of the service, takes its row with the first setting").isEqualTo(1);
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
        } finally {
            DatabaseResource.asMigrator("REVOKE INSERT ON " + TABLE + " FROM " + DatabaseResource.RUNTIME);
        }
    }
}
