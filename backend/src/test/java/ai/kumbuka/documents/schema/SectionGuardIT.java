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

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;

import static ai.kumbuka.documents.DatabaseResource.LOCKED_ID;
import static ai.kumbuka.documents.DatabaseResource.TENANT;
import static ai.kumbuka.documents.DatabaseResource.VISIBLE_ID;
import static ai.kumbuka.documents.DatabaseResource.WRITER;
import static ai.kumbuka.documents.schema.SchemaRows.document;
import static ai.kumbuka.documents.schema.SchemaRows.id;
import static ai.kumbuka.documents.schema.SchemaRows.section;
import static ai.kumbuka.documents.schema.SchemaRows.tag;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The invariants of the section that the database holds (V3; the data model of
 * both editions, sections 1, 3 and 4; REA-0001 S3, A5, S12): no section under a
 * document of another scope, one slug and one ordinal per document with a
 * reorder admitted inside a transaction, a half-open validity window, the
 * stored lifecycle values, the deletion of a section's tag attachments with it,
 * and the deletion of a document's sections and attachments with it.
 *
 * <p>Most tests run their statements under the runtime role, observe first
 * that the database refuses the forbidden state, then take the one protection
 * away as the migrator, observe the same statement succeed, and put the
 * protection back in a finally and observe it in force again (C22.4). Where a
 * test departs from that form, it says so:
 *
 * <ul>
 *   <li>the ordinal test observes the refusal at the commit, not at the
 *       statement;</li>
 *   <li>the reorder test observes first that the swap succeeds; its red state
 *       replaces the deferred constraint by one checked at once, under which
 *       the swap is refused;</li>
 *   <li>the two cascade tests observe first that the deletion takes the
 *       dependent rows with it; their red state replaces the foreign key by one
 *       without ON DELETE CASCADE, under which the deletion is refused;</li>
 *   <li>the test of the emptied document deletes as the migrator bound to the
 *       tenant, since the runtime role holds no DELETE on a document until the
 *       verb empty.</li>
 * </ul>
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
class SectionGuardIT {

    private static final String SECTION = "documents.section";

    @AfterEach
    void clear() {
        SchemaRows.clear();
    }

