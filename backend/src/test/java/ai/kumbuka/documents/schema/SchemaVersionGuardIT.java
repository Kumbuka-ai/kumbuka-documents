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
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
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
 * subject sees; {@code acyclic_from_version}, once set, is neither changed
 * nor emptied; a membership, a value and a target folder are laid down only
 * in the transaction that lays down their schema version, by the proof of
 * that transaction the database writes ({@code laid_in}) and never through a
 * temporary table of the session; the runtime role executes none of the
 * functions of V9; and a row outside the bound tenant or the visible scopes is
 * refused by the policies with the closure enabled. Observed red on every
 * build and put back (C22.4): the
 * row level security of each of the five relations switched off, the
 * restrictive policy for INSERT of each dropped, a DELETE granted on
 * {@code schema_choice_value}, the one relation of the five whose rows no
 * other row references, the trigger of acyclic dropped, the trigger that
 * closes a schema version dropped on each of its three relations, the
 * function of the closure replaced by one that reads its parents unqualified,
 * EXECUTE on that function granted to PUBLIC, the restrictive policy for
 * UPDATE of {@code field_definition} dropped, and the composite foreign key
 * of a membership, a value and a target folder to its parent dropped, under
 * which the closure refuses the row whose parent it does not find, the second
 * wall. The refusal of a DELETE on the
 * other four and of an UPDATE of the other columns is observed here without
 * a red state; {@link SchemaCatalogueGuardIT} reads the table privileges and
 * the column grants of all five back, with a red state for an UPDATE granted
 * on {@code field_definition.type} and {@code schema_version.number}. Every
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

    /** The words of the refusal of the closure of a schema version. */
    private static final String CLOSED = "is laid down only in the transaction that lays down its schema version";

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
        DatabaseResource.executeInOne(folder(rows.folder(), tenant, scope, selector),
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

        closure("DISABLE");
        try {
            scopePolicies(inserts, refusal);
        } finally {
            closure("ENABLE");
        }
    }

    /**
     * That each of {@code inserts}, one per relation, is refused by the
     * restrictive policy for INSERT of its relation, red without it. The
     * closure of a schema version is switched off around it by the caller, so
     * that the rows laid down into versions committed before reach the policy
     * and not the trigger that would refuse them first.
     */
    private static void scopePolicies(List<String> inserts, String refusal) {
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
    void a_row_of_a_schema_version_is_laid_down_only_in_the_transaction_that_lays_down_the_version()
            throws SQLException {
        Seeded fixed = seeded(TENANT, VISIBLE_ID, "schema-closed");
        String other = id();
        String elsewhere = id();
        DatabaseResource.execute(definition(other, TENANT, VISIBLE_ID, fixed.folder(), "later"),
            folder(elsewhere, TENANT, VISIBLE_ID, "schema-closed-elsewhere"));
        List<String> later = List.of(member(id(), TENANT, VISIBLE_ID, fixed.version(), other, 1),
            choice(id(), TENANT, VISIBLE_ID, fixed.member(), "closed-later", 1),
            target(id(), TENANT, VISIBLE_ID, fixed.member(), elsewhere, 1));
        List<String> children = TABLES.subList(2, 5);
        String refusal = "is laid down only in the transaction that lays down its schema version";

        for (int index = 0; index < children.size(); index++) {
            String table = children.get(index);
            String insert = later.get(index);
            assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, insert))
                .as("a row of " + table + " added to a schema version a committed transaction laid down")
                .hasMessageContaining(refusal);
            DatabaseResource.asMigrator("DROP TRIGGER " + table + "_in_its_transaction ON documents." + table);
            try {
                assertThat(DatabaseResource.asRuntime(TENANT, WRITER, insert))
                    .as("RED STATE: without the trigger " + table + "_in_its_transaction, the runtime role adds a "
                        + "row to a schema version long fixed").isEqualTo(1);
            } finally {
                DatabaseResource.asMigrator("CREATE TRIGGER " + table + "_in_its_transaction AFTER INSERT ON "
                    + "documents." + table + " FOR EACH ROW EXECUTE FUNCTION "
                    + "documents.schema_version_child_in_its_transaction()");
            }
            assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, insert))
                .as("the trigger of " + table + " is back in force").hasMessageContaining(refusal);
        }

        String version = id();
        String member = id();
        try (Connection laying = DatabaseResource.openAsRuntime(TENANT, WRITER);
             Statement statement = laying.createStatement()) {
            try {
                assertThat(statement.executeUpdate(schemaVersion(version, TENANT, VISIBLE_ID, fixed.folder(), 2)))
                    .isEqualTo(1);
                assertThat(statement.executeUpdate(member(member, TENANT, VISIBLE_ID, version, fixed.definition(), 0)))
                    .as("a membership in the transaction that lays its version down").isEqualTo(1);
                assertThat(statement.executeUpdate(choice(id(), TENANT, VISIBLE_ID, member, "closed-same", 0)))
                    .as("a value in the same transaction").isEqualTo(1);
                assertThat(statement.executeUpdate(target(id(), TENANT, VISIBLE_ID, member, fixed.folder(), 0)))
                    .as("a target folder in the same transaction").isEqualTo(1);
            } finally {
                laying.rollback();
            }
        }
    }

    @Test
    void a_row_of_a_schema_version_naming_an_absent_parent_is_refused_by_its_foreign_key() {
        Seeded fixed = seeded(TENANT, VISIBLE_ID, "schema-orphan");
        List<Orphan> cases = List.of(
            new Orphan("schema_version_field", "fk_schema_version_field_schema_version_scope",
                "schema_version_id, scope_id", "schema_version",
                member(id(), TENANT, VISIBLE_ID, id(), fixed.definition(), 1)),
            new Orphan("schema_choice_value", "fk_schema_choice_value_schema_version_field_scope",
                "schema_version_field_id, scope_id", "schema_version_field",
                choice(id(), TENANT, VISIBLE_ID, id(), "orphan", 0)),
            new Orphan("schema_target_folder", "fk_schema_target_folder_schema_version_field_scope",
                "schema_version_field_id, scope_id", "schema_version_field",
                target(id(), TENANT, VISIBLE_ID, id(), fixed.folder(), 0)));

        for (Orphan orphan : cases) {
            assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, orphan.insert()))
                .as("a row of " + orphan.child() + " naming a parent that does not exist")
                .rootCause().isInstanceOfSatisfying(SQLException.class, cause -> assertThat(cause.getSQLState())
                    .as("foreign_key_violation, the refusal of " + orphan.constraint()).isEqualTo("23503"));

            DatabaseResource.asMigrator("ALTER TABLE documents." + orphan.child() + " DROP CONSTRAINT "
                + orphan.constraint());
            try {
                assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, orphan.insert()))
                    .as("RED STATE: without " + orphan.constraint() + ", the closure refuses the row of "
                        + orphan.child() + " whose parent it does not find")
                    .rootCause().isInstanceOfSatisfying(SQLException.class, cause -> {
                        assertThat(cause.getSQLState()).as("check_violation, the refusal of the closure")
                            .isEqualTo("23514");
                        assertThat(cause.getMessage()).contains(CLOSED);
                    });
            } finally {
                DatabaseResource.asMigrator("ALTER TABLE documents." + orphan.child() + " ADD CONSTRAINT "
                    + orphan.constraint() + " FOREIGN KEY (" + orphan.columns() + ") REFERENCES documents."
                    + orphan.parent() + " (id, scope_id)");
            }
            assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, orphan.insert()))
                .as(orphan.constraint() + " is back in force")
                .rootCause().isInstanceOfSatisfying(SQLException.class, cause -> assertThat(cause.getSQLState())
                    .as("foreign_key_violation again").isEqualTo("23503"));
        }
    }

    @Test
    void a_temporary_table_of_the_session_never_stands_in_for_the_parent_of_a_row_of_a_schema_version()
            throws SQLException {
        Seeded fixed = seeded(TENANT, VISIBLE_ID, "schema-shadow");
        String other = id();
        String elsewhere = id();
        DatabaseResource.execute(definition(other, TENANT, VISIBLE_ID, fixed.folder(), "shadowed"),
            folder(elsewhere, TENANT, VISIBLE_ID, "schema-shadow-elsewhere"));
        List<Shadowed> cases = List.of(
            new Shadowed("schema_version_field", "schema_version", fixed.version(),
                member(id(), TENANT, VISIBLE_ID, fixed.version(), other, 1)),
            new Shadowed("schema_choice_value", "schema_version_field", fixed.member(),
                choice(id(), TENANT, VISIBLE_ID, fixed.member(), "shadow-later", 1)),
            new Shadowed("schema_target_folder", "schema_version_field", fixed.member(),
                target(id(), TENANT, VISIBLE_ID, fixed.member(), elsewhere, 1)));
        String closure = "documents.schema_version_child_in_its_transaction()";
        String definition = asMigratorText("SELECT pg_get_functiondef('" + closure + "'::regprocedure)");

        for (Shadowed shadowed : cases) {
            assertThatThrownBy(() -> shadowed(shadowed))
                .as("a temporary " + shadowed.parent() + " of the session, its row claiming the current transaction, "
                    + "takes no row of " + shadowed.child() + " into a schema version long fixed")
                .hasMessageContaining(CLOSED);
        }
        DatabaseResource.asMigrator("CREATE OR REPLACE FUNCTION " + closure + " RETURNS trigger LANGUAGE plpgsql "
            + "SET search_path = documents AS $$ DECLARE laid xid8; BEGIN IF TG_TABLE_NAME = 'schema_version_field' "
            + "THEN SELECT v.laid_in INTO laid FROM schema_version v WHERE v.id = NEW.schema_version_id; ELSE "
            + "SELECT m.laid_in INTO laid FROM schema_version_field m WHERE m.id = NEW.schema_version_field_id; "
            + "END IF; IF laid IS DISTINCT FROM pg_current_xact_id() THEN RAISE EXCEPTION 'closed' USING ERRCODE = "
            + "'check_violation'; END IF; RETURN NEW; END $$");
        try {
            for (Shadowed shadowed : cases) {
                assertThat(shadowed(shadowed))
                    .as("RED STATE: with the parent read unqualified, pg_temp searched first, a temporary "
                        + shadowed.parent() + " of the session takes a row of " + shadowed.child()
                        + " into a schema version long fixed").isEqualTo(1);
            }
        } finally {
            DatabaseResource.asMigrator(definition);
        }
        for (Shadowed shadowed : cases) {
            assertThatThrownBy(() -> shadowed(shadowed)).as("the qualified function is back in force")
                .hasMessageContaining(CLOSED);
        }
    }

    @Test
    void the_transaction_that_laid_a_parent_down_is_set_by_the_database_whatever_the_insert_sends()
            throws SQLException {
        Seeded fixed = seeded(TENANT, VISIBLE_ID, "schema-laid-in");
        String version = id();
        String member = id();
        try (Connection laying = DatabaseResource.openAsRuntime(TENANT, WRITER);
             Statement statement = laying.createStatement()) {
            try {
                statement.executeUpdate("INSERT INTO documents.schema_version (id, tenant_id, scope_id, folder_id, "
                    + "number, meta_schema_version, created_at, laid_in) VALUES ('" + version + "', '" + TENANT
                    + "', '" + VISIBLE_ID + "', '" + fixed.folder() + "', 2, 1, now(), '1'::xid8)");
                statement.executeUpdate("INSERT INTO documents.schema_version_field (id, tenant_id, scope_id, "
                    + "schema_version_id, field_definition_id, ordinal, required, many, description, maintained, "
                    + "resolution_obligation, laid_in) VALUES ('" + member + "', '" + TENANT + "', '" + VISIBLE_ID
                    + "', '" + version + "', '" + fixed.definition() + "', 0, false, false, NULL, 'caller', false, "
                    + "'1'::xid8)");
                for (String parent : List.of("schema_version WHERE id = '" + version,
                        "schema_version_field WHERE id = '" + member)) {
                    try (ResultSet laid = statement.executeQuery("SELECT laid_in = pg_current_xact_id(), laid_in <> "
                            + "'1'::xid8 FROM documents." + parent + "'")) {
                        assertThat(laid.next()).isTrue();
                        assertThat(laid.getBoolean(1) && laid.getBoolean(2))
                            .as("the forged transaction id sent for " + parent + "' is overwritten by the current one")
                            .isTrue();
                    }
                }
                assertThat(statement.executeUpdate(choice(id(), TENANT, VISIBLE_ID, member, "laid-in-same", 0)))
                    .as("a value of the membership in the same transaction").isEqualTo(1);
            } finally {
                laying.rollback();
            }
        }
        for (String update : List.of("UPDATE schema_version SET laid_in = pg_current_xact_id() WHERE id = '"
                + fixed.version() + "'", "UPDATE schema_version_field SET laid_in = pg_current_xact_id() WHERE id = '"
                + fixed.member() + "'")) {
            assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, update))
                .as("no caller claims a version laid down before for its own transaction: " + update)
                .hasMessageContaining("permission denied");
        }
    }

    @Test
    void a_parent_laid_down_under_a_savepoint_carries_the_transaction_that_holds_the_savepoint() throws SQLException {
        Seeded fixed = seeded(TENANT, VISIBLE_ID, "schema-savepoint");
        String version = id();
        String member = id();
        try (Connection laying = DatabaseResource.openAsRuntime(TENANT, WRITER);
             Statement statement = laying.createStatement()) {
            try {
                statement.execute("SAVEPOINT version");
                statement.executeUpdate(schemaVersion(version, TENANT, VISIBLE_ID, fixed.folder(), 2));
                statement.execute("RELEASE SAVEPOINT version");
                statement.execute("SAVEPOINT member");
                assertThat(statement.executeUpdate(member(member, TENANT, VISIBLE_ID, version, fixed.definition(), 0)))
                    .as("a membership under another savepoint of the same transaction").isEqualTo(1);
                statement.execute("RELEASE SAVEPOINT member");
                assertThat(statement.executeUpdate(target(id(), TENANT, VISIBLE_ID, member, fixed.folder(), 0)))
                    .as("a target folder after both savepoints").isEqualTo(1);
            } finally {
                laying.rollback();
            }
        }
    }

    @Test
    void the_runtime_role_executes_none_of_the_functions_of_the_schema_versions() throws SQLException {
        List<String> functions = List.of("documents.field_definition_acyclic_once()",
            "documents.schema_version_laid_in()", "documents.schema_version_child_in_its_transaction()");
        for (String function : functions) {
            assertThat(DatabaseResource.textAsRuntime(TENANT, WRITER, "SELECT has_function_privilege('"
                + DatabaseResource.RUNTIME + "', '" + function + "', 'EXECUTE')::text"))
                .as("EXECUTE on " + function + " is revoked from PUBLIC").isEqualTo("false");
        }
        DatabaseResource.asMigrator("GRANT EXECUTE ON FUNCTION " + functions.get(2) + " TO PUBLIC");
        try {
            assertThat(DatabaseResource.textAsRuntime(TENANT, WRITER, "SELECT has_function_privilege('"
                + DatabaseResource.RUNTIME + "', '" + functions.get(2) + "', 'EXECUTE')::text"))
                .as("RED STATE: granted to PUBLIC, the runtime role executes the function").isEqualTo("true");
        } finally {
            DatabaseResource.asMigrator("REVOKE EXECUTE ON FUNCTION " + functions.get(2) + " FROM PUBLIC");
        }
        Seeded fixed = seeded(TENANT, VISIBLE_ID, "schema-execute");
        try (Connection laying = DatabaseResource.openAsRuntime(TENANT, WRITER);
             Statement statement = laying.createStatement()) {
            try {
                String version = id();
                statement.executeUpdate(schemaVersion(version, TENANT, VISIBLE_ID, fixed.folder(), 2));
                assertThat(statement.executeUpdate(member(id(), TENANT, VISIBLE_ID, version, fixed.definition(), 0)))
                    .as("the triggers fire the functions all the same: a membership of the version laid down")
                    .isEqualTo(1);
            } finally {
                laying.rollback();
            }
        }
    }

    @Test
    void a_row_of_a_schema_version_outside_the_bound_tenant_or_the_visible_scopes_is_refused_by_the_policies() {
        Seeded hidden = seeded(TENANT, PRIVATE_ID, "schema-refused-private");
        Seeded foreign = seeded(OTHER_TENANT, OTHER_ID, "schema-refused-foreign");
        Seeded visible = seeded(TENANT, VISIBLE_ID, "schema-refused-unbound");
        String hiddenDefinition = id();
        String foreignDefinition = id();
        String visibleDefinition = id();
        DatabaseResource.execute(definition(hiddenDefinition, TENANT, PRIVATE_ID, hidden.folder(), "refused"),
            definition(foreignDefinition, OTHER_TENANT, OTHER_ID, foreign.folder(), "refused"),
            definition(visibleDefinition, TENANT, VISIBLE_ID, visible.folder(), "refused"));
        List<Refused> cases = List.of(
            new Refused("a parent in a scope of the tenant the subject does not see", WRITER, List.of(
                member(id(), TENANT, PRIVATE_ID, hidden.version(), hiddenDefinition, 1),
                choice(id(), TENANT, PRIVATE_ID, hidden.member(), "refused-private", 1),
                target(id(), TENANT, PRIVATE_ID, hidden.member(), visible.folder(), 1))),
            new Refused("a parent of another tenant", WRITER, List.of(
                member(id(), OTHER_TENANT, OTHER_ID, foreign.version(), foreignDefinition, 1),
                choice(id(), OTHER_TENANT, OTHER_ID, foreign.member(), "refused-foreign", 1),
                target(id(), OTHER_TENANT, OTHER_ID, foreign.member(), foreign.folder(), 1))),
            new Refused("no bound subject", "", List.of(
                member(id(), TENANT, VISIBLE_ID, visible.version(), visibleDefinition, 1),
                choice(id(), TENANT, VISIBLE_ID, visible.member(), "refused-unbound", 1),
                target(id(), TENANT, VISIBLE_ID, visible.member(), hidden.folder(), 1))));

        for (Refused refused : cases) {
            for (int index = 0; index < refused.inserts().size(); index++) {
                String insert = refused.inserts().get(index);
                String table = TABLES.get(index + 2);
                assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, refused.subject(), insert))
                    .as("a row of " + table + " with " + refused.condition() + ", the closure triggers enabled")
                    .rootCause().isInstanceOfSatisfying(SQLException.class, cause -> assertThat(cause.getSQLState())
                        .as("insufficient_privilege, the refusal of a policy").isEqualTo("42501"));
            }
        }
    }

    /** A row of {@code child} whose parent, in {@code parent} of identity {@code parentId}, a temp table shadows. */
    private record Shadowed(String child, String parent, String parentId, String insert) {
    }

    /** The rows of the three child relations a runtime session of {@code subject} lays down with {@code condition}. */
    private record Refused(String condition, String subject, List<String> inserts) {
    }

    /**
     * A row of {@code child} whose parent in {@code parent}, which the foreign
     * key {@code constraint} over {@code columns} names, does not exist.
     */
    private record Orphan(String child, String constraint, String columns, String parent, String insert) {
    }

    /**
     * In one transaction of the runtime role: a temporary table named as the
     * parent relation of {@code shadowed}, its row naming the committed parent
     * with the current transaction, then the insert of the child; rolled back.
     */
    private static long shadowed(Shadowed shadowed) throws SQLException {
        try (Connection session = DatabaseResource.openAsRuntime(TENANT, WRITER);
             Statement statement = session.createStatement()) {
            try {
                statement.execute("CREATE TEMPORARY TABLE " + shadowed.parent() + " (id uuid, tenant_id uuid, "
                    + "scope_id uuid, laid_in xid8) ON COMMIT DROP");
                statement.execute("INSERT INTO pg_temp." + shadowed.parent() + " VALUES ('" + shadowed.parentId()
                    + "', '" + TENANT + "', '" + VISIBLE_ID + "', pg_current_xact_id())");
                return statement.executeUpdate(shadowed.insert());
            } finally {
                session.rollback();
            }
        }
    }

    /** The first column of the first row {@code query} answers, as the migrator. */
    private static String asMigratorText(String query) throws SQLException {
        try (Connection migrator = DatabaseResource.openAsMigrator(); Statement statement = migrator.createStatement();
             ResultSet rows = statement.executeQuery(query)) {
            assertThat(rows.next()).isTrue();
            String text = rows.getString(1);
            migrator.rollback();
            return text;
        }
    }

    /** Switches the triggers that close a schema version off or on again, as the migrator: DISABLE or ENABLE. */
    private static void closure(String switched) {
        for (String table : TABLES.subList(2, 5)) {
            DatabaseResource.asMigrator("ALTER TABLE documents." + table + " " + switched + " TRIGGER " + table
                + "_in_its_transaction");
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
