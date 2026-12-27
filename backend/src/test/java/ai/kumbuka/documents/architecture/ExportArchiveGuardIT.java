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

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.locks.LockSupport;

import static ai.kumbuka.documents.DatabaseResource.OTHER_MEMBER;
import static ai.kumbuka.documents.DatabaseResource.OTHER_TENANT;
import static ai.kumbuka.documents.DatabaseResource.TENANT;
import static ai.kumbuka.documents.DatabaseResource.WRITER;
import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The guard of the separation of the scopes and the tenants in the listing,
 * the fetch and the deletion of export jobs (REA-0001 S13), observed red on
 * every build: two scopes of the tenant hold a document at the same folder
 * and slug and a done export each, and a second tenant holds a done job under
 * the identity of the first scope, whose manifest lies in that scope's
 * bucket. A job of one scope is neither listed, fetched nor deleted over the
 * other, the job of the other tenant neither over the scope whose identity it
 * carries, and the deletion of the job of the second scope leaves the archive
 * of the first as it was. The database keeps neither foreign job out of a
 * read of the runtime role by its identity -- no policy narrows a read of
 * {@code export_job} to a scope, and the job of the other tenant is kept out
 * by the binding of the tenant alone --, so the red state first shows that
 * the runtime role reads each, and then that the job moved into the other
 * scope is listed there, and the other tenant's job moved into the tenant is
 * fetched from the bucket it names; each move is taken back. The rows are
 * laid down and moved past every policy, as the superuser.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@WithTestResource(ObjectStoreResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
@OidcSecurity(claims = @Claim(key = "azp", value = WithoutRealm.CONSOLE))
class ExportArchiveGuardIT {

    private static final String SCOPE = "guard-archive";
    private static final String OTHER_SCOPE = "guard-archive-other";
    private static final String FOREIGN_JOB = "0b1c2d3e-4f50-4617-8899-aabbccdd5001";
    private static final String DIGEST = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";
    private static final Duration ENDING = Duration.ofSeconds(90);
    private static final Duration POLL = Duration.ofMillis(200);

    @Test
    void a_job_of_a_scope_or_a_tenant_is_neither_listed_fetched_nor_deleted_over_another() {
        String scopeId = DatabaseResource.scope(SCOPE);
        String otherScopeId = DatabaseResource.scope(OTHER_SCOPE);
        document(TENANT, scopeId, "own title");
        document(TENANT, otherScopeId, "other scope title");
        document(OTHER_TENANT, scopeId, "other tenant title");
        String job = done(SCOPE);
        String otherJob = done(OTHER_SCOPE);
        DatabaseResource.execute("INSERT INTO documents.export_job (id, tenant_id, scope_id, state, requested_by, "
            + "created_at, started_at, finished_at, archive_digest) VALUES ('" + FOREIGN_JOB + "', '" + OTHER_TENANT
            + "', '" + scopeId + "', 'done', '" + OTHER_MEMBER + "', now(), now(), now(), '" + DIGEST + "')");
        ObjectStoreResource.lay(bucket(scopeId), "export/" + FOREIGN_JOB + "/manifest.json",
            "{\"foreign\":true}".getBytes(StandardCharsets.UTF_8), "application/json");
        Map<String, byte[]> archive = archive(scopeId, job);
        try {
            assertThat(DatabaseResource.asRuntime(TENANT, WRITER, "SELECT count(*) FROM export_job WHERE id IN ('"
                + job + "', '" + otherJob + "')")).as("RED STATE: the runtime role, bound to the tenant, reads the "
                + "jobs of both scopes by their identity; no policy keeps the other scope's out of a read")
                .isEqualTo(2L);
            assertThat(DatabaseResource.asRuntime(OTHER_TENANT, OTHER_MEMBER, "SELECT count(*) FROM export_job "
                + "WHERE id = '" + FOREIGN_JOB + "' AND scope_id = '" + scopeId + "'")).as("RED STATE: and bound to "
                + "the other tenant, that tenant's job under the identity of the scope; the binding of the tenant "
                + "alone keeps it out").isEqualTo(1L);

            assertThat(listed(OTHER_SCOPE)).as("the job of the scope, in the listing of the other scope")
                .containsExactly(otherJob);
            assertThat(fetch(OTHER_SCOPE, job).statusCode()).as("fetched over the other scope").isEqualTo(404);
            assertThat(delete(OTHER_SCOPE, job).statusCode()).as("deleted over the other scope").isEqualTo(404);
            assertThat(listed(SCOPE)).as("the job of the other tenant, in the listing of the scope")
                .containsExactly(job);
            assertThat(fetch(SCOPE, FOREIGN_JOB).statusCode()).as("the job of the other tenant, fetched over the "
                + "scope whose identity it carries, though its manifest lies in that bucket").isEqualTo(404);
            assertThat(delete(SCOPE, FOREIGN_JOB).statusCode()).isEqualTo(404);

            move("UPDATE documents.export_job SET scope_id = '" + otherScopeId + "' WHERE id = '" + job + "'");
            try {
                assertThat(listed(OTHER_SCOPE)).as("RED STATE: the job, moved into the other scope, is listed there")
                    .contains(job);
            } finally {
                move("UPDATE documents.export_job SET scope_id = '" + scopeId + "' WHERE id = '" + job + "'");
            }
            move("UPDATE documents.export_job SET tenant_id = '" + TENANT + "' WHERE id = '" + FOREIGN_JOB + "'");
            try {
                assertThat(fetch(SCOPE, FOREIGN_JOB).statusCode()).as("RED STATE: the job of the other tenant, moved "
                    + "into the tenant, is fetched over the scope").isEqualTo(200);
            } finally {
                move("UPDATE documents.export_job SET tenant_id = '" + OTHER_TENANT + "' WHERE id = '" + FOREIGN_JOB
                    + "'");
            }

            assertThat(listed(OTHER_SCOPE)).as("moved back, the job is listed in its own scope alone")
                .containsExactly(otherJob);
            assertThat(fetch(SCOPE, FOREIGN_JOB).statusCode()).isEqualTo(404);
            Response deleted = delete(OTHER_SCOPE, otherJob);
            assertThat(deleted.statusCode()).as(deleted.asString()).isEqualTo(200);
            Map<String, byte[]> after = archive(scopeId, job);
            assertThat(after.keySet()).as("the deletion in the other scope leaves the archive of the scope")
                .isEqualTo(archive.keySet());
            archive.forEach((key, bytes) -> assertThat(after.get(key)).as(key).isEqualTo(bytes));
            assertThat(fetch(SCOPE, job).statusCode()).isEqualTo(200);
        } finally {
            DatabaseResource.execute("DELETE FROM documents.export_job WHERE id = '" + FOREIGN_JOB + "'");
        }
    }

    /**
     * Lays down, past every policy, the live document default/twin of
     * {@code scopeId} of {@code tenant}: a slug of its own, so that no other
     * guard that counts the documents of the tenant at its slug meets it.
     */
    private static void document(String tenant, String scopeId, String title) {
        DatabaseResource.execute("INSERT INTO documents.document (id, tenant_id, scope_id, folder, slug, title, "
            + "purpose, language, existence, version, conflict_token, created_at, updated_at) VALUES "
            + "(gen_random_uuid(), '" + tenant + "', '" + scopeId + "', 'default', 'twin', '" + title + "', 'p', "
            + "'en', 'live', 1, now(), now(), now())");
    }

    /** Starts an export of {@code scope}, waits until it is done, and answers the job. */
    private static String done(String scope) {
        Response start = given().contentType("application/json").body("{}").post("/api/" + scope + "/admin/exports");
        assertThat(start.statusCode()).as(start.asString()).isEqualTo(202);
        String job = start.jsonPath().getString("job");
        Instant until = Instant.now().plus(ENDING);
        while (true) {
            Response read = given().get("/api/" + scope + "/admin/exports/" + job);
            String state = read.jsonPath().getString("state");
            if ("done".equals(state)) {
                return job;
            }
            assertThat(state).as(read.asString()).isNotEqualTo("failed");
            assertThat(Instant.now()).as("the job ends in time").isBefore(until);
            LockSupport.parkNanos(POLL.toNanos());
        }
    }

    /** The jobs the listing of {@code scope} hands out on its first page. */
    private static List<String> listed(String scope) {
        Response listed = given().queryParam("page_size", 200).get("/api/" + scope + "/admin/exports");
        assertThat(listed.statusCode()).as(listed.asString()).isEqualTo(200);
        return new ArrayList<>(listed.jsonPath().getList("objects.job"));
    }

    private static Response fetch(String scope, String job) {
        return given().redirects().follow(false).get("/api/" + scope + "/admin/exports/" + job + "/manifest.json");
    }

    private static Response delete(String scope, String job) {
        return given().delete("/api/" + scope + "/admin/exports/" + job);
    }

    private static String bucket(String scopeId) {
        return ObjectStoreResource.bucket(scopeId);
    }

    /** The objects of the archive of {@code job} in the bucket of {@code scopeId}, by key, with their bytes. */
    private static Map<String, byte[]> archive(String scopeId, String job) {
        Map<String, byte[]> objects = new LinkedHashMap<>();
        for (String key : ObjectStoreResource.keys(bucket(scopeId))) {
            if (key.startsWith("export/" + job + "/")) {
                objects.put(key, ObjectStoreResource.bytes(bucket(scopeId), key));
            }
        }
        assertThat(objects).as("the manifest and the part of the archive").hasSize(2);
        return objects;
    }

    /** Runs {@code statements}, which move rows from one scope or tenant to another, past every policy. */
    private static void move(String... statements) {
        DatabaseResource.execute(statements);
    }
}
