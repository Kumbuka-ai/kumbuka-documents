/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents;

import io.quarkus.test.common.QuarkusTestResourceLifecycleManager;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Map;

/**
 * PostgreSQL 16 in a container for the service's integration tests (C22.3),
 * under the roles and grants of a deployment, with the platform's read
 * contract staged beside the service's schema. The passwords are test
 * credentials.
 *
 * <p><strong>The roles.</strong> The migrator and the runtime role are created
 * as the platform creates them, neither a superuser nor BYPASSRLS, and the
 * service migrates and runs as they do. The container's superuser stages what
 * the service must not create and is never the service.
 *
 * <p><strong>The substrate.</strong> The platform's read contract,
 * {@code platform.scope_access}, as {@code kumbuka-memory} stages it in its
 * {@code SubstrateDatabaseResource}: the base tables of the scopes and the
 * members under forced row level security, the view over them with its own
 * tenant and subject predicate, all owned by the platform's role
 * {@code kumbuka}, which is neither a superuser nor BYPASSRLS -- a view without
 * {@code security_invoker} reads its base tables with its owner's privileges,
 * so a privileged owner would void the isolation silently. The runtime role
 * holds USAGE on the schema and SELECT on the view and nothing else there; the
 * migrator holds USAGE on the schema, to name the view in the policy of V1. It
 * is a stand-in for the platform, never created by a migration of the service:
 * a consumer that created the contract it consumes could widen it.
 *
 * <p><strong>The vocabulary.</strong> The platform's second read contract,
 * {@code platform.tag_access}, as the migration
 * {@code V26__platform_tag_vocabulary.sql} of kumbuka-server lays it down: the
 * table {@code platform.tag} under forced row level security with its tenant
 * policy, its check of the form of a token and its uniqueness per scope and
 * token, and the view over it joined with {@code platform.scope_access}, both
 * owned by {@code kumbuka}. The runtime role holds SELECT on the view and
 * nothing on the table. The tests declare and withdraw tags with
 * {@link #declare}, as the platform does, past every policy.
 *
 * <p><strong>The population.</strong> In the tenant the service is bound to:
 * the visible scope, a locked one, an archived one, and a private scope of
 * another member, which the writer does not see; the writer, a second member
 * and a muted member. Which permissions of this service a caller holds is not
 * the substrate's: the tests give their callers system roles with
 * {@code @TestSecurity}. In the other tenant: one scope and its member, whom no
 * call of the bound tenant may reach.
 */
public class DatabaseResource implements QuarkusTestResourceLifecycleManager {

    /** The tenant the service is bound to in the tests. */
    public static final String TENANT = "00000000-0000-4000-8000-000000000001";

    /** The other tenant, whose rows no call and no session of {@link #TENANT} may read. */
    public static final String OTHER_TENANT = "00000000-0000-4000-8000-000000000002";

    /** The scope every member of the bound tenant sees and may write in. */
    public static final String VISIBLE = "probe-documents";
    public static final String VISIBLE_ID = "00000000-0000-4000-8000-000000000010";

    /** A scope of the bound tenant whose content is locked. */
    public static final String LOCKED = "locked-documents";
    public static final String LOCKED_ID = "00000000-0000-4000-8000-000000000011";

    /** A retired scope of the bound tenant. */
    public static final String ARCHIVED = "archived-documents";
    public static final String ARCHIVED_ID = "00000000-0000-4000-8000-000000000012";

    /** The private scope of the second member, which the writer does not see. */
    public static final String PRIVATE = "private";
    public static final String PRIVATE_ID = "00000000-0000-4000-8000-000000000013";

    /** The scope of the other tenant. */
    public static final String OTHER = "other-documents";
    public static final String OTHER_ID = "00000000-0000-4000-8000-000000000020";

    /** An active member of the bound tenant, who may write. */
    public static final String WRITER = "probe-writer";

    /** The second active member, the author of the private scope. */
    public static final String SECOND = "probe-second";

    /** A muted member; the view's write right, which muting withdraws, decides nothing in this service. */
    public static final String MUTED = "probe-muted";

    /** The system role that grants every permission of this service (platform.SystemRoles). */
    public static final String OWNER = "owner";

    /** The system role that grants the read permission of this service alone (platform.SystemRoles). */
    public static final String READER = "documents-reader";

