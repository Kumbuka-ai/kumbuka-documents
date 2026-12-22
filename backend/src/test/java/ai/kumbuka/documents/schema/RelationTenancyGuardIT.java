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

import static ai.kumbuka.documents.DatabaseResource.OTHER_ID;
import static ai.kumbuka.documents.DatabaseResource.OTHER_MEMBER;
import static ai.kumbuka.documents.DatabaseResource.OTHER_TENANT;
import static ai.kumbuka.documents.DatabaseResource.PRIVATE_ID;
import static ai.kumbuka.documents.DatabaseResource.TENANT;
import static ai.kumbuka.documents.DatabaseResource.WRITER;
import static ai.kumbuka.documents.schema.SchemaRows.digest;
import static ai.kumbuka.documents.schema.SchemaRows.document;
import static ai.kumbuka.documents.schema.SchemaRows.edge;
import static ai.kumbuka.documents.schema.SchemaRows.field;
import static ai.kumbuka.documents.schema.SchemaRows.folder;
import static ai.kumbuka.documents.schema.SchemaRows.id;
import static ai.kumbuka.documents.schema.SchemaRows.queued;
import static ai.kumbuka.documents.schema.SchemaRows.redirect;
import static ai.kumbuka.documents.schema.SchemaRows.reference;
import static ai.kumbuka.documents.schema.SchemaRows.section;
import static ai.kumbuka.documents.schema.SchemaRows.tag;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The tenant and scope policies of every relation V3, V4 and V6 add, held by the
 * database under the runtime role (C19.4; REA-0001 S2, S3): a session of one
 * tenant reads no row of the other, and a row is not laid down in a scope the
 * bound subject does not see -- the private scope of another member. Each
 * relation is observed red twice on every build: once with its row level
 * security switched off, once with its restrictive policy for INSERT dropped;
 * both are put back and observed in force again (C22.4).
 *
 * <p>The runtime role holds no INSERT on the folder row in this step, so the
 * policy for INSERT of that relation is judged with INSERT granted for the
 * test alone and revoked in its finally, as {@link FolderGuardIT} does.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
class RelationTenancyGuardIT {

    @AfterEach
    void clear() {
        SchemaRows.clear();
    }

    @Test
    void a_session_of_one_tenant_reads_no_section_folder_or_attachment_of_another() {
        String owner = id();
        String held = id();
        DatabaseResource.execute(document(owner, OTHER_TENANT, OTHER_ID),
            section(held, OTHER_TENANT, OTHER_ID, owner, "other-tenant", 1),
            folder(id(), OTHER_TENANT, OTHER_ID, "other-tenant"),
            tag(id(), OTHER_TENANT, OTHER_ID, null, held, "other-tenant"));

        for (String table : new String[] {"section", "folder", "tag_attachment"}) {
            assertTenantIsolation(table);
        }
    }

    @Test
    void a_session_of_one_tenant_reads_no_edge_reference_redirect_or_export_job_of_another() {
        String owner = id();
        String held = id();
        DatabaseResource.execute(document(owner, OTHER_TENANT, OTHER_ID),
            section(held, OTHER_TENANT, OTHER_ID, owner, "other-tenant", 1),
            edge(id(), OTHER_TENANT, OTHER_ID, null, held, "other-tenant"),
            reference(id(), OTHER_TENANT, OTHER_ID, held, "'image'", digest('f')),
            redirect(id(), OTHER_TENANT, OTHER_ID, "default/other-former", "default/other-current"),
            queued(id(), OTHER_TENANT, OTHER_ID, "other-tenant"));

        for (String table : new String[] {"edge", "attachment_reference", "redirect", "export_job"}) {
            assertTenantIsolation(table);
        }
    }

    @Test
    void a_session_of_one_tenant_reads_no_machine_field_of_another() {
        String owner = id();
        String held = id();
        DatabaseResource.execute(document(owner, OTHER_TENANT, OTHER_ID),
            section(held, OTHER_TENANT, OTHER_ID, owner, "other-tenant", 1),
            field(id(), OTHER_TENANT, OTHER_ID, null, held, "summary", "other-tenant"));

        assertTenantIsolation("machine_field");
    }

    @Test
    void a_machine_field_in_a_scope_the_subject_does_not_see_is_refused() {
        String owner = id();
        DatabaseResource.execute(document(owner, TENANT, PRIVATE_ID));
        assertScopePolicy("machine_field", field(id(), TENANT, PRIVATE_ID, owner, null, "summary", "private"),
            "machine_field_scope_visible");
    }

