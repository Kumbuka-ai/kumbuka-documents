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
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Map;

/**
 * PostgreSQL 16 in a container for the service's integration tests (C22.3),
 * under the roles and grants of a deployment: the migrator and the runtime role
 * are created as the platform creates them, neither a superuser, and the
 * service migrates and runs as they do. The passwords are test credentials.
 */
public class DatabaseResource implements QuarkusTestResourceLifecycleManager {

    /** The tenant the service is bound to in the tests. */
    public static final String TENANT = "00000000-0000-4000-8000-000000000001";

    private static PostgreSQLContainer database;

    @Override
    public Map<String, String> start() {
        database = new PostgreSQLContainer("postgres:16");
        database.start();
        execute("CREATE ROLE documents_migrator LOGIN PASSWORD 'test-only-migrator' CREATEROLE NOSUPERUSER "
            + "NOBYPASSRLS", "CREATE ROLE kumbuka_documents LOGIN PASSWORD 'test-only-runtime' NOSUPERUSER NOBYPASSRLS",
            "GRANT CREATE ON DATABASE " + database.getDatabaseName() + " TO documents_migrator");
        return Map.of(
            "quarkus.datasource.jdbc.url", database.getJdbcUrl(),
            "quarkus.datasource.username", "kumbuka_documents",
            "quarkus.datasource.password", "test-only-runtime",
            "quarkus.flyway.jdbc-url", database.getJdbcUrl(),
            "quarkus.flyway.username", "documents_migrator",
            "quarkus.flyway.password", "test-only-migrator",
            "documents.tenant-id", TENANT);
    }

    @Override
    public void stop() {
        if (database != null) {
            database.stop();
        }
    }

    /** Runs {@code statements} as the superuser of the container, past every policy. */
    public static void execute(String... statements) {
        try (Connection connection = DriverManager.getConnection(database.getJdbcUrl(), database.getUsername(),
                database.getPassword()); Statement statement = connection.createStatement()) {
            for (String sql : statements) {
                statement.execute(sql);
            }
        } catch (SQLException e) {
            throw new IllegalStateException("a statement of the test failed", e);
        }
    }
}
