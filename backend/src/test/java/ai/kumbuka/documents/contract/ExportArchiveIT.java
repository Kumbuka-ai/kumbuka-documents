/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.contract;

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
import io.restassured.path.json.JsonPath;
import io.restassured.response.Response;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static ai.kumbuka.documents.contract.ExportCalls.bucket;
import static ai.kumbuka.documents.contract.ExportCalls.delete;
import static ai.kumbuka.documents.contract.ExportCalls.ended;
import static ai.kumbuka.documents.contract.ExportCalls.fetch;
import static ai.kumbuka.documents.contract.ExportCalls.jobKeys;
import static ai.kumbuka.documents.contract.ExportCalls.key;
import static ai.kumbuka.documents.contract.ExportCalls.read;
import static ai.kumbuka.documents.contract.ExportCalls.rows;
import static ai.kumbuka.documents.contract.ExportCalls.started;
import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The listing of the export jobs of a scope, the fetch of the objects of an
 * archive and the deletion of a job with its archive (REA-0001 S13), against
 * the running service, PostgreSQL under the runtime role and SeaweedFS,
 * called from the console without a delegated identity. A real export is run
 * to {@code done}; every object of its archive is fetched and compared byte
 * for byte with the object in the store, the SHA-256 of the part is computed
 * again here and compared with the fetched manifest, and {@code Repr-Digest}
 * of the manifest with {@code archive_digest}; the headers of each answer are
 * the ones the order names, and no answer carries the internal redirect. A
 * waiting or running job is {@code EXPORT_RUNNING} with itself under
 * {@code next}, a failed one has nothing to fetch, a part beyond the archive
 * and an object gone from the store are {@code NOT_FOUND}. A deletion removes
 * every key under {@code export/<job>/} and the row, leaves the documents of
 * the scope, the archive of a second job and the attachments as they were,
 * takes what a failed run left with it, deletes a job without a bucket, never
 * a running one, and a second deletion is {@code NOT_FOUND}. The listing pages
 * the newest job first by keyset, two jobs of the same time by their identity,
 * counts nothing, and shows an overdue job as failed. A locked and an archived
 * scope are listed, fetched from and deleted from. The archive stays out of
 * the delivery of attachments and the query of the unreferenced objects, also
 * after another job of its scope was deleted. Every identity of a seeded row
 * is a literal written here, and so is its time where the test does not need
 * it relative to now, as for a waiting, a running or an overdue job.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@WithTestResource(ObjectStoreResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
@OidcSecurity(claims = @Claim(key = "azp", value = WithoutRealm.CONSOLE))
class ExportArchiveIT {

    private static final String TENANT = DatabaseResource.TENANT;
    private static final String REDIRECT = "Kumbuka-Attachment-Redirect";
    private static final String DIGEST = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";

    /** The members of a job as the start and the read answer it; a job of a page carries the same. */
    private static final List<String> MEMBERS = List.of("path", "job", "state", "filter", "requested_by",
        "created_at", "started_at", "finished_at", "error", "archive_digest");

    @Test
    void every_object_of_a_done_archive_is_fetched_byte_for_byte_with_the_headers_of_the_order() {
        String scope = "archive-fetch";
        String scopeId = DatabaseResource.scope(scope);
        document(scopeId, "alpha");
        document(scopeId, "beta");
        String job = started(scope, "{}");
        Response done = ended(scope, job);
        assertThat(done.jsonPath().getString("state")).as(done.asString()).isEqualTo("done");

        Response manifest = fetch(scope, job, "manifest.json");
        assertThat(manifest.statusCode()).as(manifest.asString()).isEqualTo(200);
        byte[] manifestBytes = manifest.asByteArray();
        assertThat(manifestBytes).as("the manifest as the store keeps it")
            .isEqualTo(ObjectStoreResource.bytes(bucket(scopeId), key(job, "manifest.json")));
        assertThat(manifest.header("Content-Type")).isEqualTo("application/json");
        assertThat(manifest.header("Content-Length")).isEqualTo(Integer.toString(manifestBytes.length));
        assertThat(manifest.header("Content-Disposition"))
            .isEqualTo("attachment; filename=\"archive-fetch-export-" + job + "-manifest.json\"");
        assertThat(manifest.header("Repr-Digest")).as("the SHA-256 of the manifest's bytes, RFC 9530")
            .isEqualTo("sha-256=:" + Base64.getEncoder().encodeToString(sha256(manifestBytes)) + ":")
            .isEqualTo("sha-256=:" + Base64.getEncoder().encodeToString(HexFormat.of().parseHex(
                done.jsonPath().getString("archive_digest"))) + ":");
        common(manifest);

        JsonPath parts = JsonPath.from(new String(manifestBytes, StandardCharsets.UTF_8));
        assertThat(parts.getList("parts")).hasSize(1);
        Response part = fetch(scope, job, "part-1.zip");
        assertThat(part.statusCode()).as(part.asString()).isEqualTo(200);
        byte[] partBytes = part.asByteArray();
        assertThat(partBytes).as("the part as the store keeps it")
            .isEqualTo(ObjectStoreResource.bytes(bucket(scopeId), key(job, "part-1.zip")));
        assertThat(HexFormat.of().formatHex(sha256(partBytes))).as("the SHA-256 of the fetched part, as the "
            + "fetched manifest names it").isEqualTo(parts.getString("parts[0].sha256"));
        assertThat((long) partBytes.length).isEqualTo(parts.getLong("parts[0].size"));
        assertThat(part.header("Content-Type")).isEqualTo("application/zip");
        assertThat(part.header("Content-Length")).isEqualTo(Integer.toString(partBytes.length));
        assertThat(part.header("Content-Disposition"))
            .isEqualTo("attachment; filename=\"archive-fetch-export-" + job + "-part-1.zip\"");
        assertThat(part.header("Repr-Digest")).as("the manifest carries the digest of a part").isNull();
        common(part);

        Response conditional = given().redirects().follow(false).header("If-None-Match", "*")
            .header("Range", "bytes=0-1").get(ExportCalls.filePath(scope, job, "part-1.zip"));
        assertThat(conditional.statusCode()).as("If-None-Match and Range are not read").isEqualTo(200);
        assertThat(conditional.asByteArray()).isEqualTo(partBytes);
    }

    @Test
    void a_waiting_or_running_job_is_export_running_with_itself_under_next_and_a_failed_one_has_nothing() {
        String scope = "archive-states";
        String scopeId = DatabaseResource.scope(scope);
        String running = "0b1c2d3e-4f50-4617-8899-aabbccdd0001";
        ExportCalls.seedJob(TENANT, scopeId, running, "running", ago(5), ago(4));

        for (String file : List.of("manifest.json", "part-1.zip")) {
            Response refused = fetch(scope, running, file);
            AttachmentCalls.refused(refused, "EXPORT_RUNNING", 409, "export_fetch");
            assertThat(refused.jsonPath().getList("data.next.call"))
                .containsExactly("export_read /api/archive-states/admin/exports/" + running);
        }
        DatabaseResource.execute("UPDATE documents.export_job SET state = 'failed', finished_at = now(), "
            + "error = 'UNEXPECTED_FAILURE' WHERE id = '" + running + "'");
        String queuedScope = "archive-states-queued";
        String queuedId = DatabaseResource.scope(queuedScope);
        String queued = "0b1c2d3e-4f50-4617-8899-aabbccdd0002";
        ExportCalls.seedJob(TENANT, queuedId, queued, "queued", ago(5), ago(5));
        Response waiting = fetch(queuedScope, queued, "manifest.json");
        AttachmentCalls.refused(waiting, "EXPORT_RUNNING", 409, "export_fetch");
        assertThat(waiting.jsonPath().getList("data.next.call"))
            .containsExactly("export_read /api/archive-states-queued/admin/exports/" + queued);

        Response failed = fetch(scope, running, "manifest.json");
        AttachmentCalls.refused(failed, "NOT_FOUND", 404, null);
        assertThat(failed.jsonPath().getMap("data")).as("NOT_FOUND carries no data (C8.4)").isNull();
    }

    @Test
    void an_overdue_running_job_is_failed_first_and_then_has_nothing_to_fetch() {
        String scope = "archive-overdue-fetch";
        String scopeId = DatabaseResource.scope(scope);
        String stale = "0b1c2d3e-4f50-4617-8899-aabbccdd0003";
        ExportCalls.seedJob(TENANT, scopeId, stale, "running", ago(90), ago(61));

        AttachmentCalls.refused(fetch(scope, stale, "manifest.json"), "NOT_FOUND", 404, null);

        assertThat(ExportCalls.row(stale)).as("failed first, by the change a read makes, and it stays failed")
            .isEqualTo("failed|DEADLINE_EXCEEDED|true|true");
    }

    @Test
    void a_part_beyond_the_archive_and_an_object_gone_from_the_store_are_not_found() {
        String scope = "archive-absent";
        String scopeId = DatabaseResource.scope(scope);
        document(scopeId, "only");
        String job = started(scope, "{}");
        assertThat(ended(scope, job).jsonPath().getString("state")).isEqualTo("done");

        for (String beyond : List.of("part-2.zip", "part-2147483647.zip")) {
            AttachmentCalls.refused(fetch(scope, job, beyond), "NOT_FOUND", 404, null);
        }
        ObjectStoreResource.remove(bucket(scopeId), key(job, "part-1.zip"));
        AttachmentCalls.refused(fetch(scope, job, "part-1.zip"), "NOT_FOUND", 404, null);
        assertThat(fetch(scope, job, "manifest.json").statusCode()).as("the manifest is still there").isEqualTo(200);

        String bucketless = "archive-absent-bucket";
        String bucketlessId = DatabaseResource.scope(bucketless);
        String seeded = "0b1c2d3e-4f50-4617-8899-aabbccdd0004";
        ExportCalls.seedEnded(TENANT, bucketlessId, seeded, "done", "2026-12-24T10:00:00Z", DIGEST);
        AttachmentCalls.refused(fetch(bucketless, seeded, "manifest.json"), "NOT_FOUND", 404, null);
    }

    @Test
    void a_deletion_removes_every_key_of_the_job_and_its_row_and_leaves_documents_a_second_archive_and_attachments() {
        String scope = "archive-delete";
        String scopeId = DatabaseResource.scope(scope);
        document(scopeId, "kept");
        byte[] pdf = AttachmentCalls.pdf("archive delete neighbour");
        assertThat(AttachmentCalls.uploaded(scope, pdf, "application/pdf").statusCode()).isEqualTo(201);
        String first = started(scope, "{}");
        assertThat(ended(scope, first).jsonPath().getString("state")).isEqualTo("done");
        String second = started(scope, "{}");
        assertThat(ended(scope, second).jsonPath().getString("state")).isEqualTo("done");
        Response standing = read(scope, first);
        String documentsBefore = documents(scopeId);
        Map<String, byte[]> secondBefore = objects(scopeId, second);
        assertThat(secondBefore).hasSize(2);

        Response deleted = delete(scope, first);

        assertThat(deleted.statusCode()).as(deleted.asString()).isEqualTo(200);
        assertThat(deleted.jsonPath().getMap("$")).as("the job as its row stood just before")
            .isEqualTo(standing.jsonPath().getMap("$"));
        assertThat(jobKeys(scopeId, first)).as("no key under export/<job>/").isEmpty();
        assertThat(rows(first)).as("the row is gone").isZero();
        assertThat(documents(scopeId)).as("no content destroyed").isEqualTo(documentsBefore);
        Map<String, byte[]> secondAfter = objects(scopeId, second);
        assertThat(secondAfter.keySet()).isEqualTo(secondBefore.keySet());
        secondBefore.forEach((key, bytes) -> assertThat(secondAfter.get(key)).as(key).isEqualTo(bytes));
        assertThat(ObjectStoreResource.bytes(bucket(scopeId), "file/" + AttachmentCalls.sha256(pdf)))
            .as("the attachment stays").isEqualTo(pdf);
        assertThat(rows(second)).isEqualTo(1);
        AttachmentCalls.refused(read(scope, first), "NOT_FOUND", 404, null);

        AttachmentCalls.refused(delete(scope, first), "NOT_FOUND", 404, null);

        for (String path : List.of("/attachments/" + scope + "/export/" + second + "/manifest.json",
                "/attachments/" + scope + "/export/" + second + "/part-1.zip")) {
            Response delivered = given().redirects().follow(false).get(path);
            assertThat(delivered.statusCode()).as(path + ": " + delivered.asString()).isIn(400, 404);
            assertThat(delivered.header(REDIRECT)).isNull();
        }
        Response unreferenced = AttachmentCalls.unreferenced(scope, Map.of("page_size", 200));
        assertThat(AttachmentCalls.paths(unreferenced)).as("after the deletion of another job, the attachment alone")
            .containsExactly("/attachments/" + scope + "/file/" + AttachmentCalls.sha256(pdf));
        assertThat(unreferenced.asString()).doesNotContain("/export/", second);
    }

    @Test
    void a_failed_job_is_deleted_with_what_its_run_left_and_a_job_without_a_bucket_is_deleted() {
        String scope = "archive-delete-failed";
        String scopeId = DatabaseResource.scope(scope);
        String failed = "0b1c2d3e-4f50-4617-8899-aabbccdd0005";
        ExportCalls.seedEnded(TENANT, scopeId, failed, "failed", "2026-12-24T10:00:00Z", null);
        for (String name : List.of("part-1.zip", "part-7.zip", "manifest.json", "left-over")) {
            ObjectStoreResource.lay(bucket(scopeId), key(failed, name), name.getBytes(StandardCharsets.UTF_8),
                "application/octet-stream");
        }
        String neighbour = "export/0b1c2d3e-4f50-4617-8899-aabbccdd00050/part-1.zip";
        ObjectStoreResource.lay(bucket(scopeId), neighbour, new byte[] {7}, "application/zip");

        Response deleted = delete(scope, failed);

        assertThat(deleted.statusCode()).as(deleted.asString()).isEqualTo(200);
        assertThat(deleted.jsonPath().getString("state")).isEqualTo("failed");
        assertThat(deleted.jsonPath().getString("error")).isEqualTo("UNEXPECTED_FAILURE");
        assertThat(jobKeys(scopeId, failed)).as("what the failed run left went with it").isEmpty();
        assertThat(ObjectStoreResource.keys(bucket(scopeId))).as("a key that merely begins with the job's identity "
            + "is no key of the job").containsExactly(neighbour);
        assertThat(rows(failed)).isZero();

        String bare = "archive-delete-bare";
        String bareId = DatabaseResource.scope(bare);
        String done = "0b1c2d3e-4f50-4617-8899-aabbccdd0006";
        ExportCalls.seedEnded(TENANT, bareId, done, "done", "2026-12-24T10:00:00Z", DIGEST);
        assertThat(ObjectStoreResource.stands(bucket(bareId))).isFalse();
        Response bucketless = delete(bare, done);
        assertThat(bucketless.statusCode()).as(bucketless.asString()).isEqualTo(200);
        assertThat(rows(done)).isZero();
        assertThat(ObjectStoreResource.stands(bucket(bareId))).as("no bucket is laid down").isFalse();
    }

    @Test
    void a_waiting_or_running_job_is_never_deleted_and_names_itself() {
        String scope = "archive-delete-running";
        String scopeId = DatabaseResource.scope(scope);
        String running = "0b1c2d3e-4f50-4617-8899-aabbccdd0007";
        ExportCalls.seedJob(TENANT, scopeId, running, "running", ago(5), ago(4));
        ObjectStoreResource.lay(bucket(scopeId), key(running, "part-1.zip"), new byte[] {1}, "application/zip");

        Response refused = delete(scope, running);

        AttachmentCalls.refused(refused, "EXPORT_RUNNING", 409, "export_delete");
        assertThat(refused.jsonPath().getList("data.next.call"))
            .containsExactly("export_read /api/archive-delete-running/admin/exports/" + running);
        assertThat(ExportCalls.row(running)).as("never aborted").isEqualTo("running|-|true|false");
        assertThat(jobKeys(scopeId, running)).containsExactly(key(running, "part-1.zip"));

        DatabaseResource.execute("UPDATE documents.export_job SET state = 'queued', started_at = NULL WHERE id = '"
            + running + "'");
        AttachmentCalls.refused(delete(scope, running), "EXPORT_RUNNING", 409, "export_delete");
        assertThat(rows(running)).isEqualTo(1);
    }

    @Test
    void the_listing_pages_the_newest_job_first_two_of_one_time_by_their_identity_and_counts_nothing() {
        String scope = "archive-list";
        String scopeId = DatabaseResource.scope(scope);
        ExportCalls.seedEnded(TENANT, scopeId, "0b1c2d3e-4f50-4617-8899-aabbccdd1001", "done",
            "2026-12-20T10:00:00Z", DIGEST);
        ExportCalls.seedEnded(TENANT, scopeId, "0b1c2d3e-4f50-4617-8899-aabbccdd1002", "failed",
            "2026-12-21T10:00:00Z", null);
        ExportCalls.seedEnded(TENANT, scopeId, "0b1c2d3e-4f50-4617-8899-aabbccdd1003", "done",
            "2026-12-22T10:00:00.000001Z", DIGEST);
        ExportCalls.seedEnded(TENANT, scopeId, "0b1c2d3e-4f50-4617-8899-aabbccdd1004", "done",
            "2026-12-22T10:00:00.000001Z", DIGEST);
        ExportCalls.seedEnded(TENANT, scopeId, "0b1c2d3e-4f50-4617-8899-aabbccdd1005", "failed",
            "2026-12-23T10:00:00Z", null);
        List<String> newestFirst = List.of("0b1c2d3e-4f50-4617-8899-aabbccdd1005",
            "0b1c2d3e-4f50-4617-8899-aabbccdd1004", "0b1c2d3e-4f50-4617-8899-aabbccdd1003",
            "0b1c2d3e-4f50-4617-8899-aabbccdd1002", "0b1c2d3e-4f50-4617-8899-aabbccdd1001");

        for (int size : List.of(1, 2, 3, 5, 200)) {
            assertThat(ExportCalls.listed(scope, size)).as("page size " + size).isEqualTo(newestFirst);
        }

        Response first = ExportCalls.list(scope, Map.of("page_size", 2));
        assertThat(first.jsonPath().getMap("$").keySet()).containsExactlyInAnyOrder("objects", "next_cursor");
        assertThat(first.asString()).doesNotContain("\"total\"", "\"count\"");
        Map<String, Object> listedJob = first.jsonPath().getMap("objects[1]");
        assertThat(listedJob.keySet()).isSubsetOf(MEMBERS);
        assertThat(listedJob).as("a job of a page as its read answers it")
            .isEqualTo(read(scope, "0b1c2d3e-4f50-4617-8899-aabbccdd1004").jsonPath().getMap("$"));
        Response last = ExportCalls.list(scope, Map.of("page_size", 5));
        assertThat(last.jsonPath().getMap("$").keySet()).as("the last page has no cursor").containsExactly("objects");

        DatabaseResource.scope("archive-list-empty");
        Response empty = ExportCalls.list("archive-list-empty", Map.of());
        assertThat(empty.statusCode()).as(empty.asString()).isEqualTo(200);
        assertThat(empty.jsonPath().getList("objects")).isEmpty();
        assertThat(empty.jsonPath().getMap("$").keySet()).containsExactly("objects");
    }

    @Test
    void the_listing_shows_an_overdue_job_as_failed_and_changes_no_other_row() {
        String scope = "archive-list-overdue";
        String scopeId = DatabaseResource.scope(scope);
        String stale = "0b1c2d3e-4f50-4617-8899-aabbccdd2001";
        String old = "0b1c2d3e-4f50-4617-8899-aabbccdd2002";
        ExportCalls.seedEnded(TENANT, scopeId, old, "done", "2026-12-20T10:00:00Z", DIGEST);
        ExportCalls.seedJob(TENANT, scopeId, stale, "running", ago(120), ago(61));
        String oldRow = ExportCalls.row(old);

        Response listed = ExportCalls.list(scope, Map.of());

        assertThat(listed.statusCode()).as(listed.asString()).isEqualTo(200);
        assertThat(listed.jsonPath().getList("objects.job")).containsExactly(stale, old);
        assertThat(listed.jsonPath().getString("objects[0].state")).isEqualTo("failed");
        assertThat(listed.jsonPath().getString("objects[0].error")).isEqualTo("DEADLINE_EXCEEDED");
        assertThat(ExportCalls.row(stale)).isEqualTo("failed|DEADLINE_EXCEEDED|true|true");
        assertThat(ExportCalls.row(old)).as("no other row changes").isEqualTo(oldRow);
    }

    @Test
    void a_locked_and_an_archived_scope_are_listed_fetched_from_and_deleted_from() {
        for (String scope : List.of(DatabaseResource.LOCKED, DatabaseResource.ARCHIVED)) {
            String job = started(scope, "{}");
            assertThat(ended(scope, job).jsonPath().getString("state")).as(scope).isEqualTo("done");

            assertThat(ExportCalls.listed(scope, 200)).as(scope).contains(job);
            assertThat(fetch(scope, job, "manifest.json").statusCode()).as(scope).isEqualTo(200);
            Response deleted = delete(scope, job);
            assertThat(deleted.statusCode()).as(scope + ": " + deleted.asString()).isEqualTo(200);
            assertThat(rows(job)).isZero();
        }
    }

    /** The headers every granted fetch carries beside its type, its length and its name, and the one it never does. */
    private static void common(Response answer) {
        assertThat(answer.header("Cache-Control")).isEqualTo("no-store");
        assertThat(answer.header("X-Content-Type-Options")).isEqualTo("nosniff");
        assertThat(answer.header("Content-Security-Policy")).isEqualTo("default-src 'none'; sandbox");
        assertThat(answer.header(REDIRECT)).as("no internal redirect into the store on this route").isNull();
    }

    /** Lays down, past every policy, a live document {@code slug} of the scope {@code scopeId}. */
    private static void document(String scopeId, String slug) {
        ExportCalls.seedDocument(TENANT, scopeId, ExportCalls.live(slug));
    }

    /** Every document of the scope {@code scopeId} with its version and its times, one text, read past every policy. */
    private static String documents(String scopeId) {
        return DatabaseResource.textAsRuntime(TENANT, DatabaseResource.WRITER, "SELECT string_agg(id || ':' "
            + "|| version || ':' || existence || ':' || updated_at, ',' ORDER BY id) FROM document WHERE scope_id = '"
            + scopeId + "'");
    }

    /** The objects of the archive of {@code job} in the bucket of {@code scopeId}, by key, with their bytes. */
    private static Map<String, byte[]> objects(String scopeId, String job) {
        Map<String, byte[]> objects = new LinkedHashMap<>();
        for (String key : jobKeys(scopeId, job)) {
            objects.put(key, ObjectStoreResource.bytes(bucket(scopeId), key));
        }
        return objects;
    }

    private static byte[] sha256(byte[] bytes) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(bytes);
        } catch (NoSuchAlgorithmException absent) {
            throw new IllegalStateException("no SHA-256 in this runtime", absent);
        }
    }

    private static String ago(long minutes) {
        return Instant.now().minus(Duration.ofMinutes(minutes)).toString();
    }
}