    /** A system role of another service, which grants no permission of this one. */
    public static final String FOREIGN_ROLE = "memory-reader";

    /** The member of the other tenant. */
    public static final String OTHER_MEMBER = "other-member";

    /** The runtime role and its test password. */
    public static final String RUNTIME = "kumbuka_documents";
    static final String RUNTIME_PASSWORD = "test-only-runtime";

    /** The migrator, the owner of the schema, and its test password. */
    public static final String MIGRATOR = "documents_migrator";
    static final String MIGRATOR_PASSWORD = "test-only-migrator";

    private static PostgreSQLContainer database;

    @Override
    public Map<String, String> start() {
        database = new PostgreSQLContainer("postgres:16");
        database.start();
        execute("CREATE ROLE " + MIGRATOR + " LOGIN PASSWORD '" + MIGRATOR_PASSWORD + "' CREATEROLE NOSUPERUSER "
            + "NOBYPASSRLS", "CREATE ROLE " + RUNTIME + " LOGIN PASSWORD '" + RUNTIME_PASSWORD + "' NOSUPERUSER "
            + "NOBYPASSRLS", "GRANT CREATE ON DATABASE " + database.getDatabaseName() + " TO " + MIGRATOR);
        stageSubstrate();
        return Map.of(
            "quarkus.datasource.jdbc.url", database.getJdbcUrl(),
            "quarkus.datasource.username", RUNTIME,
            "quarkus.datasource.password", RUNTIME_PASSWORD,
            "quarkus.flyway.jdbc-url", database.getJdbcUrl(),
            "quarkus.flyway.username", MIGRATOR,
            "quarkus.flyway.password", MIGRATOR_PASSWORD,
            "documents.tenant-id", TENANT);
    }

