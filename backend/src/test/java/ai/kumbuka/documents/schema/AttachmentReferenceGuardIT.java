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
import static ai.kumbuka.documents.schema.SchemaRows.digest;
import static ai.kumbuka.documents.schema.SchemaRows.document;
import static ai.kumbuka.documents.schema.SchemaRows.id;
import static ai.kumbuka.documents.schema.SchemaRows.reference;
import static ai.kumbuka.documents.schema.SchemaRows.section;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The invariants of the attachment reference that the database holds under
 * the runtime role (V4; the data model of both editions, class
 * AttachmentReference; the concept of sections, declarations and edges,
 * section 21; REA-0001 S3): no section in another scope than the reference;
 * the kinds image and file and never export; a digest of exactly 64 lower-case
 * hexadecimal digits; a section names an object once.
 *
 * <p>Every test lays any rows it needs down as the superuser, runs the
 * statement it judges under the runtime role and observes the database refuse
 * it, takes the one protection away as the migrator, observes the same
 * statement succeed under the runtime role, and puts the protection back in a
 * finally and observes it in force again (C22.4).
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
class AttachmentReferenceGuardIT {

    private static final String TABLE = "documents.attachment_reference";

    @AfterEach
    void clear() {
        SchemaRows.clear();
    }

    @Test
    void a_reference_from_a_section_of_another_scope_is_refused() {
        String foreign = id();
        String held = id();
        DatabaseResource.execute(document(foreign, TENANT, LOCKED_ID),
            section(held, TENANT, LOCKED_ID, foreign, "reference-cross-section", 1));
        String key = "fk_attachment_reference_section_scope";
        String placed = reference(id(), TENANT, VISIBLE_ID, held, "'image'", digest('a'));

        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, placed))
            .as("a reference of the visible scope from a section of the locked scope").hasMessageContaining(key);

        DatabaseResource.asMigrator("ALTER TABLE " + TABLE + " DROP CONSTRAINT " + key);
        try {
            assertThat(DatabaseResource.asRuntime(TENANT, WRITER, placed))
                .as("RED STATE: without the composite key " + key + ", the database indexes a reference of a "
                    + "section of another scope").isEqualTo(1);
        } finally {
            DatabaseResource.asMigrator("ALTER TABLE " + TABLE + " ADD CONSTRAINT " + key + " FOREIGN KEY "
                + "(section_id, scope_id) REFERENCES documents.section (id, scope_id) ON DELETE CASCADE");
        }
        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, placed))
            .as("the composite key is back in force").hasMessageContaining(key);
    }

    @Test
    void the_kind_export_never_lies_in_the_index() {
        String held = heldSection("reference-kind");
        for (String kind : new String[] {"image", "file"}) {
            assertThat(DatabaseResource.asRuntime(TENANT, WRITER, reference(id(), TENANT, VISIBLE_ID, held,
                    "'" + kind + "'", digest('b'))))
                .as("a reference of the kind " + kind).isEqualTo(1);
        }
        String export = reference(id(), TENANT, VISIBLE_ID, held, "'export'", digest('b'));
        String name = "ck_attachment_reference_kind";

        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, export))
            .as("a reference of the kind export").hasMessageContaining(name);

        DatabaseResource.asMigrator("ALTER TABLE " + TABLE + " DROP CONSTRAINT " + name);
        try {
            assertThat(DatabaseResource.asRuntime(TENANT, WRITER, export))
                .as("RED STATE: without " + name + ", an export archive lies in the reference index").isEqualTo(1);
        } finally {
            DatabaseResource.asMigrator("ALTER TABLE " + TABLE + " ADD CONSTRAINT " + name + " "
                + "CHECK (kind IN ('image', 'file'))");
        }
        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, export))
            .as("the kind is checked again").hasMessageContaining(name);
    }

    @Test
    void a_digest_is_64_lower_case_hexadecimal_digits() {
        String held = heldSection("reference-digest");
        String upper = reference(id(), TENANT, VISIBLE_ID, held, "'file'", "'" + "C".repeat(64) + "'");
        String shorter = reference(id(), TENANT, VISIBLE_ID, held, "'file'", "'" + "c".repeat(63) + "'");
        String longer = reference(id(), TENANT, VISIBLE_ID, held, "'file'", "'" + "c".repeat(65) + "'");
        String name = "ck_attachment_reference_sha256";

        assertThat(DatabaseResource.asRuntime(TENANT, WRITER, reference(id(), TENANT, VISIBLE_ID, held, "'file'",
                "'0123456789abcdef" + "0".repeat(48) + "'")))
            .as("a digest of 64 lower-case hexadecimal digits").isEqualTo(1);
        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, upper))
            .as("a digest in upper case").hasMessageContaining(name);
        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, shorter))
            .as("a digest of 63 digits").hasMessageContaining(name);
        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, longer))
            .as("a digest of 65 digits").hasMessageContaining(name);

        DatabaseResource.asMigrator("ALTER TABLE " + TABLE + " DROP CONSTRAINT " + name);
        try {
            assertThat(DatabaseResource.asRuntime(TENANT, WRITER, upper))
                .as("RED STATE: without " + name + ", the index holds a digest in upper case").isEqualTo(1);
            assertThat(DatabaseResource.asRuntime(TENANT, WRITER, shorter))
                .as("RED STATE: without " + name + ", the index holds a digest of 63 digits").isEqualTo(1);
            assertThat(DatabaseResource.asRuntime(TENANT, WRITER, longer))
                .as("RED STATE: without " + name + ", the index holds a digest of 65 digits").isEqualTo(1);
        } finally {
            DatabaseResource.asMigrator("ALTER TABLE " + TABLE + " ADD CONSTRAINT " + name + " "
                + "CHECK (sha256 ~ '^[0-9a-f]{64}$')");
        }
        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, upper))
            .as("the form is checked again, upper case").hasMessageContaining(name);
        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, shorter))
            .as("the form is checked again, 63 digits").hasMessageContaining(name);
        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, longer))
            .as("the form is checked again, 65 digits").hasMessageContaining(name);
    }

    @Test
    void a_section_names_an_object_once() {
        String held = heldSection("reference-once");
        DatabaseResource.execute(reference(id(), TENANT, VISIBLE_ID, held, "'image'", digest('d')));
        String again = reference(id(), TENANT, VISIBLE_ID, held, "'image'", digest('d'));
        String name = "uq_attachment_reference_section_object";

        assertThat(DatabaseResource.asRuntime(TENANT, WRITER, reference(id(), TENANT, VISIBLE_ID, held, "'file'",
                digest('d'))))
            .as("the same digest as another kind is another object").isEqualTo(1);
        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, again))
            .as("the same reference a second time").hasMessageContaining(name);

        DatabaseResource.asMigrator("ALTER TABLE " + TABLE + " DROP CONSTRAINT " + name);
        try {
            assertThat(DatabaseResource.asRuntime(TENANT, WRITER, again))
                .as("RED STATE: without " + name + ", a section names one object twice").isEqualTo(1);
        } finally {
            DatabaseResource.asMigrator("ALTER TABLE " + TABLE + " ADD CONSTRAINT " + name + " "
                + "UNIQUE (section_id, kind, sha256)");
        }
        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, again))
            .as("the reference is unique again").hasMessageContaining(name);
    }

    /** A document and a section of the visible scope, laid down as the superuser; answers the section. */
    private static String heldSection(String slug) {
        String owner = id();
        String held = id();
        DatabaseResource.execute(document(owner, TENANT, VISIBLE_ID), section(held, TENANT, VISIBLE_ID, owner, slug,
            1));
        return held;
    }
}