    @Test
    void a_section_under_a_document_of_another_scope_is_refused() {
        String foreign = id();
        DatabaseResource.execute(document(foreign, TENANT, LOCKED_ID));
        String placed = section(id(), TENANT, VISIBLE_ID, foreign, "cross-scope", 1);

        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, placed))
            .as("a section of the visible scope under a document of the locked scope")
            .hasMessageContaining("fk_section_document_scope");

        DatabaseResource.asMigrator("ALTER TABLE " + SECTION + " DROP CONSTRAINT fk_section_document_scope");
        try {
            assertThat(DatabaseResource.asRuntime(TENANT, WRITER, placed))
                .as("RED STATE: without the composite key fk_section_document_scope, the database lays a section "
                    + "down under a document of another scope").isEqualTo(1);
        } finally {
            DatabaseResource.asMigrator("ALTER TABLE " + SECTION + " ADD CONSTRAINT fk_section_document_scope "
                + "FOREIGN KEY (document_id, scope_id) REFERENCES documents.document (id, scope_id) ON DELETE CASCADE");
        }
        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, placed))
            .as("the composite key is back in force").hasMessageContaining("fk_section_document_scope");
    }

    @Test
    void a_second_section_with_the_same_slug_in_a_document_is_refused() {
        String owner = id();
        DatabaseResource.execute(document(owner, TENANT, VISIBLE_ID), section(id(), TENANT, VISIBLE_ID, owner,
            "slug-taken", 1));
        String second = section(id(), TENANT, VISIBLE_ID, owner, "slug-taken", 2);

        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, second))
            .as("a second section with the slug of the first").hasMessageContaining("uq_section_document_slug");

        DatabaseResource.asMigrator("ALTER TABLE " + SECTION + " DROP CONSTRAINT uq_section_document_slug");
        try {
            assertThat(DatabaseResource.asRuntime(TENANT, WRITER, second))
                .as("RED STATE: without uq_section_document_slug, a document holds two sections of one slug")
                .isEqualTo(1);
        } finally {
            DatabaseResource.asMigrator("ALTER TABLE " + SECTION + " ADD CONSTRAINT uq_section_document_slug "
                + "UNIQUE (document_id, slug)");
        }
        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, second))
            .as("the slug is unique again").hasMessageContaining("uq_section_document_slug");
    }

    @Test
    void a_second_section_on_the_same_ordinal_is_refused_at_the_end_of_the_transaction() throws SQLException {
        String owner = id();
        String duplicate = id();
        DatabaseResource.execute(document(owner, TENANT, VISIBLE_ID), section(id(), TENANT, VISIBLE_ID, owner,
            "ordinal-first", 1));
        String second = section(duplicate, TENANT, VISIBLE_ID, owner, "ordinal-second", 1);

        assertThatThrownBy(() -> commitAsRuntime(second))
            .as("a second section on ordinal 1, written and committed")
            .hasMessageContaining("uq_section_document_ordinal");

        DatabaseResource.asMigrator("ALTER TABLE " + SECTION + " DROP CONSTRAINT uq_section_document_ordinal");
        try {
            commitAsRuntime(second);
            assertThat(DatabaseResource.asRuntime(TENANT, WRITER, "SELECT count(*) FROM section WHERE document_id = '"
                    + owner + "' AND ordinal = 1"))
                .as("RED STATE: without uq_section_document_ordinal, a document holds two sections on one ordinal "
                    + "after the commit").isEqualTo(2);
        } finally {
            DatabaseResource.execute("DELETE FROM " + SECTION + " WHERE id = '" + duplicate + "'");
            DatabaseResource.asMigrator(restoreOrdinal());
        }
        assertThatThrownBy(() -> commitAsRuntime(second))
            .as("the ordinal is unique again at the end of the transaction")
            .hasMessageContaining("uq_section_document_ordinal");
    }

    @Test
    void two_sections_swap_their_ordinals_in_one_transaction() throws SQLException {
        String owner = id();
        String first = id();
        String second = id();
        DatabaseResource.execute(document(owner, TENANT, VISIBLE_ID),
            section(first, TENANT, VISIBLE_ID, owner, "swap-first", 1),
            section(second, TENANT, VISIBLE_ID, owner, "swap-second", 2));
        String[] swap = {"UPDATE section SET ordinal = 2 WHERE id = '" + first + "'",
            "UPDATE section SET ordinal = 1 WHERE id = '" + second + "'"};
        String[] back = {"UPDATE section SET ordinal = 1 WHERE id = '" + first + "'",
            "UPDATE section SET ordinal = 2 WHERE id = '" + second + "'"};
        String order = "SELECT string_agg(slug, ',' ORDER BY ordinal) FROM section WHERE document_id = '" + owner + "'";

        commitAsRuntime(swap);
        assertThat(DatabaseResource.textAsRuntime(TENANT, WRITER, order))
            .as("the reorder, two updates in one transaction, is committed")
            .isEqualTo("schema-swap-second,schema-swap-first");

        DatabaseResource.asMigrator("ALTER TABLE " + SECTION + " DROP CONSTRAINT uq_section_document_ordinal",
            "ALTER TABLE " + SECTION + " ADD CONSTRAINT uq_section_document_ordinal UNIQUE (document_id, ordinal)");
        try {
            assertThatThrownBy(() -> commitAsRuntime(back))
                .as("RED STATE: with uq_section_document_ordinal checked at once instead of at the end of the "
                    + "transaction, the reorder is refused at its first update")
                .hasMessageContaining("uq_section_document_ordinal");
        } finally {
            DatabaseResource.asMigrator(restoreOrdinal());
        }
        commitAsRuntime(back);
        assertThat(DatabaseResource.textAsRuntime(TENANT, WRITER, order))
            .as("deferred again, the reorder back is committed").isEqualTo("schema-swap-first,schema-swap-second");
    }

    @Test
    void a_validity_window_that_does_not_open_before_it_closes_is_refused() {
        String owner = id();
        DatabaseResource.execute(document(owner, TENANT, VISIBLE_ID));
        String open = "'2026-12-19T06:00:00Z'";
        String later = "'2026-12-20T06:00:00Z'";
        String same = window(owner, "window-same", 1, open, open);
        String reversed = window(owner, "window-reversed", 2, later, open);

        assertThat(DatabaseResource.asRuntime(TENANT, WRITER, window(owner, "window-sound", 3, open, later)))
            .as("a window that opens before it closes").isEqualTo(1);
        assertThat(DatabaseResource.asRuntime(TENANT, WRITER, window(owner, "window-open-end", 4, open, "NULL")))
            .as("a window without an end").isEqualTo(1);
        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, same))
            .as("a window that opens and closes at the same instant is empty, the window being half open")
            .hasMessageContaining("ck_section_validity_window");
        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, reversed))
            .as("a window that closes before it opens").hasMessageContaining("ck_section_validity_window");

        DatabaseResource.asMigrator("ALTER TABLE " + SECTION + " DROP CONSTRAINT ck_section_validity_window");
        try {
            assertThat(DatabaseResource.asRuntime(TENANT, WRITER, same))
                .as("RED STATE: without ck_section_validity_window, a section holds a window that opens and closes "
                    + "at the same instant").isEqualTo(1);
        } finally {
            DatabaseResource.asMigrator("ALTER TABLE " + SECTION + " ADD CONSTRAINT ck_section_validity_window "
                + "CHECK (valid_from IS NULL OR valid_until IS NULL OR valid_from < valid_until)");
        }
        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, same))
            .as("the window is half open again").hasMessageContaining("ck_section_validity_window");
    }

    @Test
    void expired_is_never_stored_as_an_availability() {
        String owner = id();
        DatabaseResource.execute(document(owner, TENANT, VISIBLE_ID));
        String expired = section(id(), TENANT, VISIBLE_ID, owner, "expired", 1, "'expired'", "'live'", "NULL", "NULL");

        for (String availability : new String[] {"active", "inactive", "archived"}) {
            assertThat(DatabaseResource.asRuntime(TENANT, WRITER, section(id(), TENANT, VISIBLE_ID, owner,
                    availability, 2, "'" + availability + "'", "'live'", "NULL", "NULL")))
                .as("the stored availability " + availability).isEqualTo(1);
        }
        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, expired))
            .as("expired, which is computed on read").hasMessageContaining("ck_section_availability");

        DatabaseResource.asMigrator("ALTER TABLE " + SECTION + " DROP CONSTRAINT ck_section_availability");
        try {
            assertThat(DatabaseResource.asRuntime(TENANT, WRITER, expired))
                .as("RED STATE: without ck_section_availability, a section stores expired").isEqualTo(1);
        } finally {
            DatabaseResource.asMigrator("ALTER TABLE " + SECTION + " ADD CONSTRAINT ck_section_availability "
                + "CHECK (availability IN ('active', 'inactive', 'archived'))");
        }
        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, expired))
            .as("expired is refused again").hasMessageContaining("ck_section_availability");
    }

    @Test
    void an_unknown_existence_state_is_refused_on_section_and_document() {
        String owner = id();
        DatabaseResource.execute(document(owner, TENANT, VISIBLE_ID));
        String trashed = section(id(), TENANT, VISIBLE_ID, owner, "existence", 1, "'active'", "'trashed'", "NULL",
            "NULL");
        String unknownDocument = document(id(), TENANT, VISIBLE_ID).replace("'live'", "'archived'");

        for (String existence : new String[] {"live", "removed", "erased"}) {
            assertThat(DatabaseResource.asRuntime(TENANT, WRITER, section(id(), TENANT, VISIBLE_ID, owner, existence,
                    2, "'active'", "'" + existence + "'", "NULL", "NULL")))
                .as("the existence state " + existence + " of a section, of both editions").isEqualTo(1);
        }
        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, trashed))
            .as("a state of the document on a section").hasMessageContaining("ck_section_existence");
        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, unknownDocument))
            .as("an availability written as the existence of a document").hasMessageContaining("ck_document_existence");

        DatabaseResource.asMigrator("ALTER TABLE " + SECTION + " DROP CONSTRAINT ck_section_existence");
        try {
            assertThat(DatabaseResource.asRuntime(TENANT, WRITER, trashed))
                .as("RED STATE: without ck_section_existence, a section stores a state no edition has for it")
                .isEqualTo(1);
        } finally {
            DatabaseResource.asMigrator("ALTER TABLE " + SECTION + " ADD CONSTRAINT ck_section_existence "
                + "CHECK (existence IN ('live', 'removed', 'erased'))");
        }
        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, trashed))
            .as("the existence state of a section is checked again").hasMessageContaining("ck_section_existence");

        DatabaseResource.asMigrator("ALTER TABLE documents.document DROP CONSTRAINT ck_document_existence");
        try {
            assertThat(DatabaseResource.asRuntime(TENANT, WRITER, unknownDocument))
                .as("RED STATE: without ck_document_existence, a document stores a state no edition has for it")
                .isEqualTo(1);
        } finally {
            DatabaseResource.asMigrator("ALTER TABLE documents.document ADD CONSTRAINT ck_document_existence "
                + "CHECK (existence IN ('live', 'trashed', 'tombstone'))");
        }
        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, unknownDocument))
            .as("the existence state of a document is checked again").hasMessageContaining("ck_document_existence");
    }

    @Test
    void a_removed_section_takes_its_tag_attachments_with_it() throws SQLException {
        String owner = id();
        String removed = id();
        DatabaseResource.execute(document(owner, TENANT, VISIBLE_ID),
            section(removed, TENANT, VISIBLE_ID, owner, "cascade", 1),
            tag(id(), TENANT, VISIBLE_ID, null, removed, "cascade-section"));
        String remove = "DELETE FROM section WHERE id = '" + removed + "'";
        String left = "SELECT count(*) FROM tag_attachment WHERE section_id = '" + removed + "'";

        assertThat(removeAsRuntime(remove, left))
            .as("the section is deleted under the runtime role, and its attachment with it").isEqualTo("0");

        String key = "fk_tag_attachment_section_scope";
        DatabaseResource.asMigrator("ALTER TABLE documents.tag_attachment DROP CONSTRAINT " + key,
            "ALTER TABLE documents.tag_attachment ADD CONSTRAINT " + key + " FOREIGN KEY (section_id, scope_id) "
                + "REFERENCES documents.section (id, scope_id)");
        try {
            assertThatThrownBy(() -> removeAsRuntime(remove, left))
                .as("RED STATE: with " + key + " without ON DELETE CASCADE, the removal of a section that carries "
                    + "an attachment is refused").hasMessageContaining(key);
        } finally {
            DatabaseResource.asMigrator("ALTER TABLE documents.tag_attachment DROP CONSTRAINT " + key,
                "ALTER TABLE documents.tag_attachment ADD CONSTRAINT " + key + " FOREIGN KEY (section_id, "
                    + "scope_id) REFERENCES documents.section (id, scope_id) ON DELETE CASCADE");
        }
        assertThat(removeAsRuntime(remove, left)).as("the cascade is back in force").isEqualTo("0");
    }

    @Test
    void an_emptied_document_takes_its_sections_and_attachments_with_it() throws SQLException {
        String owner = id();
        String held = id();
        DatabaseResource.execute(document(owner, TENANT, VISIBLE_ID),
            section(held, TENANT, VISIBLE_ID, owner, "emptied", 1),
            tag(id(), TENANT, VISIBLE_ID, owner, null, "emptied-document"),
            tag(id(), TENANT, VISIBLE_ID, null, held, "emptied-section"));
        String left = "SELECT (SELECT count(*) FROM documents.section WHERE document_id = '" + owner + "') "
            + "+ (SELECT count(*) FROM documents.tag_attachment WHERE document_id = '" + owner + "' OR section_id = '"
            + held + "')";

        assertThat(emptyAsMigrator(owner, left))
            .as("the document is deleted, and its section and both attachments with it").isEqualTo("0");

        DatabaseResource.asMigrator("ALTER TABLE " + SECTION + " DROP CONSTRAINT fk_section_document_scope",
            "ALTER TABLE " + SECTION + " ADD CONSTRAINT fk_section_document_scope FOREIGN KEY (document_id, "
                + "scope_id) REFERENCES documents.document (id, scope_id)");
        try {
            assertThatThrownBy(() -> emptyAsMigrator(owner, left))
                .as("RED STATE: with fk_section_document_scope without ON DELETE CASCADE, the deletion of a "
                    + "document that holds a section is refused").hasMessageContaining("fk_section_document_scope");
        } finally {
            DatabaseResource.asMigrator("ALTER TABLE " + SECTION + " DROP CONSTRAINT fk_section_document_scope",
                "ALTER TABLE " + SECTION + " ADD CONSTRAINT fk_section_document_scope FOREIGN KEY (document_id, "
                    + "scope_id) REFERENCES documents.document (id, scope_id) ON DELETE CASCADE");
        }
        assertThat(emptyAsMigrator(owner, left)).as("the cascade is back in force").isEqualTo("0");
    }

    private static String window(String owner, String slug, long ordinal, String from, String until) {
        return section(id(), TENANT, VISIBLE_ID, owner, slug, ordinal, "'active'", "'live'", from, until);
    }

    private static String restoreOrdinal() {
        return "ALTER TABLE " + SECTION + " DROP CONSTRAINT IF EXISTS uq_section_document_ordinal; ALTER TABLE "
            + SECTION + " ADD CONSTRAINT uq_section_document_ordinal UNIQUE (document_id, ordinal) DEFERRABLE "
            + "INITIALLY DEFERRED";
    }

    /** Runs {@code statements} as the runtime role in one transaction and commits it. */
    private static void commitAsRuntime(String... statements) throws SQLException {
        try (Connection connection = DatabaseResource.openAsRuntime(TENANT, WRITER);
             Statement statement = connection.createStatement()) {
            for (String sql : statements) {
                statement.execute(sql);
            }
            connection.commit();
        }
    }

    /** Removes as the runtime role, answers {@code left} in the same transaction, and rolls back. */
    private static String removeAsRuntime(String remove, String left) throws SQLException {
        try (Connection connection = DatabaseResource.openAsRuntime(TENANT, WRITER)) {
            try {
                return SchemaRows.query(connection, remove, left);
            } finally {
                connection.rollback();
            }
        }
    }

    /**
     * Deletes the document {@code owner} as the migrator bound to the tenant --
     * the runtime role holds no DELETE on a document until the verb empty --
     * answers {@code left} in the same transaction, and rolls back.
     */
    private static String emptyAsMigrator(String owner, String left) throws SQLException {
        try (Connection connection = DatabaseResource.openAsMigrator()) {
            try {
                return SchemaRows.query(connection, "SELECT set_config('app.tenant_id', '" + TENANT + "', true)",
                    "DELETE FROM documents.document WHERE id = '" + owner + "'", left);
            } finally {
                connection.rollback();
            }
        }
    }
}