    @Test
    void an_edge_in_a_scope_the_subject_does_not_see_is_refused() {
        String owner = id();
        DatabaseResource.execute(document(owner, TENANT, PRIVATE_ID));
        assertScopePolicy("edge", edge(id(), TENANT, PRIVATE_ID, owner, null, "private"), "edge_scope_visible");
    }

    @Test
    void a_reference_in_a_scope_the_subject_does_not_see_is_refused() {
        String owner = id();
        String held = id();
        DatabaseResource.execute(document(owner, TENANT, PRIVATE_ID),
            section(held, TENANT, PRIVATE_ID, owner, "private-reference", 1));
        assertScopePolicy("attachment_reference", reference(id(), TENANT, PRIVATE_ID, held, "'file'", digest('f')),
            "attachment_reference_scope_visible");
    }

    @Test
    void a_redirect_in_a_scope_the_subject_does_not_see_is_refused() {
        assertScopePolicy("redirect", redirect(id(), TENANT, PRIVATE_ID, "default/private-former",
            "default/private-current"), "redirect_scope_visible");
    }

    @Test
    void an_export_job_in_a_scope_the_subject_does_not_see_is_refused() {
        assertScopePolicy("export_job", queued(id(), TENANT, PRIVATE_ID, "private"), "export_job_scope_visible");
    }

    @Test
    void a_section_in_a_scope_the_subject_does_not_see_is_refused() {
        String owner = id();
        DatabaseResource.execute(document(owner, TENANT, PRIVATE_ID));
        assertScopePolicy("section", section(id(), TENANT, PRIVATE_ID, owner, "private", 1),
            "section_scope_visible");
    }

    @Test
    void an_attachment_in_a_scope_the_subject_does_not_see_is_refused() {
        String owner = id();
        DatabaseResource.execute(document(owner, TENANT, PRIVATE_ID));
        assertScopePolicy("tag_attachment", tag(id(), TENANT, PRIVATE_ID, owner, null, "private"),
            "tag_attachment_scope_visible");
    }

    @Test
    void a_folder_row_in_a_scope_the_subject_does_not_see_is_refused() {
        DatabaseResource.asMigrator("GRANT INSERT ON documents.folder TO " + DatabaseResource.RUNTIME);
        try {
            assertScopePolicy("folder", folder(id(), TENANT, PRIVATE_ID, "private"), "folder_scope_visible");
        } finally {
            DatabaseResource.asMigrator("REVOKE INSERT ON documents.folder FROM " + DatabaseResource.RUNTIME);
        }
    }

    /** The row of the other tenant in {@code table} stands and is read by no session of the bound tenant. */
    private static void assertTenantIsolation(String table) {
        String count = "SELECT count(*) FROM " + table + " WHERE tenant_id = '" + OTHER_TENANT + "'";
        assertThat(DatabaseResource.asRuntime(OTHER_TENANT, OTHER_MEMBER, count))
            .as("the row of the other tenant in " + table + " stands, in its own session").isEqualTo(1);
        assertThat(DatabaseResource.asRuntime(TENANT, WRITER, count))
            .as("a session of the bound tenant reads no row of the other in " + table).isZero();

        DatabaseResource.asMigrator("ALTER TABLE documents." + table + " DISABLE ROW LEVEL SECURITY");
        try {
            assertThat(DatabaseResource.asRuntime(TENANT, WRITER, count))
                .as("RED STATE: without row level security on " + table + ", a session of the bound tenant reads "
                    + "the row of the other tenant").isEqualTo(1);
        } finally {
            DatabaseResource.asMigrator("ALTER TABLE documents." + table + " ENABLE ROW LEVEL SECURITY");
        }
        assertThat(DatabaseResource.asRuntime(TENANT, WRITER, count))
            .as("the policy of " + table + " is back in force").isZero();
    }

    /** {@code insert} into a scope the writer does not see is refused by {@code policy}, red without it. */
    private static void assertScopePolicy(String table, String insert, String policy) {
        String refusal = "new row violates row-level security policy";
        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, insert))
            .as("a row of " + table + " in the private scope of another member").hasMessageContaining(refusal);

        DatabaseResource.asMigrator("DROP POLICY " + policy + " ON documents." + table);
        try {
            assertThat(DatabaseResource.asRuntime(TENANT, WRITER, insert))
                .as("RED STATE: without the policy " + policy + ", the database lays a row of " + table + " down in "
                    + "a scope the subject does not see").isEqualTo(1);
        } finally {
            DatabaseResource.asMigrator("CREATE POLICY " + policy + " ON documents." + table + " AS RESTRICTIVE "
                + "FOR INSERT WITH CHECK (scope_id IN (SELECT visible.scope_id FROM platform.scope_access visible))");
        }
        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, insert))
            .as("the policy " + policy + " is back in force").hasMessageContaining(refusal);
    }
}
