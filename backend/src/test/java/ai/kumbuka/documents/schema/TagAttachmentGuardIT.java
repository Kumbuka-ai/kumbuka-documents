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
 * The invariants of the tag attachment that the database holds under the
 * runtime role (V3; the data model of both editions, section 4, "Exactly one
 * owner"; REA-0001 S3): exactly one owner, a document or a section, never none
 * and never both; no owner in another scope than the attachment; one token
 * once per owner. The form is one table with an exclusive check, so the guard
 * of the one owner is that check. Each guard is observed red on every build
 * and put back (C22.4).
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
class TagAttachmentGuardIT {

    private static final String TABLE = "documents.tag_attachment";

    @AfterEach
    void clear() {
        SchemaRows.clear();
    }

    @Test
    void an_attachment_has_exactly_one_owner() {
        String owner = id();
        String held = id();
        DatabaseResource.execute(document(owner, TENANT, VISIBLE_ID),
            section(held, TENANT, VISIBLE_ID, owner, "owner", 1));
        String none = tag(id(), TENANT, VISIBLE_ID, null, null, "no-owner");
        String both = tag(id(), TENANT, VISIBLE_ID, owner, held, "both-owners");

        assertThat(DatabaseResource.asRuntime(TENANT, WRITER, tag(id(), TENANT, VISIBLE_ID, owner, null, "doc")))
            .as("an attachment owned by a document").isEqualTo(1);
        assertThat(DatabaseResource.asRuntime(TENANT, WRITER, tag(id(), TENANT, VISIBLE_ID, null, held, "sec")))
            .as("an attachment owned by a section").isEqualTo(1);
        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, none))
            .as("an attachment without an owner").hasMessageContaining("ck_tag_attachment_one_owner");
        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, both))
            .as("an attachment owned by a document and a section at once")
            .hasMessageContaining("ck_tag_attachment_one_owner");

        DatabaseResource.asMigrator("ALTER TABLE " + TABLE + " DROP CONSTRAINT ck_tag_attachment_one_owner");
        try {
            assertThat(DatabaseResource.asRuntime(TENANT, WRITER, none))
                .as("RED STATE: without ck_tag_attachment_one_owner, the database lays down an attachment that "
                    + "belongs to nothing").isEqualTo(1);
            assertThat(DatabaseResource.asRuntime(TENANT, WRITER, both))
                .as("RED STATE: without ck_tag_attachment_one_owner, the database lays down an attachment with two "
                    + "owners").isEqualTo(1);
        } finally {
            DatabaseResource.asMigrator("ALTER TABLE " + TABLE + " ADD CONSTRAINT ck_tag_attachment_one_owner "
                + "CHECK (num_nonnulls(document_id, section_id) = 1)");
        }
        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, none))
            .as("the check is back in force, no owner").hasMessageContaining("ck_tag_attachment_one_owner");
        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, both))
            .as("the check is back in force, two owners").hasMessageContaining("ck_tag_attachment_one_owner");
    }

    @Test
    void an_attachment_on_a_document_of_another_scope_is_refused() {
        String foreign = id();
        DatabaseResource.execute(document(foreign, TENANT, LOCKED_ID));
        String placed = tag(id(), TENANT, VISIBLE_ID, foreign, null, "cross-document");

        assertCrossScopeGuard(placed, "fk_tag_attachment_document_scope", "FOREIGN KEY (document_id, scope_id) "
            + "REFERENCES documents.document (id, scope_id) ON DELETE CASCADE", "document");
    }

    @Test
    void an_attachment_on_a_section_of_another_scope_is_refused() {
        String foreign = id();
        String held = id();
        DatabaseResource.execute(document(foreign, TENANT, LOCKED_ID),
            section(held, TENANT, LOCKED_ID, foreign, "cross-section", 1));
        String placed = tag(id(), TENANT, VISIBLE_ID, null, held, "cross-section");

        assertCrossScopeGuard(placed, "fk_tag_attachment_section_scope", "FOREIGN KEY (section_id, scope_id) "
            + "REFERENCES documents.section (id, scope_id) ON DELETE CASCADE", "section");
    }

    @Test
    void a_token_is_attached_once_per_owner() {
        String owner = id();
        String held = id();
        DatabaseResource.execute(document(owner, TENANT, VISIBLE_ID),
            section(held, TENANT, VISIBLE_ID, owner, "token", 1),
            tag(id(), TENANT, VISIBLE_ID, owner, null, "once"),
            tag(id(), TENANT, VISIBLE_ID, null, held, "once"));
        String onDocument = tag(id(), TENANT, VISIBLE_ID, owner, null, "once");
        String onSection = tag(id(), TENANT, VISIBLE_ID, null, held, "once");

        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, onDocument))
            .as("the token a second time on the document").hasMessageContaining("uq_tag_attachment_document_token");
        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, onSection))
            .as("the token a second time on the section").hasMessageContaining("uq_tag_attachment_section_token");

        DatabaseResource.asMigrator("ALTER TABLE " + TABLE + " DROP CONSTRAINT uq_tag_attachment_document_token",
            "ALTER TABLE " + TABLE + " DROP CONSTRAINT uq_tag_attachment_section_token");
        try {
            assertThat(DatabaseResource.asRuntime(TENANT, WRITER, onDocument))
                .as("RED STATE: without uq_tag_attachment_document_token, a document carries one token twice")
                .isEqualTo(1);
            assertThat(DatabaseResource.asRuntime(TENANT, WRITER, onSection))
                .as("RED STATE: without uq_tag_attachment_section_token, a section carries one token twice")
                .isEqualTo(1);
        } finally {
            DatabaseResource.asMigrator("ALTER TABLE " + TABLE + " ADD CONSTRAINT uq_tag_attachment_document_token "
                + "UNIQUE (document_id, token)", "ALTER TABLE " + TABLE + " ADD CONSTRAINT "
                + "uq_tag_attachment_section_token UNIQUE (section_id, token)");
        }
        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, onDocument))
            .as("unique again on the document").hasMessageContaining("uq_tag_attachment_document_token");
        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, onSection))
            .as("unique again on the section").hasMessageContaining("uq_tag_attachment_section_token");
    }

    /** Refused by {@code key}; red without it; refused again once it is put back as {@code definition}. */
    private static void assertCrossScopeGuard(String placed, String key, String definition, String owner) {
        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, placed))
            .as("an attachment of the visible scope on a " + owner + " of the locked scope")
            .hasMessageContaining(key);

        DatabaseResource.asMigrator("ALTER TABLE " + TABLE + " DROP CONSTRAINT " + key);
        try {
            assertThat(DatabaseResource.asRuntime(TENANT, WRITER, placed))
                .as("RED STATE: without the composite key " + key + ", the database attaches a token to a " + owner
                    + " of another scope").isEqualTo(1);
        } finally {
            DatabaseResource.asMigrator("ALTER TABLE " + TABLE + " ADD CONSTRAINT " + key + " " + definition);
        }
        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, placed))
            .as("the composite key is back in force").hasMessageContaining(key);
    }
}
