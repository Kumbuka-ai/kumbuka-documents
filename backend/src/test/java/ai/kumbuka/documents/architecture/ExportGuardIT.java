/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.architecture;

import ai.kumbuka.documents.DatabaseResource;
import ai.kumbuka.documents.ObjectStoreResource;
import ai.kumbuka.documents.WithoutRealm;
import ai.kumbuka.documents.platform.CallerPermissions;
import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import io.restassured.response.Response;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static ai.kumbuka.documents.DatabaseResource.OTHER_MEMBER;
import static ai.kumbuka.documents.DatabaseResource.OTHER_TENANT;
import static ai.kumbuka.documents.DatabaseResource.TENANT;
import static ai.kumbuka.documents.DatabaseResource.WRITER;
import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The guard of the separation of the scopes and the tenants in the export
 * (REA-0001 S13), observed red on every build: two scopes of the tenant and a
 * second tenant hold a document at the same folder and slug, the second
 * tenant under the identity of the scope exported; the archive of the scope
 * holds its own document and nothing of the others, its job is
 * {@code NOT_FOUND} over the other scope, a job of the other tenant under the
 * identity of the scope is {@code NOT_FOUND} over it and holds no start back.
 * The database keeps neither foreign document out of a read of the runtime
 * role by folder and slug -- no policy narrows a read to a scope, and the
 * document of the other tenant is kept out by the binding of the tenant alone
 * --, so the red state first shows that the runtime role reads each, and then
 * that the same row, moved into the scope exported or into the tenant of the
 * run, is in the next archive of the scope, and that the job moved into the
 * other scope, or the other tenant's job moved into the tenant, is read over
 * the other path; each move is taken back. The rows are laid down and moved
 * past every policy, as the superuser.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@WithTestResource(ObjectStoreResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
@OidcSecurity(claims = @Claim(key = "azp", value = WithoutRealm.CONSOLE))
class ExportGuardIT {

    private static final String SCOPE = "guard-export";
    private static final String OTHER_SCOPE = "guard-export-other";
    private static final Duration ENDING = Duration.ofSeconds(90);

    @Test
    void the_archive_and_the_job_of_a_scope_hold_nothing_of_another_scope_or_another_tenant() {
        String scopeId = DatabaseResource.scope(SCOPE);
        String otherScopeId = DatabaseResource.scope(OTHER_SCOPE);
        document(TENANT, scopeId, "own title");
        document(TENANT, otherScopeId, "other scope title");
        document(OTHER_TENANT, scopeId, "other tenant title");
        String foreignJob = UUID.randomUUID().toString();
        DatabaseResource.execute("INSERT INTO documents.export_job (id, tenant_id, scope_id, state, requested_by, "
            + "created_at, started_at) VALUES ('" + foreignJob + "', '" + OTHER_TENANT + "', '" + scopeId + "', "
            + "'running', '" + OTHER_MEMBER + "', now(), now())");
        String shared = "SELECT count(*) FROM document WHERE folder = 'default' AND slug = 'shared'";
        try {
            assertThat(DatabaseResource.asRuntime(TENANT, WRITER, shared)).as("RED STATE: the runtime role, bound to "
                + "the tenant, reads the document of the other scope at the same folder and slug; no policy keeps "
                + "it out of a read").isEqualTo(2L);
            assertThat(DatabaseResource.asRuntime(OTHER_TENANT, OTHER_MEMBER, shared + " AND scope_id = '" + scopeId
                + "'")).as("RED STATE: and bound to the other tenant, that tenant's document under the identity "
                + "of the scope; the binding of the tenant alone keeps it out").isEqualTo(1L);

            String job = done(SCOPE);
            Map<String, String> units = units(scopeId, job);
            assertThat(units.keySet()).containsExactly("default/shared.json");
            assertThat(units.get("default/shared.json")).contains("\"title\":\"own title\"")
                .doesNotContain("other scope title", "other tenant title");
            assertThat(read(OTHER_SCOPE, job).statusCode()).as("the job of the scope, over the other scope")
                .isEqualTo(404);
            assertThat(read(SCOPE, foreignJob).statusCode()).as("the job of the other tenant under the identity "
                + "of the scope").isEqualTo(404);

            move("UPDATE documents.document SET scope_id = '" + scopeId + "', slug = 'moved' WHERE scope_id = '"
                + otherScopeId + "' AND slug = 'shared'");
            try {
                assertThat(units(scopeId, done(SCOPE)).keySet()).as("RED STATE: the document of the other scope, "
                    + "moved into the scope exported, is in its next archive")
                    .containsExactly("default/moved.json", "default/shared.json");
            } finally {
                move("UPDATE documents.document SET scope_id = '" + otherScopeId + "', slug = 'shared' WHERE "
                    + "scope_id = '" + scopeId + "' AND tenant_id = '" + TENANT + "' AND slug = 'moved'");
            }
            move("UPDATE documents.document SET tenant_id = '" + TENANT + "', slug = 'moved-tenant' WHERE tenant_id = '"
                + OTHER_TENANT + "' AND scope_id = '" + scopeId + "'");
            try {
                assertThat(units(scopeId, done(SCOPE)).keySet()).as("RED STATE: the document of the other tenant, "
                    + "moved into the tenant of the run, is in the next archive of the scope")
                    .containsExactly("default/moved-tenant.json", "default/shared.json");
            } finally {
                move("UPDATE documents.document SET tenant_id = '" + OTHER_TENANT + "', slug = 'shared' WHERE "
                    + "scope_id = '" + scopeId + "' AND slug = 'moved-tenant'");
            }
            move("UPDATE documents.export_job SET scope_id = '" + otherScopeId + "' WHERE id = '" + job + "'");
            try {
                assertThat(read(OTHER_SCOPE, job).statusCode()).as("RED STATE: the job, moved into the other "
                    + "scope, is read over it").isEqualTo(200);
            } finally {
                move("UPDATE documents.export_job SET scope_id = '" + scopeId + "' WHERE id = '" + job + "'");
            }
            move("UPDATE documents.export_job SET tenant_id = '" + TENANT + "' WHERE id = '" + foreignJob + "'");
            try {
                assertThat(read(SCOPE, foreignJob).statusCode()).as("RED STATE: the job of the other tenant, moved "
                    + "into the tenant, is read over the scope").isEqualTo(200);
            } finally {
                move("UPDATE documents.export_job SET tenant_id = '" + OTHER_TENANT + "' WHERE id = '" + foreignJob
                    + "'");
            }

            assertThat(read(OTHER_SCOPE, job).statusCode()).as("moved back, the job is not found over the other "
                + "scope again").isEqualTo(404);
            assertThat(read(SCOPE, foreignJob).statusCode()).isEqualTo(404);
            assertThat(units(scopeId, done(SCOPE)).keySet()).as("and the archive holds the own document alone")
                .containsExactly("default/shared.json");
        } finally {
            DatabaseResource.execute("DELETE FROM documents.export_job WHERE id = '" + foreignJob + "'");
        }
    }

    /** Lays down, past every policy, the live document default/shared of {@code scopeId} of {@code tenant}. */
    private static void document(String tenant, String scopeId, String title) {
        DatabaseResource.execute("INSERT INTO documents.document (id, tenant_id, scope_id, folder, slug, title, "
            + "purpose, language, existence, version, conflict_token, created_at, updated_at) VALUES "
            + "(gen_random_uuid(), '" + tenant + "', '" + scopeId + "', 'default', 'shared', '" + title + "', 'p', "
            + "'en', 'live', 1, now(), now(), now())");
    }

    /** Starts an export of {@code scope}, waits until it is done, and answers the job. */
    private static String done(String scope) {
        Response start = given().contentType("application/json").body("{}").post("/api/" + scope + "/admin/exports");
        assertThat(start.statusCode()).as(start.asString()).isEqualTo(202);
        String job = start.jsonPath().getString("job");
        Instant until = Instant.now().plus(ENDING);
        while (true) {
            Response read = read(scope, job);
            String state = read.jsonPath().getString("state");
            if ("done".equals(state)) {
                return job;
            }
            assertThat(state).as(read.asString()).isNotEqualTo("failed");
            assertThat(Instant.now()).as("the job ends in time").isBefore(until);
            try {
                TimeUnit.MILLISECONDS.sleep(200);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(interrupted);
            }
        }
    }

    private static Response read(String scope, String job) {
        return given().get("/api/" + scope + "/admin/exports/" + job);
    }

    /** The entries of the one part of the archive of {@code job}, by name, as text. */
    private static Map<String, String> units(String scopeId, String job) {
        Map<String, String> units = new LinkedHashMap<>();
        byte[] part = ObjectStoreResource.bytes(ObjectStoreResource.bucket(scopeId), "export/" + job + "/part-1.zip");
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(part))) {
            for (ZipEntry entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                units.put(entry.getName(), new String(zip.readAllBytes(), StandardCharsets.UTF_8));
            }
        } catch (IOException unreadable) {
            throw new UncheckedIOException(unreadable);
        }
        return units;
    }

    /** Runs {@code statements}, which move rows from one scope or tenant to another, past every policy. */
    private static void move(String... statements) {
        DatabaseResource.execute(statements);
    }
}
