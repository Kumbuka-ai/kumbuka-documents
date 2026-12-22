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
import ai.kumbuka.documents.repository.ScopeAccessRepository;
import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;

import static ai.kumbuka.documents.DatabaseResource.OTHER_ID;
import static ai.kumbuka.documents.DatabaseResource.OTHER_MEMBER;
import static ai.kumbuka.documents.DatabaseResource.OTHER_TENANT;
import static ai.kumbuka.documents.DatabaseResource.PRIVATE_ID;
import static ai.kumbuka.documents.DatabaseResource.TENANT;
import static ai.kumbuka.documents.DatabaseResource.VISIBLE;
import static ai.kumbuka.documents.DatabaseResource.VISIBLE_ID;
import static ai.kumbuka.documents.DatabaseResource.WRITER;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The isolation the database holds under the runtime role, not only the
 * application (REA-0001 S2, S3; C19.4): a session of one tenant reads no row of
 * another, an unbound session fails loudly instead of reading as empty, and a
 * document is refused by the policy where it would lie in a scope the bound
 * subject does not see, and is not deleted where it lies in one. Each guard is observed red on every build: the
 * protection is taken away for the one statement, the same statement then
 * succeeds, and the protection is put back.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
class TenancyGuardIT {

    private static final String COLUMNS = "INSERT INTO document (id, tenant_id, scope_id, folder, slug, title, "
        + "purpose, language, existence, version, conflict_token, created_at, updated_at) VALUES ";
    private static final String TIMES = "'live', 1, '2026-12-14T06:00:00Z', '2026-12-14T06:00:00Z', "
        + "'2026-12-14T06:00:00Z')";

    @Inject
    ScopeAccessRepository scopes;

    @Test
    void a_session_of_one_tenant_reads_no_row_of_another() {
        DatabaseResource.execute("INSERT INTO documents." + COLUMNS.substring("INSERT INTO ".length())
                + "(gen_random_uuid(), '" + OTHER_TENANT + "', '" + OTHER_ID + "', 'default', 'tenancy-other', 't', "
                + "'p', 'en', " + TIMES,
            "INSERT INTO documents.idempotency_key (tenant_id, scope_id, caller, key, fingerprint, object_id, "
                + "first_seen_at) VALUES ('" + OTHER_TENANT + "', '" + OTHER_ID + "', '" + OTHER_MEMBER
                + "', 'tenancy-key', 'f', gen_random_uuid(), '2026-12-14T06:00:00Z')");
        String documents = "SELECT count(*) FROM document WHERE tenant_id = '" + OTHER_TENANT + "'";
        String keys = "SELECT count(*) FROM idempotency_key WHERE tenant_id = '" + OTHER_TENANT + "'";

        assertThat(DatabaseResource.asRuntime(OTHER_TENANT, OTHER_MEMBER, documents))
            .as("the row of the other tenant stands, in its own session").isEqualTo(1);
        assertThat(DatabaseResource.asRuntime(TENANT, WRITER, documents))
            .as("a session of the bound tenant reads no document of the other").isZero();
        assertThat(DatabaseResource.asRuntime(TENANT, WRITER, keys))
            .as("a session of the bound tenant reads no idempotency key of the other").isZero();

        DatabaseResource.asMigrator("ALTER TABLE documents.document DISABLE ROW LEVEL SECURITY");
        try {
            assertThat(DatabaseResource.asRuntime(TENANT, WRITER, documents))
                .as("RED STATE: without row level security on document, a session of the bound tenant reads "
                    + "the document of the other tenant").isEqualTo(1);
        } finally {
            DatabaseResource.asMigrator("ALTER TABLE documents.document ENABLE ROW LEVEL SECURITY");
        }
        assertThat(DatabaseResource.asRuntime(TENANT, WRITER, documents))
            .as("the policy is back in force").isZero();
    }

