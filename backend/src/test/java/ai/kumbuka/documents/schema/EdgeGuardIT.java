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
import static ai.kumbuka.documents.schema.SchemaRows.definition;
import static ai.kumbuka.documents.schema.SchemaRows.document;
import static ai.kumbuka.documents.schema.SchemaRows.edge;
import static ai.kumbuka.documents.schema.SchemaRows.folder;
import static ai.kumbuka.documents.schema.SchemaRows.id;
import static ai.kumbuka.documents.schema.SchemaRows.schemaVersion;
import static ai.kumbuka.documents.schema.SchemaRows.section;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The invariants of the edge that the database holds under the runtime role
 * (V4; the data model of both editions, sections 1 and 4, "Exactly one owner";
 * the concept of sections, declarations and edges, section 5; REA-0001 S3):
 * exactly one source, a document or a section, never none and never both; no
 * source in another scope than the edge; exactly one origin, a prose reference
 * without a field definition or a declared field with one; no field
 * definition of another scope than the edge (V11), and so none of another
 * scope than the source of the edge; and the three states of an edge.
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
class EdgeGuardIT {

    private static final String TABLE = "documents.edge";

    @AfterEach
    void clear() {
        SchemaRows.clear();
    }

    @Test
    void an_edge_has_exactly_one_source() {
        String source = id();
        String held = id();
        DatabaseResource.execute(document(source, TENANT, VISIBLE_ID),
            section(held, TENANT, VISIBLE_ID, source, "edge-source", 1));
        String none = edge(id(), TENANT, VISIBLE_ID, null, null, "no-source");
        String both = edge(id(), TENANT, VISIBLE_ID, source, held, "both-sources");

        assertThat(DatabaseResource.asRuntime(TENANT, WRITER, edge(id(), TENANT, VISIBLE_ID, source, null, "doc")))
            .as("an edge from a document").isEqualTo(1);
        assertThat(DatabaseResource.asRuntime(TENANT, WRITER, edge(id(), TENANT, VISIBLE_ID, null, held, "sec")))
            .as("an edge from a section").isEqualTo(1);
        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, none))
            .as("an edge without a source").hasMessageContaining("ck_edge_one_source");
        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, both))
            .as("an edge from a document and a section at once").hasMessageContaining("ck_edge_one_source");

        DatabaseResource.asMigrator("ALTER TABLE " + TABLE + " DROP CONSTRAINT ck_edge_one_source");
        try {
            assertThat(DatabaseResource.asRuntime(TENANT, WRITER, none))
                .as("RED STATE: without ck_edge_one_source, the database lays down an edge that starts nowhere")
                .isEqualTo(1);
            assertThat(DatabaseResource.asRuntime(TENANT, WRITER, both))
                .as("RED STATE: without ck_edge_one_source, the database lays down an edge with two sources")
                .isEqualTo(1);
        } finally {
            DatabaseResource.asMigrator("ALTER TABLE " + TABLE + " ADD CONSTRAINT ck_edge_one_source "
                + "CHECK (num_nonnulls(document_id, section_id) = 1)");
        }
        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, none))
            .as("the check is back in force, no source").hasMessageContaining("ck_edge_one_source");
        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, both))
            .as("the check is back in force, two sources").hasMessageContaining("ck_edge_one_source");
    }

    @Test
    void an_edge_from_a_document_of_another_scope_is_refused() {
        String foreign = id();
        DatabaseResource.execute(document(foreign, TENANT, LOCKED_ID));
        String placed = edge(id(), TENANT, VISIBLE_ID, foreign, null, "cross-document");

        assertCrossScopeGuard(placed, "fk_edge_document_scope", "FOREIGN KEY (document_id, scope_id) "
            + "REFERENCES documents.document (id, scope_id) ON DELETE CASCADE", "document");
    }

    @Test
    void an_edge_from_a_section_of_another_scope_is_refused() {
        String foreign = id();
        String held = id();
        DatabaseResource.execute(document(foreign, TENANT, LOCKED_ID),
            section(held, TENANT, LOCKED_ID, foreign, "edge-cross-section", 1));
        String placed = edge(id(), TENANT, VISIBLE_ID, null, held, "cross-section");

        assertCrossScopeGuard(placed, "fk_edge_section_scope", "FOREIGN KEY (section_id, scope_id) "
            + "REFERENCES documents.section (id, scope_id) ON DELETE CASCADE", "section");
    }

    @Test
    void an_edge_has_exactly_one_origin() {
        String source = id();
        DatabaseResource.execute(document(source, TENANT, VISIBLE_ID));
        String definition = "'" + definitionIn(VISIBLE_ID, "schema-edge-origin") + "'";
        String proseWithField = edge(id(), TENANT, VISIBLE_ID, source, null, "'prose'", definition, "'resolved'",
            "prose-with-field");
        String fieldWithout = edge(id(), TENANT, VISIBLE_ID, source, null, "'field'", "NULL", "'resolved'",
            "field-without-definition");

        assertThat(DatabaseResource.asRuntime(TENANT, WRITER, edge(id(), TENANT, VISIBLE_ID, source, null, "'prose'",
                "NULL", "'resolved'", "prose")))
            .as("a prose reference without a field definition").isEqualTo(1);
        assertThat(DatabaseResource.asRuntime(TENANT, WRITER, edge(id(), TENANT, VISIBLE_ID, source, null, "'field'",
                definition, "'resolved'", "field")))
            .as("a declared field with its definition").isEqualTo(1);
        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, proseWithField))
            .as("a prose reference that names a field definition").hasMessageContaining("ck_edge_one_origin");
        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, fieldWithout))
            .as("a declared field without its definition").hasMessageContaining("ck_edge_one_origin");

        DatabaseResource.asMigrator("ALTER TABLE " + TABLE + " DROP CONSTRAINT ck_edge_one_origin");
        try {
            assertThat(DatabaseResource.asRuntime(TENANT, WRITER, proseWithField))
                .as("RED STATE: without ck_edge_one_origin, an edge is a prose reference and a field at once")
                .isEqualTo(1);
            assertThat(DatabaseResource.asRuntime(TENANT, WRITER, fieldWithout))
                .as("RED STATE: without ck_edge_one_origin, an edge is a field of no definition").isEqualTo(1);
        } finally {
            DatabaseResource.asMigrator("ALTER TABLE " + TABLE + " ADD CONSTRAINT ck_edge_one_origin "
                + "CHECK ((origin = 'field') = (field_definition_id IS NOT NULL))");
        }
        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, proseWithField))
            .as("the check is back in force, prose with a field").hasMessageContaining("ck_edge_one_origin");
        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, fieldWithout))
            .as("the check is back in force, a field without one").hasMessageContaining("ck_edge_one_origin");
    }

    @Test
    void an_edge_whose_field_definition_belongs_to_another_scope_is_refused() {
        String source = id();
        DatabaseResource.execute(document(source, TENANT, VISIBLE_ID));
        String own = definitionIn(VISIBLE_ID, "schema-edge-own");
        String foreign = definitionIn(LOCKED_ID, "schema-edge-foreign");
        assertThat(DatabaseResource.asRuntime(TENANT, WRITER, edge(id(), TENANT, VISIBLE_ID, source, null, "'field'",
                "'" + own + "'", "'unresolved'", "field-of-own-scope")))
            .as("an edge of a field of the scope of its source").isEqualTo(1);
        String placed = edge(id(), TENANT, VISIBLE_ID, source, null, "'field'", "'" + foreign + "'", "'unresolved'",
            "field-of-other-scope");

        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, placed))
            .as("an edge of the visible scope naming a field definition of the locked scope")
            .hasMessageContaining("fk_edge_field_definition_scope");

        DatabaseResource.asMigrator("ALTER TABLE " + TABLE + " DROP CONSTRAINT fk_edge_field_definition_scope");
        try {
            assertThat(DatabaseResource.asRuntime(TENANT, WRITER, placed))
                .as("RED STATE: without fk_edge_field_definition_scope, the database lays down an edge whose field "
                    + "definition lies in another scope").isEqualTo(1);
            DatabaseResource.execute("DELETE FROM documents.edge WHERE field_definition_id = '" + foreign + "'");
        } finally {
            DatabaseResource.asMigrator("ALTER TABLE " + TABLE + " ADD CONSTRAINT fk_edge_field_definition_scope "
                + "FOREIGN KEY (field_definition_id, scope_id) REFERENCES documents.field_definition (id, scope_id)");
        }
        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, placed))
            .as("the composite key is back in force").hasMessageContaining("fk_edge_field_definition_scope");
    }

    @Test
    void an_unknown_origin_is_refused() {
        String source = id();
        DatabaseResource.execute(document(source, TENANT, VISIBLE_ID));
        String unknown = edge(id(), TENANT, VISIBLE_ID, source, null, "'link'", "NULL", "'resolved'", "unknown-origin");

        assertCheck(unknown, "ck_edge_origin", "CHECK (origin IN ('prose', 'field'))", "an origin other than prose "
            + "and field");
    }

    @Test
    void an_unknown_edge_state_is_refused() {
        String source = id();
        DatabaseResource.execute(document(source, TENANT, VISIBLE_ID));
        for (String state : new String[] {"resolved", "unresolved", "cross-service-unchecked"}) {
            assertThat(DatabaseResource.asRuntime(TENANT, WRITER, edge(id(), TENANT, VISIBLE_ID, source, null,
                    "'prose'", "NULL", "'" + state + "'", state)))
                .as("the edge state " + state).isEqualTo(1);
        }
        String unknown = edge(id(), TENANT, VISIBLE_ID, source, null, "'prose'", "NULL", "'dangling'",
            "unknown-state");

        assertCheck(unknown, "ck_edge_state", "CHECK (state IN ('resolved', 'unresolved', "
            + "'cross-service-unchecked'))", "a state other than resolved, unresolved and cross-service-unchecked");
    }

    /**
     * Lays down, as the superuser, a folder {@code selector} of the scope
     * {@code scope} with its first schema version and one field definition of
     * it; answers the identity of the definition.
     */
    private static String definitionIn(String scope, String selector) {
        String folder = id();
        String definition = id();
        DatabaseResource.executeInOne(folder(folder, TENANT, scope, selector),
            schemaVersion(id(), TENANT, scope, folder, 1), definition(definition, TENANT, scope, folder, "link"));
        return definition;
    }

    /** {@code insert} is refused by the check {@code name}; red without it; refused again once it is back. */
    private static void assertCheck(String insert, String name, String definition, String what) {
        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, insert))
            .as("an edge with " + what).hasMessageContaining(name);

        DatabaseResource.asMigrator("ALTER TABLE " + TABLE + " DROP CONSTRAINT " + name);
        try {
            assertThat(DatabaseResource.asRuntime(TENANT, WRITER, insert))
                .as("RED STATE: without " + name + ", the database lays down an edge with " + what).isEqualTo(1);
        } finally {
            DatabaseResource.asMigrator("ALTER TABLE " + TABLE + " ADD CONSTRAINT " + name + " " + definition);
        }
        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, insert))
            .as("the check " + name + " is back in force").hasMessageContaining(name);
    }

    /** Refused by {@code key}; red without it; refused again once it is put back as {@code definition}. */
    private static void assertCrossScopeGuard(String placed, String key, String definition, String source) {
        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, placed))
            .as("an edge of the visible scope from a " + source + " of the locked scope").hasMessageContaining(key);

        DatabaseResource.asMigrator("ALTER TABLE " + TABLE + " DROP CONSTRAINT " + key);
        try {
            assertThat(DatabaseResource.asRuntime(TENANT, WRITER, placed))
                .as("RED STATE: without the composite key " + key + ", the database lays down an edge whose "
                    + source + " lies in another scope").isEqualTo(1);
        } finally {
            DatabaseResource.asMigrator("ALTER TABLE " + TABLE + " ADD CONSTRAINT " + key + " " + definition);
        }
        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, placed))
            .as("the composite key is back in force").hasMessageContaining(key);
    }
}
