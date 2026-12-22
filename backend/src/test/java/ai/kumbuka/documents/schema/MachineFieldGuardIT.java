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
import static ai.kumbuka.documents.DatabaseResource.OTHER_ID;
import static ai.kumbuka.documents.DatabaseResource.PRIVATE_ID;
import static ai.kumbuka.documents.DatabaseResource.TENANT;
import static ai.kumbuka.documents.DatabaseResource.VISIBLE_ID;
import static ai.kumbuka.documents.DatabaseResource.WRITER;
import static ai.kumbuka.documents.schema.SchemaRows.document;
import static ai.kumbuka.documents.schema.SchemaRows.field;
import static ai.kumbuka.documents.schema.SchemaRows.id;
import static ai.kumbuka.documents.schema.SchemaRows.section;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The invariants of the machine-maintained field that the database holds
 * under the runtime role (V6; the data model of both editions, class
 * MachineField; REA-0001 S3, S12): exactly one owner, a document or a section, never none and never both;
 * no owner in another scope than the field; one value per owner and name; the
 * fields go with their owner when it is deleted -- the emptying of the trash
 * deletes the document, a remove the section --; and an UPDATE neither
 * reaches a field of a scope the bound subject does not see nor moves one
 * into such a scope or into a scope of another tenant. Each guard is observed
 * red on every build and put back (C22.4). The tenant policy and the policy
 * for INSERT are judged with those of the other relations, in
 * {@link RelationTenancyGuardIT}.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
class MachineFieldGuardIT {

    private static final String TABLE = "documents.machine_field";
    private static final String REFUSED = "new row violates row-level security policy";
    private static final String VISIBLE_SCOPES = "(scope_id IN (SELECT visible.scope_id FROM platform.scope_access "
        + "visible))";

    @AfterEach
    void clear() {
        SchemaRows.clear();
    }