    /** The platform's schema, its base tables, the view, the grants a deployment gives, and the population. */
    private static void stageSubstrate() {
        String policy = " USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid)"
            + " WITH CHECK (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid)";
        execute(
            "CREATE ROLE kumbuka NOLOGIN NOSUPERUSER NOBYPASSRLS",
            "CREATE SCHEMA platform AUTHORIZATION kumbuka",
            "REVOKE ALL ON SCHEMA platform FROM PUBLIC",
            "CREATE TABLE platform.scope (id uuid PRIMARY KEY, tenant_id uuid NOT NULL, slug text NOT NULL, "
                + "kind text NOT NULL, archived boolean NOT NULL DEFAULT false, locked boolean NOT NULL DEFAULT "
                + "false, created_by text)",
            "CREATE TABLE platform.user_account (id bigserial PRIMARY KEY, tenant_id uuid NOT NULL, subject text "
                + "NOT NULL, status text NOT NULL DEFAULT 'active', muted boolean NOT NULL DEFAULT false)",
            "ALTER TABLE platform.scope ENABLE ROW LEVEL SECURITY",
            "ALTER TABLE platform.scope FORCE ROW LEVEL SECURITY",
            "CREATE POLICY scope_tenant_isolation ON platform.scope" + policy,
            "ALTER TABLE platform.user_account ENABLE ROW LEVEL SECURITY",
            "ALTER TABLE platform.user_account FORCE ROW LEVEL SECURITY",
            "CREATE POLICY user_account_tenant_isolation ON platform.user_account" + policy,
            // The contract as kumbuka-memory's substrate publishes it, predicate for predicate.
            """
            CREATE VIEW platform.scope_access AS
                SELECT s.id        AS scope_id,
                       s.tenant_id AS tenant_id,
                       s.slug      AS slug,
                       s.archived  AS archived,
                       s.kind      AS kind,
                       s.locked    AS locked,
                       (NOT s.locked AND (s.kind = 'private' OR NOT ua.muted)) AS can_write
                FROM platform.scope s
                JOIN platform.user_account ua ON ua.tenant_id = s.tenant_id
                WHERE s.tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid
                  AND ua.subject  = NULLIF(current_setting('app.subject',   true), '')
                  AND ua.status   = 'active'
                  AND (s.kind <> 'private'
                       OR s.created_by IS NULL
                       OR s.created_by = NULLIF(current_setting('app.subject', true), ''))
            """,
            "ALTER TABLE platform.scope OWNER TO kumbuka",
            "ALTER TABLE platform.user_account OWNER TO kumbuka",
            "ALTER VIEW platform.scope_access OWNER TO kumbuka",
            // The vocabulary as V26 of kumbuka-server lays it down, statement for statement.
            """
            CREATE TABLE platform.tag (
                id           uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
                tenant_id    uuid        NOT NULL,
                scope_id     uuid        NOT NULL REFERENCES platform.scope(id) ON DELETE CASCADE,
                token        text        NOT NULL
                             CONSTRAINT tag_token_format CHECK (token ~ '^[a-z0-9][a-z0-9:-]{0,62}$'),
                description  text        NULL
                             CONSTRAINT tag_description_length CHECK (char_length(description) <= 500),
                status       text        NOT NULL DEFAULT 'declared'
                             CONSTRAINT tag_status_values CHECK (status IN ('declared', 'withdrawn')),
                created_by   text        NOT NULL,
                created_at   timestamptz NOT NULL DEFAULT now(),
                withdrawn_at timestamptz NULL,
                CONSTRAINT uq_tag_scope_token UNIQUE (scope_id, token)
            )
            """,
            "ALTER TABLE platform.tag ENABLE ROW LEVEL SECURITY",
            "ALTER TABLE platform.tag FORCE ROW LEVEL SECURITY",
            "CREATE POLICY tag_tenant_isolation ON platform.tag" + policy,
            """
            CREATE VIEW platform.tag_access AS
                SELECT t.id          AS tag_id,
                       t.scope_id    AS scope_id,
                       t.token       AS token,
                       t.description AS description,
                       t.status      AS status
                FROM platform.tag t
                JOIN platform.scope_access sa ON sa.scope_id = t.scope_id
            """,
            "ALTER TABLE platform.tag OWNER TO kumbuka",
            "ALTER VIEW platform.tag_access OWNER TO kumbuka",
            "GRANT USAGE ON SCHEMA platform TO " + RUNTIME,
            "GRANT SELECT ON platform.scope_access TO " + RUNTIME,
            "GRANT SELECT ON platform.tag_access TO " + RUNTIME,
            "GRANT USAGE ON SCHEMA platform TO " + MIGRATOR);
        execute(
            "INSERT INTO platform.scope (id, tenant_id, slug, kind, archived, locked, created_by) VALUES "
                + "('" + VISIBLE_ID + "', '" + TENANT + "', '" + VISIBLE + "', 'project', false, false, NULL), "
                + "('" + LOCKED_ID + "', '" + TENANT + "', '" + LOCKED + "', 'project', false, true, NULL), "
                + "('" + ARCHIVED_ID + "', '" + TENANT + "', '" + ARCHIVED + "', 'project', true, false, NULL), "
                + "('" + PRIVATE_ID + "', '" + TENANT + "', '" + PRIVATE + "', 'private', false, false, '" + SECOND
                + "'), ('" + OTHER_ID + "', '" + OTHER_TENANT + "', '" + OTHER + "', 'project', false, false, NULL)",
            "INSERT INTO platform.user_account (tenant_id, subject, muted) VALUES "
                + "('" + TENANT + "', '" + WRITER + "', false), ('" + TENANT + "', '" + SECOND + "', false), "
                + "('" + TENANT + "', '" + MUTED + "', true), ('" + OTHER_TENANT + "', '" + OTHER_MEMBER + "', false)");
    }

    /**
     * Declares the tag {@code token} in the scope {@code scopeId} of the
     * tenant {@code tenant} with {@code status}, {@code declared} or
     * {@code withdrawn}, as the platform does; where the scope declares the
     * token already, the tag takes the status. Run as the superuser, past
     * every policy.
     */
    public static void declare(String tenant, String scopeId, String token, String status) {
        execute("INSERT INTO platform.tag (tenant_id, scope_id, token, status, created_by, withdrawn_at) VALUES ('"
            + tenant + "', '" + scopeId + "', '" + token + "', '" + status + "', 'platform-steward', "
            + ("withdrawn".equals(status) ? "now()" : "NULL") + ") ON CONFLICT (scope_id, token) DO UPDATE SET "
            + "status = EXCLUDED.status, withdrawn_at = EXCLUDED.withdrawn_at");
    }

    /** Declares the tag {@code token} in the scope {@code scopeId} of the bound tenant with {@code status}. */
    public static void declare(String scopeId, String token, String status) {
        declare(TENANT, scopeId, token, status);
    }

