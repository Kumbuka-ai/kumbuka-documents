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
import static ai.kumbuka.documents.schema.SchemaRows.id;
import static ai.kumbuka.documents.schema.SchemaRows.redirect;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The invariants of the redirect that the database holds under the runtime
 * role (V4; the data model of both editions, class Redirect; the concept of
 * sections, declarations and edges, section 13): a former address is held once
 * per scope, and the same former address in another scope is another
 * redirect; a redirect leads to another address than its own. That the current
 * address is no former address itself and that a former address is never given
 * to a new object are held by the verbs move and create, not by the database,
 * and are not judged here.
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
class RedirectGuardIT {

    private static final String TABLE = "documents.redirect";

    @AfterEach
    void clear() {
        SchemaRows.clear();
    }

    @Test
    void a_former_address_is_held_once_per_scope() {
        DatabaseResource.execute(redirect(id(), TENANT, VISIBLE_ID, "default/moved", "default/first"));
        String second = redirect(id(), TENANT, VISIBLE_ID, "default/moved", "default/second");
        String name = "uq_redirect_former_address";

        assertThat(DatabaseResource.asRuntime(TENANT, WRITER, redirect(id(), TENANT, LOCKED_ID, "default/moved",
                "default/elsewhere")))
            .as("the same former address in another scope").isEqualTo(1);
        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, second))
            .as("a second redirect from the same former address in the scope").hasMessageContaining(name);

        DatabaseResource.asMigrator("ALTER TABLE " + TABLE + " DROP CONSTRAINT " + name);
        try {
            assertThat(DatabaseResource.asRuntime(TENANT, WRITER, second))
                .as("RED STATE: without " + name + ", one former address of a scope leads to two places")
                .isEqualTo(1);
        } finally {
            DatabaseResource.asMigrator("ALTER TABLE " + TABLE + " ADD CONSTRAINT " + name + " "
                + "UNIQUE (tenant_id, scope_id, former_address)");
        }
        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, second))
            .as("the former address is unique again").hasMessageContaining(name);
    }

    @Test
    void a_redirect_onto_its_own_address_is_refused() {
        String loop = redirect(id(), TENANT, VISIBLE_ID, "default/same", "default/same");
        String name = "ck_redirect_moves";

        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, loop))
            .as("a redirect whose current address is its former address").hasMessageContaining(name);

        DatabaseResource.asMigrator("ALTER TABLE " + TABLE + " DROP CONSTRAINT " + name);
        try {
            assertThat(DatabaseResource.asRuntime(TENANT, WRITER, loop))
                .as("RED STATE: without " + name + ", a redirect leads onto itself").isEqualTo(1);
        } finally {
            DatabaseResource.asMigrator("ALTER TABLE " + TABLE + " ADD CONSTRAINT " + name + " "
                + "CHECK (former_address <> current_address)");
        }
        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, loop))
            .as("the check is back in force").hasMessageContaining(name);
    }
}