    @Test
    void a_field_has_exactly_one_owner() {
        String owner = id();
        String held = id();
        DatabaseResource.execute(document(owner, TENANT, VISIBLE_ID),
            section(held, TENANT, VISIBLE_ID, owner, "field-owner", 1));
        String none = field(id(), TENANT, VISIBLE_ID, null, null, "summary", "no-owner");
        String both = field(id(), TENANT, VISIBLE_ID, owner, held, "summary", "both-owners");

        assertThat(DatabaseResource.asRuntime(TENANT, WRITER, field(id(), TENANT, VISIBLE_ID, owner, null, "summary",
            "document"))).as("a field owned by a document").isEqualTo(1);
        assertThat(DatabaseResource.asRuntime(TENANT, WRITER, field(id(), TENANT, VISIBLE_ID, null, held, "summary",
            "section"))).as("a field owned by a section").isEqualTo(1);
        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, none))
            .as("a field without an owner").hasMessageContaining("ck_machine_field_one_owner");
        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, both))
            .as("a field owned by a document and a section at once").hasMessageContaining("ck_machine_field_one_owner");

        DatabaseResource.asMigrator("ALTER TABLE " + TABLE + " DROP CONSTRAINT ck_machine_field_one_owner");
        try {
            assertThat(DatabaseResource.asRuntime(TENANT, WRITER, none))
                .as("RED STATE: without ck_machine_field_one_owner, the database lays down a field that belongs to "
                    + "nothing").isEqualTo(1);
            assertThat(DatabaseResource.asRuntime(TENANT, WRITER, both))
                .as("RED STATE: without ck_machine_field_one_owner, the database lays down a field with two owners")
                .isEqualTo(1);
        } finally {
            DatabaseResource.execute("DELETE FROM " + TABLE + " WHERE num_nonnulls(document_id, section_id) <> 1");
            DatabaseResource.asMigrator("ALTER TABLE " + TABLE + " ADD CONSTRAINT ck_machine_field_one_owner "
                + "CHECK (num_nonnulls(document_id, section_id) = 1)");
        }
        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, none))
            .as("the check is back in force, no owner").hasMessageContaining("ck_machine_field_one_owner");
    }

    @Test
    void a_field_on_a_document_or_a_section_of_another_scope_is_refused() {
        String foreign = id();
        String held = id();
        DatabaseResource.execute(document(foreign, TENANT, LOCKED_ID),
            section(held, TENANT, LOCKED_ID, foreign, "cross-field", 1));
        assertCrossScopeGuard(field(id(), TENANT, VISIBLE_ID, foreign, null, "summary", "cross-document"),
            "fk_machine_field_document_scope", "FOREIGN KEY (document_id, scope_id) REFERENCES documents.document "
                + "(id, scope_id) ON DELETE CASCADE", "document");
        assertCrossScopeGuard(field(id(), TENANT, VISIBLE_ID, null, held, "summary", "cross-section"),
            "fk_machine_field_section_scope", "FOREIGN KEY (section_id, scope_id) REFERENCES documents.section "
                + "(id, scope_id) ON DELETE CASCADE", "section");
    }

    @Test
    void a_name_holds_one_value_per_owner() {
        String owner = id();
        String held = id();
        DatabaseResource.execute(document(owner, TENANT, VISIBLE_ID),
            section(held, TENANT, VISIBLE_ID, owner, "field-name", 1),
            field(id(), TENANT, VISIBLE_ID, owner, null, "summary", "first"),
            field(id(), TENANT, VISIBLE_ID, null, held, "summary", "first"));
        String onDocument = field(id(), TENANT, VISIBLE_ID, owner, null, "summary", "second");
        String onSection = field(id(), TENANT, VISIBLE_ID, null, held, "summary", "second");

        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, onDocument))
            .as("the name a second time on the document").hasMessageContaining("uq_machine_field_document_name");
        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, onSection))
            .as("the name a second time on the section").hasMessageContaining("uq_machine_field_section_name");

        DatabaseResource.asMigrator("ALTER TABLE " + TABLE + " DROP CONSTRAINT uq_machine_field_document_name",
            "ALTER TABLE " + TABLE + " DROP CONSTRAINT uq_machine_field_section_name");
        try {
            assertThat(DatabaseResource.asRuntime(TENANT, WRITER, onDocument))
                .as("RED STATE: without uq_machine_field_document_name, a document carries one name twice")
                .isEqualTo(1);
            assertThat(DatabaseResource.asRuntime(TENANT, WRITER, onSection))
                .as("RED STATE: without uq_machine_field_section_name, a section carries one name twice")
                .isEqualTo(1);
        } finally {
            DatabaseResource.execute("DELETE FROM " + TABLE + " WHERE written_by = '" + SchemaRows.MARK + "second'");
            DatabaseResource.asMigrator("ALTER TABLE " + TABLE + " ADD CONSTRAINT uq_machine_field_document_name "
                + "UNIQUE (document_id, name)", "ALTER TABLE " + TABLE + " ADD CONSTRAINT "
                + "uq_machine_field_section_name UNIQUE (section_id, name)");
        }
        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, onDocument))
            .as("unique again on the document").hasMessageContaining("uq_machine_field_document_name");
        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, onSection))
            .as("unique again on the section").hasMessageContaining("uq_machine_field_section_name");
    }

    @Test
    void the_fields_go_with_the_document_and_with_the_section_they_hang_on() {
        String emptied = id();
        String kept = id();
        String removed = id();
        DatabaseResource.execute(document(emptied, TENANT, VISIBLE_ID),
            field(id(), TENANT, VISIBLE_ID, emptied, null, "summary", "emptied"),
            document(kept, TENANT, VISIBLE_ID), section(removed, TENANT, VISIBLE_ID, kept, "field-removed", 1),
            field(id(), TENANT, VISIBLE_ID, null, removed, "summary", "removed"));

        assertThat(DatabaseResource.asRuntime(TENANT, WRITER, "DELETE FROM document WHERE id = '" + emptied + "'"))
            .as("the emptying of the trash deletes the document").isEqualTo(1);
        assertThat(DatabaseResource.asRuntime(TENANT, WRITER, "DELETE FROM section WHERE id = '" + removed + "'"))
            .as("a remove deletes the section").isEqualTo(1);
        assertThat(orphans()).as("the fields went with their owners").isZero();

        String orphan = id();
        String orphanSection = id();
        DatabaseResource.execute(document(orphan, TENANT, VISIBLE_ID),
            field(id(), TENANT, VISIBLE_ID, orphan, null, "summary", "orphan"),
            section(orphanSection, TENANT, VISIBLE_ID, kept, "field-orphan", 2),
            field(id(), TENANT, VISIBLE_ID, null, orphanSection, "summary", "orphan"));
        DatabaseResource.asMigrator("ALTER TABLE " + TABLE + " DROP CONSTRAINT fk_machine_field_document_scope",
            "ALTER TABLE " + TABLE + " DROP CONSTRAINT fk_machine_field_section_scope");
        try {
            DatabaseResource.asRuntime(TENANT, WRITER, "DELETE FROM document WHERE id = '" + orphan + "'");
            DatabaseResource.asRuntime(TENANT, WRITER, "DELETE FROM section WHERE id = '" + orphanSection + "'");
            assertThat(orphans())
                .as("RED STATE: without the cascading keys, a field outlives the document and the section it hung on")
                .isEqualTo(2);
        } finally {
            DatabaseResource.execute("DELETE FROM " + TABLE + " WHERE written_by = '" + SchemaRows.MARK + "orphan'");
            DatabaseResource.asMigrator("ALTER TABLE " + TABLE + " ADD CONSTRAINT fk_machine_field_document_scope "
                + "FOREIGN KEY (document_id, scope_id) REFERENCES documents.document (id, scope_id) ON DELETE CASCADE",
                "ALTER TABLE " + TABLE + " ADD CONSTRAINT fk_machine_field_section_scope FOREIGN KEY (section_id, "
                    + "scope_id) REFERENCES documents.section (id, scope_id) ON DELETE CASCADE");
        }
        assertThat(orphans()).as("the keys are back").isZero();
    }

    @Test
    void an_update_reaches_no_field_of_a_scope_the_subject_does_not_see() {
        String owner = id();
        String unseen = id();
        DatabaseResource.execute(document(owner, TENANT, PRIVATE_ID),
            field(unseen, TENANT, PRIVATE_ID, owner, null, "summary", "unseen"));
        String update = "UPDATE machine_field SET model = 'schema-changed' WHERE id = '" + unseen + "'";
        assertThat(DatabaseResource.asRuntime(TENANT, WRITER, update))
            .as("an UPDATE of a field in the private scope of another member changes nothing").isZero();

        DatabaseResource.asMigrator("DROP POLICY machine_field_scope_visible_update ON " + TABLE);
        try {
            assertThat(DatabaseResource.asRuntime(TENANT, WRITER, update))
                .as("RED STATE: without the policy machine_field_scope_visible_update, an UPDATE changes a field in a "
                    + "scope the subject does not see").isEqualTo(1);
        } finally {
            restoreUpdatePolicy();
        }
        assertThat(DatabaseResource.asRuntime(TENANT, WRITER, update)).as("the policy is back in force").isZero();
    }

    @Test
    void an_update_moves_no_field_into_an_unseen_scope_or_a_scope_of_another_tenant() {
        String seen = id();
        String field = id();
        String unseen = id();
        DatabaseResource.execute(document(seen, TENANT, VISIBLE_ID), document(unseen, TENANT, PRIVATE_ID),
            field(field, TENANT, VISIBLE_ID, seen, null, "summary", "moved"));
        String intoPrivate = "UPDATE machine_field SET scope_id = '" + PRIVATE_ID + "', document_id = '" + unseen
            + "' WHERE id = '" + field + "'";
        String intoOtherTenant = "UPDATE machine_field SET scope_id = '" + OTHER_ID + "' WHERE id = '" + field + "'";
        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, intoPrivate))
            .as("an UPDATE into the private scope of another member").hasMessageContaining(REFUSED);
        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, intoOtherTenant))
            .as("an UPDATE into a scope of the other tenant").hasMessageContaining(REFUSED);

        DatabaseResource.asMigrator("DROP POLICY machine_field_scope_visible_update ON " + TABLE);
        try {
            assertThat(DatabaseResource.asRuntime(TENANT, WRITER, intoPrivate))
                .as("RED STATE: without the policy machine_field_scope_visible_update, an UPDATE moves a field into a "
                    + "scope the subject does not see").isEqualTo(1);
        } finally {
            DatabaseResource.execute("UPDATE " + TABLE + " SET scope_id = '" + VISIBLE_ID + "', document_id = '" + seen
                + "' WHERE id = '" + field + "'");
            restoreUpdatePolicy();
        }
        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, intoPrivate))
            .as("the policy is back in force").hasMessageContaining(REFUSED);
    }

    private static void restoreUpdatePolicy() {
        DatabaseResource.asMigrator("CREATE POLICY machine_field_scope_visible_update ON " + TABLE + " AS RESTRICTIVE "
            + "FOR UPDATE USING " + VISIBLE_SCOPES + " WITH CHECK " + VISIBLE_SCOPES);
    }

    /** The marked fields whose owner is gone, as the runtime role reads them. */
    private static long orphans() {
        return DatabaseResource.asRuntime(TENANT, WRITER, "SELECT count(*) FROM machine_field f WHERE f.written_by "
            + "LIKE '" + SchemaRows.MARK + "%' AND ((f.document_id IS NOT NULL AND NOT EXISTS (SELECT 1 FROM "
            + "document d WHERE d.id = f.document_id)) OR (f.section_id IS NOT NULL AND NOT EXISTS (SELECT 1 FROM "
            + "section s WHERE s.id = f.section_id)))");
    }

    /** Refused by {@code key}; red without it; refused again once it is put back as {@code definition}. */
    private static void assertCrossScopeGuard(String placed, String key, String definition, String owner) {
        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, placed))
            .as("a field of the visible scope on a " + owner + " of the locked scope").hasMessageContaining(key);

        DatabaseResource.asMigrator("ALTER TABLE " + TABLE + " DROP CONSTRAINT " + key);
        try {
            assertThat(DatabaseResource.asRuntime(TENANT, WRITER, placed))
                .as("RED STATE: without the composite key " + key + ", the database hangs a field on a " + owner
                    + " of another scope").isEqualTo(1);
        } finally {
            DatabaseResource.execute("DELETE FROM " + TABLE + " WHERE written_by LIKE '" + SchemaRows.MARK
                + "cross-%'");
            DatabaseResource.asMigrator("ALTER TABLE " + TABLE + " ADD CONSTRAINT " + key + " " + definition);
        }
        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, placed))
            .as("the composite key is back in force").hasMessageContaining(key);
    }
}