    /** Removes the tag {@code token} from the vocabulary of the scope {@code scopeId}, past every policy. */
    public static void undeclare(String scopeId, String token) {
        execute("DELETE FROM platform.tag WHERE scope_id = '" + scopeId + "' AND token = '" + token + "'");
    }

    /**
     * Lays down, as the platform does and past every policy, a scope of kind
     * {@code project} named {@code slug} in the tenant {@code tenant}, which
     * every active member of that tenant sees, where the tenant holds no scope
     * of that name yet, and answers its technical identity: for a test that
     * reads a whole scope no other test writes in, such as its catalogue.
     */
    public static String scope(String tenant, String slug) {
        String named = "FROM platform.scope WHERE tenant_id = '" + tenant + "' AND slug = '" + slug + "'";
        try (Connection connection = DriverManager.getConnection(database.getJdbcUrl(), database.getUsername(),
                database.getPassword());
             Statement statement = connection.createStatement()) {
            statement.execute("INSERT INTO platform.scope (id, tenant_id, slug, kind) SELECT gen_random_uuid(), '"
                + tenant + "', '" + slug + "', 'project' WHERE NOT EXISTS (SELECT 1 " + named + ")");
            try (ResultSet rows = statement.executeQuery("SELECT id " + named)) {
                if (!rows.next()) {
                    throw new IllegalStateException("the scope " + slug + " was not laid down");
                }
                return rows.getString(1);
            }
        } catch (SQLException e) {
            throw new IllegalStateException("a statement of the test failed: " + e.getMessage(), e);
        }
    }

    /** Lays down a scope named {@code slug} in the bound tenant, as {@link #scope(String, String)} does. */
    public static String scope(String slug) {
        return scope(TENANT, slug);
    }

    @Override
    public void stop() {
        if (database != null) {
            database.stop();
        }
    }

    /** The number the query {@code statement} answers first, run as the superuser of the container, past every policy. */
    public static long countPastPolicies(String statement) {
        try (Connection connection = DriverManager.getConnection(database.getJdbcUrl(), database.getUsername(),
                database.getPassword());
             Statement run = connection.createStatement();
             ResultSet rows = run.executeQuery(statement)) {
            return rows.next() ? rows.getLong(1) : 0L;
        } catch (SQLException e) {
            throw new IllegalStateException("a statement of the test failed: " + e.getMessage(), e);
        }
    }

    /** Runs {@code statements} as the superuser of the container, past every policy. */
    public static void execute(String... statements) {
        run(database.getUsername(), database.getPassword(), statements);
    }

    /**
     * Runs {@code statements} as the superuser of the container, past every
     * policy, in one transaction, committed once all have run: for the rows
     * of a schema version, whose memberships, values and target folders the
     * database admits only in the transaction that lays the version down (V9).
     */
    public static void executeInOne(String... statements) {
        try (Connection connection = openAsSuperuser();
             Statement statement = connection.createStatement()) {
            for (String sql : statements) {
                statement.execute(sql);
            }
            connection.commit();
        } catch (SQLException e) {
            throw new IllegalStateException("a statement of the test failed: " + e.getMessage(), e);
        }
    }

    /**
     * A connection as the superuser of the container, outside autocommit:
     * for a test that holds a lock in a transaction of its own while the
     * service waits for it. The caller commits or rolls back and closes it.
     */
    public static Connection openAsSuperuser() {
        try {
            Connection connection = DriverManager.getConnection(database.getJdbcUrl(), database.getUsername(),
                database.getPassword());
            connection.setAutoCommit(false);
            return connection;
        } catch (SQLException e) {
            throw new IllegalStateException(e.getMessage(), e);
        }
    }

    /** Runs {@code statements} as the migrator, the owner of the service's schema. */
    public static void asMigrator(String... statements) {
        run(MIGRATOR, MIGRATOR_PASSWORD, statements);
    }

    /**
     * Runs {@code statements} as the migrator with {@code app.tenant_id} bound
     * to {@link #TENANT} for its session, so that the forced tenant policies
     * admit the rows of the bound tenant: for a test that sets a state of a
     * row past the verb that sets it -- a document in the trash, an archived
     * or a protected section --, or one no call of the content surface takes
     * away, such as the protection.
     */
    public static void asMigratorInTenant(String... statements) {
        String[] bound = new String[statements.length + 1];
        bound[0] = "SELECT set_config('app.tenant_id', '" + TENANT + "', false)";
        System.arraycopy(statements, 0, bound, 1, statements.length);
        run(MIGRATOR, MIGRATOR_PASSWORD, bound);
    }

