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

import static ai.kumbuka.documents.DatabaseResource.TENANT;
import static ai.kumbuka.documents.DatabaseResource.VISIBLE_ID;
import static ai.kumbuka.documents.DatabaseResource.WRITER;
import static ai.kumbuka.documents.schema.SchemaRows.MARK;
import static ai.kumbuka.documents.schema.SchemaRows.digest;
import static ai.kumbuka.documents.schema.SchemaRows.document;
import static ai.kumbuka.documents.schema.SchemaRows.edge;
import static ai.kumbuka.documents.schema.SchemaRows.id;
import static ai.kumbuka.documents.schema.SchemaRows.redirect;
import static ai.kumbuka.documents.schema.SchemaRows.reference;
import static ai.kumbuka.documents.schema.SchemaRows.section;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The deletion rules of the relations of V4 (REA-0001 S12; the data model of
 * both editions, section 1): a removed section takes its edges and its
 * attachment references with it; an emptied document takes its edges with it,
 * those of its sections included; a redirect whose current address is the
 * emptied document stays.
 *
 * <p>None of these tests begins with a refusal: each first observes the
 * deletion and what it leaves, in a transaction it rolls back.
 *
 * <ul>
 *   <li>The section is removed under the runtime role, which holds DELETE on a
 *       section. The red state replaces a foreign key of the section by one
 *       without ON DELETE CASCADE, under which the removal is refused.</li>
 *   <li>The document is deleted under the runtime role, which holds DELETE on a
 *       document for the emptying of the trash (V5). The red state of the edges
 *       replaces fk_edge_document_scope by a key without ON DELETE CASCADE,
 *       under which the deletion is refused.</li>
 *   <li>The redirect is protected by referencing no document. Its red state
 *       plants, as the migrator, a column and a foreign key with ON DELETE
 *       CASCADE from the redirect to the document, under which the redirect goes
 *       with the document deleted under the runtime role; the plant is dropped
 *       in a finally.</li>
 * </ul>
 *
 * <p>Each protection is put back, or its plant rolled back, and the deletion
 * observed as before again (C22.4).
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
class DeletionGuardIT {

    @AfterEach
    void clear() {
        SchemaRows.clear();
    }

    @Test
    void a_removed_section_takes_its_edges_and_references_with_it() throws SQLException {
        String owner = id();
        String removed = id();
        DatabaseResource.execute(document(owner, TENANT, VISIBLE_ID),
            section(removed, TENANT, VISIBLE_ID, owner, "deletion-section", 1),
            edge(id(), TENANT, VISIBLE_ID, null, removed, "deletion-section"),
            reference(id(), TENANT, VISIBLE_ID, removed, "'image'", digest('e')));
        String remove = "DELETE FROM section WHERE id = '" + removed + "'";
        String left = "SELECT (SELECT count(*) FROM edge WHERE section_id = '" + removed + "') + (SELECT count(*) FROM "
            + "attachment_reference WHERE section_id = '" + removed + "')";

        assertThat(removeAsRuntime(remove, left))
            .as("the section is deleted under the runtime role, and its edge and its reference with it")
            .isEqualTo("0");

        assertCascadeRefused(() -> removeAsRuntime(remove, left), "documents.edge", "fk_edge_section_scope",
            "FOREIGN KEY (section_id, scope_id) REFERENCES documents.section (id, scope_id)",
            "the removal of a section that is the source of an edge");
        assertThat(removeAsRuntime(remove, left)).as("the cascade to the edge is back in force").isEqualTo("0");

        assertCascadeRefused(() -> removeAsRuntime(remove, left), "documents.attachment_reference",
            "fk_attachment_reference_section_scope",
            "FOREIGN KEY (section_id, scope_id) REFERENCES documents.section (id, scope_id)",
            "the removal of a section that names an object of the attachment store");
        assertThat(removeAsRuntime(remove, left)).as("the cascade to the reference is back in force").isEqualTo("0");
    }

