/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.architecture;

import ai.kumbuka.documents.DatabaseResource;
import ai.kumbuka.documents.WithoutRealm;
import ai.kumbuka.documents.platform.CallerPermissions;
import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import io.quarkus.test.security.TestSecurity;
import io.restassured.response.Response;
import org.junit.jupiter.api.Test;

import static ai.kumbuka.documents.DatabaseResource.ARCHIVED;
import static ai.kumbuka.documents.DatabaseResource.ARCHIVED_ID;
import static ai.kumbuka.documents.DatabaseResource.LOCKED;
import static ai.kumbuka.documents.DatabaseResource.LOCKED_ID;
import static ai.kumbuka.documents.DatabaseResource.TENANT;
import static ai.kumbuka.documents.DatabaseResource.VISIBLE;
import static ai.kumbuka.documents.DatabaseResource.VISIBLE_ID;
import static ai.kumbuka.documents.DatabaseResource.WRITER;
import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The guards of a write (REA-0001 S2, S4): a locked or a retired scope takes no
 * document, decided after the permission and read from the platform's read
 * contract on every write; and the database holds one document per address,
 * whatever the application does. Each guard is observed red on every build:
 * the scope is unlocked or brought back, or the constraint dropped, for the one
 * call, the same call then succeeds, and the guard is put back.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
class WriteGuardIT {

    @Test
    void a_write_to_a_locked_scope_is_refused_with_scope_locked() {
        assertThat(create(LOCKED, "guard-locked").jsonPath().getString("reason")).isEqualTo("SCOPE_LOCKED");

        DatabaseResource.execute("UPDATE platform.scope SET locked = false WHERE id = '" + LOCKED_ID + "'");
        try {
            assertThat(create(LOCKED, "guard-locked").statusCode())
                .as("RED STATE: the lock taken off, the same write is laid down").isEqualTo(201);
        } finally {
            DatabaseResource.execute("UPDATE platform.scope SET locked = true WHERE id = '" + LOCKED_ID + "'");
        }
        assertThat(create(LOCKED, "guard-locked-again").jsonPath().getString("reason")).isEqualTo("SCOPE_LOCKED");
    }

    @Test
    void a_write_to_an_archived_scope_is_refused_with_scope_locked() {
        Response refused = create(ARCHIVED, "guard-archived");
        assertThat(refused.statusCode()).as(refused.asString()).isEqualTo(409);
        assertThat(refused.jsonPath().getString("reason")).isEqualTo("SCOPE_LOCKED");

        DatabaseResource.execute("UPDATE platform.scope SET archived = false WHERE id = '" + ARCHIVED_ID + "'");
        try {
            assertThat(create(ARCHIVED, "guard-archived").statusCode())
                .as("RED STATE: the scope brought back from retirement, the same write is laid down").isEqualTo(201);
        } finally {
            DatabaseResource.execute("UPDATE platform.scope SET archived = true WHERE id = '" + ARCHIVED_ID + "'");
        }
    }

    @Test
    void the_database_holds_one_document_per_address() {
        assertThat(create(VISIBLE, "guard-unique").statusCode()).isEqualTo(201);
        String duplicate = "INSERT INTO document (id, tenant_id, scope_id, folder, slug, title, purpose, language, "
            + "existence, version, conflict_token, created_at, updated_at) VALUES (gen_random_uuid(), '" + TENANT
            + "', '" + VISIBLE_ID + "', 'default', 'guard-unique', 't', 'p', 'en', 'live', 1, "
            + "'2026-12-14T06:00:00Z', '2026-12-14T06:00:00Z', '2026-12-14T06:00:00Z')";

        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, duplicate))
            .as("a second document at an occupied address, past the application")
            .hasMessageContaining("uq_document_address");

        DatabaseResource.asMigrator("ALTER TABLE documents.document DROP CONSTRAINT uq_document_address");
        try {
            assertThat(DatabaseResource.asRuntime(TENANT, WRITER, duplicate))
                .as("RED STATE: without uq_document_address, the database takes a second document at the address")
                .isEqualTo(1);
        } finally {
            DatabaseResource.asMigrator("ALTER TABLE documents.document ADD CONSTRAINT uq_document_address "
                + "UNIQUE (tenant_id, scope_id, folder, slug)");
        }
        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, duplicate))
            .as("the constraint is back in force").hasMessageContaining("uq_document_address");
    }

    private static Response create(String scope, String slug) {
        return given().contentType("application/json").body("{\"slug\":\"" + slug + "\",\"fields\":{\"title\":"
            + "\"t\",\"purpose\":\"p\",\"language\":\"en\"}}").post("/api/" + scope + "/default");
    }
}