    /**
     * Runs {@code statement} as the runtime role in one transaction, with
     * {@code app.tenant_id} and {@code app.subject} bound transaction-locally
     * where given, and answers the first column of its first row, or the count
     * of the rows it changed.
     */
    public static long asRuntime(String tenant, String subject, String statement) {
        return inRuntimeTransaction(tenant, subject, run -> {
            if (run.execute(statement)) {
                try (ResultSet rows = run.getResultSet()) {
                    return rows.next() ? rows.getLong(1) : 0L;
                }
            }
            return (long) run.getUpdateCount();
        });
    }

    /**
     * Runs the query {@code statement} as the runtime role as {@link #asRuntime}
     * does, and answers the first column of its first row as text, empty where
     * it answers no row or no value.
     */
    public static String textAsRuntime(String tenant, String subject, String statement) {
        return inRuntimeTransaction(tenant, subject, run -> {
            try (ResultSet rows = run.executeQuery(statement)) {
                return rows.next() && rows.getString(1) != null ? rows.getString(1) : "";
            }
        });
    }

    /** One step of work on a statement of the runtime role. */
    private interface RuntimeWork<T> {
        T on(Statement statement) throws SQLException;
    }

    /** Does {@code work} as the runtime role in one transaction that is rolled back, with the bindings given. */
    private static <T> T inRuntimeTransaction(String tenant, String subject, RuntimeWork<T> work) {
        try (Connection connection = DriverManager.getConnection(database.getJdbcUrl(), RUNTIME, RUNTIME_PASSWORD)) {
            connection.setAutoCommit(false);
            try (Statement bind = connection.createStatement()) {
                bind.execute("SET search_path TO documents");
                if (!tenant.isEmpty()) {
                    bind.execute("SELECT set_config('app.tenant_id', '" + tenant + "', true)");
                }
                if (!subject.isEmpty()) {
                    bind.execute("SELECT set_config('app.subject', '" + subject + "', true)");
                }
            }
            T answer;
            try (Statement run = connection.createStatement()) {
                answer = work.on(run);
            }
            connection.rollback();
            return answer;
        } catch (SQLException e) {
            throw new IllegalStateException(e.getMessage(), e);
        }
    }

    /**
     * A connection as the runtime role, outside autocommit, with
     * {@code app.tenant_id} and {@code app.subject} bound for its first
     * transaction: for a test that holds a transaction open beside a call of
     * the service, such as a row lock. The caller closes it.
     */
    public static Connection openAsRuntime(String tenant, String subject) {
        try {
            Connection connection = DriverManager.getConnection(database.getJdbcUrl(), RUNTIME, RUNTIME_PASSWORD);
            connection.setAutoCommit(false);
            try (Statement bind = connection.createStatement()) {
                bind.execute("SET search_path TO documents");
                bind.execute("SELECT set_config('app.tenant_id', '" + tenant + "', true)");
                bind.execute("SELECT set_config('app.subject', '" + subject + "', true)");
            }
            return connection;
        } catch (SQLException e) {
            throw new IllegalStateException(e.getMessage(), e);
        }
    }

    /**
     * A connection as the migrator, the owner of the service's schema, outside
     * autocommit and without a binding: for a test that reads the catalogue, or
     * plants an object in a transaction it rolls back, so that nothing of the
     * plant outlives the test. The caller closes it.
     */
    public static Connection openAsMigrator() {
        try {
            Connection connection = DriverManager.getConnection(database.getJdbcUrl(), MIGRATOR, MIGRATOR_PASSWORD);
            connection.setAutoCommit(false);
            return connection;
        } catch (SQLException e) {
            throw new IllegalStateException(e.getMessage(), e);
        }
    }

    private static void run(String user, String password, String... statements) {
        try (Connection connection = DriverManager.getConnection(database.getJdbcUrl(), user, password);
             Statement statement = connection.createStatement()) {
            for (String sql : statements) {
                statement.execute(sql);
            }
        } catch (SQLException e) {
            throw new IllegalStateException("a statement of the test failed: " + e.getMessage(), e);
        }
    }
}
