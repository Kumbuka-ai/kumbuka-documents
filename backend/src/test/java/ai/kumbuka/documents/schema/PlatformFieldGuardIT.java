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
import static ai.kumbuka.documents.schema.SchemaRows.document;
import static ai.kumbuka.documents.schema.SchemaRows.id;
import static ai.kumbuka.documents.schema.SchemaRows.section;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The columns {@code creator} and {@code contributor} of {@code document} and
 * {@code section} (V7; the concept of the documents, section 4), as the
 * migration lays them down: additive and N-1 compatible (C18.2), so each is
 * text, nullable and without a default, and a row inserted in the form of the
 * image before V7, which names neither column, is admitted and carries
 * neither value -- no identity is filled in for it.
 *
 * <p>The columns are read from {@code information_schema} as the migrator, the
 * owner of the relations. The red state of that reading is a default planted
 * on one column in a transaction of the migrator and read in it before it is
 * rolled back. The insert runs under the runtime role, in a transaction that is
 * rolled back; its red state is a check that asks for a {@code creator},
 * added by the migrator as {@code NOT VALID} so that it holds the new row
 * alone, under which the same insert is refused, and taken away in a finally.
 * Both are observed on every build (C22.4).
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
class PlatformFieldGuardIT {

    /** Each column of V7 with its type, whether it may be null, and its default, or {@code -} for none. */
    private static final String COLUMNS = "SELECT string_agg(table_name || '.' || column_name || ' ' || data_type "
        + "|| ' ' || is_nullable || ' ' || coalesce(column_default, '-'), ', ' ORDER BY table_name, column_name) "
        + "FROM information_schema.columns WHERE table_schema = 'documents' "
        + "AND column_name IN ('creator', 'contributor')";

    private static final String AS_LAID = "document.contributor text YES -, document.creator text YES -, "
        + "section.contributor text YES -, section.creator text YES -";

    @AfterEach
    void clear() {
        SchemaRows.clear();
    }

    @Test
    void the_columns_are_nullable_text_without_a_default() throws SQLException {
        assertThat(catalogue(COLUMNS)).as("the columns of V7").isEqualTo(AS_LAID);

        assertThat(planted("ALTER TABLE documents.section ALTER COLUMN creator SET DEFAULT 'someone'", COLUMNS))
            .as("RED STATE: a default planted on section.creator is found by the reading")
            .isEqualTo("document.contributor text YES -, document.creator text YES -, "
                + "section.contributor text YES -, section.creator text YES 'someone'::text");
        assertThat(catalogue(COLUMNS)).as("the plant is rolled back, the columns are as laid again")
            .isEqualTo(AS_LAID);
    }

    @Test
    void a_row_without_the_columns_is_admitted() {
        String owner = id();
        String laid = document(owner, TENANT, VISIBLE_ID);
        assertThat(laid).as("the form of the image before V7 names neither column")
            .doesNotContain("creator").doesNotContain("contributor");
        String placed = section(id(), TENANT, VISIBLE_ID, owner, "before-v7", 1);
        assertThat(placed).doesNotContain("creator").doesNotContain("contributor");

        assertThat(DatabaseResource.asRuntime(TENANT, WRITER, laid)).as("a document without the columns")
            .isEqualTo(1);
        DatabaseResource.execute(laid);
        assertThat(DatabaseResource.asRuntime(TENANT, WRITER, placed)).as("a section without the columns")
            .isEqualTo(1);
        DatabaseResource.execute(placed);
        assertThat(DatabaseResource.asRuntime(TENANT, WRITER, "SELECT count(*) FROM document d JOIN section s ON "
            + "s.document_id = d.id WHERE d.id = '" + owner + "' AND d.creator IS NULL AND d.contributor IS NULL "
            + "AND s.creator IS NULL AND s.contributor IS NULL")).as("neither row carries a value; none is "
            + "filled in").isEqualTo(1);

        String another = section(id(), TENANT, VISIBLE_ID, owner, "before-v7-red", 2);
        DatabaseResource.asMigrator("ALTER TABLE documents.section ADD CONSTRAINT ck_schema_red_creator "
            + "CHECK (creator IS NOT NULL) NOT VALID");
        try {
            assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, another))
                .as("RED STATE: under a check that asks for a creator, the insert of the image before V7 is refused")
                .hasMessageContaining("ck_schema_red_creator");
        } finally {
            DatabaseResource.asMigrator("ALTER TABLE documents.section DROP CONSTRAINT ck_schema_red_creator");
        }
        assertThat(DatabaseResource.asRuntime(TENANT, WRITER, another)).as("the check is gone, the insert is "
            + "admitted again").isEqualTo(1);
    }

    /** Answers {@code reading} as the migrator. */
    private static String catalogue(String reading) throws SQLException {
        try (Connection connection = DatabaseResource.openAsMigrator()) {
            try {
                return SchemaRows.query(connection, reading);
            } finally {
                connection.rollback();
            }
        }
    }

    /** Plants {@code plant} as the migrator, answers {@code reading} in the same transaction, and rolls back. */
    private static String planted(String plant, String reading) throws SQLException {
        try (Connection connection = DatabaseResource.openAsMigrator()) {
            try {
                return SchemaRows.query(connection, plant, reading);
            } finally {
                connection.rollback();
            }
        }
    }
}