    @Test
    void an_emptied_document_takes_its_edges_with_it() throws SQLException {
        String owner = id();
        String held = id();
        DatabaseResource.execute(document(owner, TENANT, VISIBLE_ID),
            section(held, TENANT, VISIBLE_ID, owner, "deletion-document", 1),
            edge(id(), TENANT, VISIBLE_ID, owner, null, "deletion-document"),
            edge(id(), TENANT, VISIBLE_ID, null, held, "deletion-document-section"));
        String left = "SELECT count(*) FROM documents.edge WHERE document_id = '" + owner + "' OR section_id = '" + held
            + "'";

        assertThat(emptyAsRuntime(owner, left))
            .as("the document is deleted, and its edge and the edge of its section with it").isEqualTo("0");

        assertCascadeRefused(() -> emptyAsRuntime(owner, left), "documents.edge", "fk_edge_document_scope",
            "FOREIGN KEY (document_id, scope_id) REFERENCES documents.document (id, scope_id)",
            "the deletion of a document that is the source of an edge");
        assertThat(emptyAsRuntime(owner, left)).as("the cascade is back in force").isEqualTo("0");
    }

    @Test
    void a_redirect_stays_when_its_document_is_emptied() throws SQLException {
        String owner = id();
        String kept = id();
        DatabaseResource.execute(document(owner, TENANT, VISIBLE_ID),
            redirect(kept, TENANT, VISIBLE_ID, "probe/former-" + owner, "probe/" + MARK + owner));
        String left = "SELECT count(*) FROM documents.redirect WHERE id = '" + kept + "' AND current_address = '"
            + SchemaRows.FOLDER + "/" + MARK + owner + "'";

        assertThat(emptyAsRuntime(owner, left))
            .as("the document its current address names is deleted, and the redirect stays").isEqualTo("1");

        DatabaseResource.asMigrator("ALTER TABLE documents.redirect ADD COLUMN document_id uuid",
            "ALTER TABLE documents.redirect ADD CONSTRAINT fk_redirect_document_scope FOREIGN KEY (document_id, "
                + "scope_id) REFERENCES documents.document (id, scope_id) ON DELETE CASCADE");
        try {
            DatabaseResource.execute("UPDATE documents.redirect SET document_id = '" + owner + "' WHERE id = '" + kept
                + "'");
            assertThat(emptyAsRuntime(owner, left))
                .as("RED STATE: with a foreign key ON DELETE CASCADE from the redirect to its document, planted as "
                    + "the migrator, the deletion of the document takes the redirect with it").isEqualTo("0");
        } finally {
            DatabaseResource.asMigrator("ALTER TABLE documents.redirect DROP CONSTRAINT fk_redirect_document_scope",
                "ALTER TABLE documents.redirect DROP COLUMN document_id");
        }

        assertThat(emptyAsRuntime(owner, left)).as("the plant is dropped, the redirect stays again")
            .isEqualTo("1");
    }

    /** A deletion that answers what it leaves. */
    private interface Deletion {
        String run() throws SQLException;
    }

    /**
     * Replaces {@code key} of {@code table} by {@code withoutCascade}, observes
     * {@code deletion} refused by it, and puts the key back with ON DELETE CASCADE.
     */
    private static void assertCascadeRefused(Deletion deletion, String table, String key, String withoutCascade,
                                             String what) {
        DatabaseResource.asMigrator("ALTER TABLE " + table + " DROP CONSTRAINT " + key,
            "ALTER TABLE " + table + " ADD CONSTRAINT " + key + " " + withoutCascade);
        try {
            assertThatThrownBy(deletion::run)
                .as("RED STATE: with " + key + " without ON DELETE CASCADE, " + what + " is refused")
                .hasMessageContaining(key);
        } finally {
            DatabaseResource.asMigrator("ALTER TABLE " + table + " DROP CONSTRAINT " + key,
                "ALTER TABLE " + table + " ADD CONSTRAINT " + key + " " + withoutCascade + " ON DELETE CASCADE");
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
     * Deletes the document {@code owner} under the runtime role, bound to the
     * tenant and the writer -- the grant of V5 the emptying of the trash uses
     * --, answers {@code left} in the same transaction, and rolls back.
     */
    private static String emptyAsRuntime(String owner, String left) throws SQLException {
        try (Connection connection = DatabaseResource.openAsRuntime(TENANT, WRITER)) {
            try {
                return SchemaRows.query(connection, "DELETE FROM documents.document WHERE id = '" + owner + "'",
                    left);
            } finally {
                connection.rollback();
            }
        }
    }
}