    @Test
    void an_unbound_subject_fails_loudly_and_never_reads_as_no_scope() {
        assertThatThrownBy(() -> scopes.find(VISIBLE))
            .as("a read of the platform's read contract without app.subject bound")
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("app.tenant_id or app.subject is not bound");

        String scope = "SELECT count(*) FROM platform.scope_access WHERE slug = '" + VISIBLE + "'";
        assertThat(DatabaseResource.asRuntime(TENANT, WRITER, scope)).as("bound, the scope is there").isEqualTo(1);
        assertThat(DatabaseResource.asRuntime(TENANT, "", scope))
            .as("RED STATE: unguarded, a read without app.subject answers zero rows and no error, which reads as "
                + "no such scope").isZero();
        assertThat(DatabaseResource.asRuntime("", WRITER, scope))
            .as("RED STATE: unguarded, a read without app.tenant_id answers zero rows and no error").isZero();

        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, "", COLUMNS + "(gen_random_uuid(), '" + TENANT
                + "', '" + VISIBLE_ID + "', 'default', 'tenancy-unbound', 't', 'p', 'en', " + TIMES))
            .as("a write without app.subject is refused loudly by the database")
            .hasMessageContaining("row-level security");
    }

    @Test
    void a_document_in_a_scope_the_subject_does_not_see_is_refused_by_the_database() {
        String visible = COLUMNS + "(gen_random_uuid(), '" + TENANT + "', '" + VISIBLE_ID + "', 'default', "
            + "'tenancy-visible', 't', 'p', 'en', " + TIMES;
        String foreign = COLUMNS + "(gen_random_uuid(), '" + TENANT + "', '" + PRIVATE_ID + "', 'default', "
            + "'tenancy-foreign', 't', 'p', 'en', " + TIMES;
        String otherTenant = COLUMNS + "(gen_random_uuid(), '" + TENANT + "', '" + OTHER_ID + "', 'default', "
            + "'tenancy-other-scope', 't', 'p', 'en', " + TIMES;

        assertThat(DatabaseResource.asRuntime(TENANT, WRITER, visible))
            .as("a document in a scope the subject sees is laid down").isEqualTo(1);
        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, foreign))
            .as("a document in the private scope of another member")
            .hasMessageContaining("new row violates row-level security policy");
        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, otherTenant))
            .as("a document of the bound tenant in a scope of the other tenant")
            .hasMessageContaining("new row violates row-level security policy");

        DatabaseResource.asMigrator("DROP POLICY document_scope_visible ON documents.document");
        try {
            assertThat(DatabaseResource.asRuntime(TENANT, WRITER, foreign))
                .as("RED STATE: without the policy document_scope_visible, the database lays a document down in "
                    + "a scope the subject does not see").isEqualTo(1);
        } finally {
            DatabaseResource.asMigrator("CREATE POLICY document_scope_visible ON documents.document AS RESTRICTIVE "
                + "FOR INSERT WITH CHECK (scope_id IN (SELECT visible.scope_id FROM platform.scope_access visible))");
        }
        assertThatThrownBy(() -> DatabaseResource.asRuntime(TENANT, WRITER, foreign))
            .as("the policy is back in force").hasMessageContaining("new row violates row-level security policy");
    }

    @Test
    void a_document_in_a_scope_the_subject_does_not_see_is_not_deleted_by_the_database() {
        String seen = COLUMNS.replace("INSERT INTO ", "INSERT INTO documents.") + "(gen_random_uuid(), '" + TENANT
            + "', '" + VISIBLE_ID + "', 'default', 'tenancy-delete-seen', 't', 'p', 'en', " + TIMES;
        String unseen = COLUMNS.replace("INSERT INTO ", "INSERT INTO documents.") + "(gen_random_uuid(), '" + TENANT
            + "', '" + PRIVATE_ID + "', 'default', 'tenancy-delete-unseen', 't', 'p', 'en', " + TIMES;
        String unseenRows = "SELECT count(*) FROM document WHERE slug = 'tenancy-delete-unseen'";
        String deleteSeen = "DELETE FROM document WHERE slug = 'tenancy-delete-seen'";
        String deleteUnseen = "DELETE FROM document WHERE slug = 'tenancy-delete-unseen'";
        DatabaseResource.execute(seen, unseen);

        assertThat(DatabaseResource.asRuntime(TENANT, WRITER, deleteSeen))
            .as("a document in a scope the subject sees is deleted").isEqualTo(1);
        assertThat(DatabaseResource.asRuntime(TENANT, WRITER, deleteUnseen))
            .as("a document of the bound tenant in the private scope of another member is not deleted").isZero();
        assertThat(DatabaseResource.asRuntime(TENANT, WRITER, unseenRows)).as("it still stands").isEqualTo(1);

        DatabaseResource.asMigrator("DROP POLICY document_scope_visible_delete ON documents.document");
        try {
            assertThat(DatabaseResource.asRuntime(TENANT, WRITER, deleteUnseen))
                .as("RED STATE: without the policy document_scope_visible_delete, the database deletes a document "
                    + "in a scope the subject does not see").isEqualTo(1);
        } finally {
            DatabaseResource.asMigrator("CREATE POLICY document_scope_visible_delete ON documents.document AS "
                + "RESTRICTIVE FOR DELETE USING (scope_id IN (SELECT visible.scope_id FROM platform.scope_access "
                + "visible))");
        }
        assertThat(DatabaseResource.asRuntime(TENANT, WRITER, deleteUnseen))
            .as("the policy is back in force").isZero();
        assertThat(DatabaseResource.asRuntime(TENANT, WRITER, unseenRows)).as("the document still stands")
            .isEqualTo(1);
        DatabaseResource.execute("DELETE FROM documents.document WHERE slug IN ('tenancy-delete-seen', "
            + "'tenancy-delete-unseen')");
    }
}
