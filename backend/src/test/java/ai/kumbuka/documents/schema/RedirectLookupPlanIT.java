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
import java.util.ArrayList;
import java.util.List;

import static ai.kumbuka.documents.DatabaseResource.TENANT;
import static ai.kumbuka.documents.DatabaseResource.VISIBLE_ID;
import static ai.kumbuka.documents.DatabaseResource.WRITER;
import static ai.kumbuka.documents.schema.SchemaRows.id;
import static ai.kumbuka.documents.schema.SchemaRows.redirect;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * A measurement, not a guard: the plan of the lookup of former addresses,
 * the statement the ORM issues for {@code DocumentRepository.redirects} --
 * the columns of the redirect, bound to the tenant by the ORM and the policy,
 * to the scope, and to a list of former addresses -- under the runtime role.
 * On a table of a few rows the planner prefers a sequential scan, so the plan
 * is read twice: as the planner chooses it, and with sequential scans priced
 * out, where the statement has to show that {@code uq_redirect_former_address}
 * (tenant, scope, former address) serves it. Both plans are written to the
 * test's output.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
class RedirectLookupPlanIT {

    @AfterEach
    void clear() {
        SchemaRows.clear();
    }

    @Test
    void the_lookup_of_former_addresses_is_served_by_the_unique_index_of_the_former_address() throws SQLException {
        DatabaseResource.execute(redirect(id(), TENANT, VISIBLE_ID, "default/plan-a", "default/plan-b"),
            redirect(id(), TENANT, VISIBLE_ID, "default/plan-c", "default/plan-d"));
        String lookup = "EXPLAIN SELECT r.id, r.current_address, r.former_address, r.scope_id, r.tenant_id FROM "
            + "redirect r WHERE r.tenant_id = '" + TENANT + "' AND r.scope_id = '" + VISIBLE_ID + "' AND "
            + "r.former_address IN ('" + SchemaRows.MARK + "default/plan-a', '" + SchemaRows.MARK
            + "default/plan-x')";

        try (Connection connection = DatabaseResource.openAsRuntime(TENANT, WRITER)) {
            String chosen = plan(connection, lookup);
            try (Statement price = connection.createStatement()) {
                price.execute("SET LOCAL enable_seqscan = off");
            }
            String indexed = plan(connection, lookup);
            connection.rollback();
            System.out.println("The plan of the lookup of former addresses, as chosen:\n" + chosen
                + "\nwith sequential scans priced out:\n" + indexed);
            assertThat(indexed).as(indexed).contains("uq_redirect_former_address");
        }
    }

    private static String plan(Connection connection, String explain) throws SQLException {
        List<String> lines = new ArrayList<>();
        try (Statement statement = connection.createStatement(); ResultSet rows = statement.executeQuery(explain)) {
            while (rows.next()) {
                lines.add(rows.getString(1));
            }
        }
        assertThat(lines).as("a plan").isNotEmpty();
        return String.join("\n", lines);
    }
}
