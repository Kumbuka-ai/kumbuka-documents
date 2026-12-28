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
import ai.kumbuka.documents.contract.OutlineCalls.Surface;
import ai.kumbuka.documents.domain.ExportFailure;
import ai.kumbuka.documents.domain.ExportJobView;
import ai.kumbuka.documents.domain.ExportRun;
import ai.kumbuka.documents.platform.CallerPermissions;
import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import io.restassured.path.json.JsonPath;
import jakarta.inject.Inject;
import io.restassured.response.Response;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import static ai.kumbuka.documents.contract.ExportCalls.bucket;
import static ai.kumbuka.documents.contract.ExportCalls.ended;
import static ai.kumbuka.documents.contract.ExportCalls.entries;
import static ai.kumbuka.documents.contract.ExportCalls.exportKeys;
import static ai.kumbuka.documents.contract.ExportCalls.key;
import static ai.kumbuka.documents.contract.ExportCalls.read;
import static ai.kumbuka.documents.contract.ExportCalls.sha256;
import static ai.kumbuka.documents.contract.ExportCalls.start;
import static ai.kumbuka.documents.contract.ExportCalls.started;
import static ai.kumbuka.documents.contract.ExportCalls.text;
import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The export of a scope (REA-0001 S13), against the running service,
 * PostgreSQL under the runtime role and SeaweedFS, called from the console
 * without a delegated identity: a start answers the job {@code 202}, its run
 * writes the archive into the bucket of the scope -- laid down where it is
 * absent -- and ends the job {@code done}; the parts are read back from the
 * store and opened, every unit is compared with a literal written here from
 * rows laid down past every policy with literal values, and every checksum
 * of the manifest and the digest of the job are computed again over the bytes
 * read back. A filter selects what query selects with it, the trash only
 * where it names {@code existence}; an empty scope, and a locked and an
 * archived one, are exported; a second start while a job runs is refused with
 * {@code EXPORT_RUNNING}, naming that job; of two starts at the same time one
 * lays a job down; an overdue job of either state frees its scope; a
 * conditional change of a job found in another state changes no row of the
 * database; an archive is no object of the attachment store; and a document
 * laid down through create with values of declared fields stands in the
 * archive with the number of its schema version and every value, a number as
 * the string of its exact decimal. A job is held running by a
 * row lock the test takes on a document of its scope, under which the run
 * waits to read its unit.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@WithTestResource(ObjectStoreResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
@OidcSecurity(claims = @Claim(key = "azp", value = WithoutRealm.CONSOLE))
class ExportIT {

    private static final String TENANT = DatabaseResource.TENANT;

    @Inject
    ExportRun run;
    private static final ExecutorService CALLERS = Executors.newFixedThreadPool(2);

    /** The members an answer about a job may carry, and nothing else: no number of anything. */
    private static final List<String> MEMBERS = List.of("path", "job", "state", "filter", "requested_by",
        "created_at", "started_at", "finished_at", "error", "archive_digest");

    @AfterAll
    static void stopTheCallers() {
        CALLERS.shutdownNow();
    }

    @Test
    void a_scope_is_exported_into_its_bucket_and_every_unit_and_checksum_holds() {
        String scope = "export-full";
        String scopeId = DatabaseResource.scope(scope);
        seeded(scopeId);
        assertThat(ObjectStoreResource.stands(bucket(scopeId))).as("a scope without a bucket").isFalse();

        Response start = start(scope, "{}");
        assertThat(start.statusCode()).as(start.asString()).isEqualTo(202);
        String job = start.jsonPath().getString("job");
        assertThat(job).matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");
        assertThat(start.jsonPath().getString("path")).isEqualTo("/api/export-full/admin/exports/" + job);
        assertThat(start.jsonPath().getString("requested_by")).isEqualTo(DatabaseResource.WRITER);
        assertThat(start.jsonPath().getString("created_at")).isNotBlank();
        assertThat(start.jsonPath().getMap("$")).as("no filter was sent, none is answered")
            .doesNotContainKey("filter");
        assertThat(start.jsonPath().getMap("$").keySet()).isSubsetOf(MEMBERS);

        Response done = ended(scope, job);
        assertThat(done.jsonPath().getString("state")).as(done.asString()).isEqualTo("done");
        assertThat(done.jsonPath().getMap("$").keySet()).as("a done job carries no error and no number")
            .containsExactlyInAnyOrder("path", "job", "state", "requested_by", "created_at", "started_at",
                "finished_at", "archive_digest");
        assertThat(exportKeys(scopeId)).as("the parts and the manifest under export/<job>/")
            .containsExactlyInAnyOrder(key(job, "part-1.zip"), key(job, "manifest.json"));

        byte[] manifestBytes = ObjectStoreResource.bytes(bucket(scopeId), key(job, "manifest.json"));
        assertThat(done.jsonPath().getString("archive_digest")).as("the digest of the job is the SHA-256 of the "
            + "bytes of the manifest").isEqualTo(sha256(manifestBytes));
        JsonPath manifest = JsonPath.from(text(manifestBytes));
        assertThat(manifest.getMap("$").keySet()).as("no sum and no number in the manifest")
            .containsExactlyInAnyOrder("format", "scope", "job", "trash_included", "created_at", "finished_at",
                "parts");
        assertThat(manifest.getString("format")).isEqualTo("kumbuka-documents-export/1");
        assertThat(manifest.getString("scope")).isEqualTo(scope);
        assertThat(manifest.getString("job")).isEqualTo(job);
        assertThat(manifest.getBoolean("trash_included")).isFalse();
        assertThat(Instant.parse(manifest.getString("created_at")))
            .isEqualTo(Instant.parse(done.jsonPath().getString("created_at")));
        assertThat(manifest.getList("parts")).hasSize(1);
        byte[] part = ObjectStoreResource.bytes(bucket(scopeId), key(job, "part-1.zip"));
        assertThat(manifest.getString("parts[0].name")).isEqualTo("part-1.zip");
        assertThat(manifest.getLong("parts[0].size")).isEqualTo(part.length);
        assertThat(manifest.getString("parts[0].sha256")).isEqualTo(sha256(part));

        Map<String, byte[]> units = entries(scopeId, job, "part-1.zip");
        assertThat(units.keySet()).as("the live documents, by slug, the one in the trash left out")
            .containsExactly("default/alpha.json", "default/beta.json");
        assertThat(text(units.get("default/alpha.json"))).isEqualTo(alpha(scope));
        assertThat(text(units.get("default/beta.json"))).isEqualTo(beta(scope));
        assertThat(manifest.getList("parts[0].units.entry")).containsExactly("default/alpha.json",
            "default/beta.json");
        assertThat(manifest.getList("parts[0].units.address")).containsExactly(
            "documents://" + scope + "/default/alpha", "documents://" + scope + "/default/beta");
        assertThat(manifest.getList("parts[0].units.sha256")).containsExactly(
            sha256(units.get("default/alpha.json")), sha256(units.get("default/beta.json")));
        assertThat(ObjectStoreResource.stands(bucket(scopeId))).as("the bucket was laid down").isTrue();

        Response again = read(scope, job);
        assertThat(again.asString()).as("the read answers the job as it stands").isEqualTo(done.asString());
    }

    @Test
    void a_document_with_declared_values_is_exported_with_its_schema_version_and_every_value_exactly() {
        String scope = "export-values";
        String scopeId = DatabaseResource.scope(scope);
        long version = ValueCalls.declared(scope, "valued", "{\"amount\":{\"type\":\"number\"},"
            + "\"amounts\":{\"type\":\"number\",\"many\":true},\"at\":{\"type\":\"datetime\"},"
            + "\"span\":{\"type\":\"duration\"},\"labels\":{\"type\":\"text\",\"many\":true},"
            + "\"empty\":{\"type\":\"text\",\"many\":true}}");
        assertThat(version).isEqualTo(1);
        ValueCalls.created(Surface.REST, scope, "valued", "carrier", "{\"amount\":1.50,"
            + "\"amounts\":[0.123456789012345678901234567890,1e3],\"at\":\"2026-12-20T10:18:00+01:00\","
            + "\"span\":\"PT90M\",\"labels\":[\"b\",\"a\"],\"empty\":[]}");

        String job = started(scope, "{}");
        Response done = ended(scope, job);
        assertThat(done.jsonPath().getString("state")).as(done.asString()).isEqualTo("done");
        Map<String, byte[]> units = entries(scopeId, job, "part-1.zip");
        assertThat(units.keySet()).containsExactly("valued/carrier.json");
        String unit = text(units.get("valued/carrier.json"));
        assertThat(unit).as("the number of the schema version the document carries").contains("\"schema_version\":1,");
        assertThat(unit).as("every value in its answer form, a number as the string of its exact decimal with its "
            + "scale, the empty list as [], the members in the order of RFC 8785")
            .contains("\"values\":{\"amount\":\"1.50\",\"amounts\":[\"0.123456789012345678901234567890\",\"1000\"],"
                + "\"at\":\"2026-12-20T09:18:00.000Z\",\"empty\":[],\"labels\":[\"b\",\"a\"],"
                + "\"span\":\"PT1H30M\"}");
    }

    @Test
    void the_values_of_a_section_and_a_field_a_later_version_withdrew_are_exported_as_stored() {
        String scope = "export-section-values";
        String scopeId = DatabaseResource.scope(scope);
        ValueCalls.declared(scope, "valued", "{\"note\":{\"type\":\"text\"},\"amount\":{\"type\":\"number\"}}");
        ValueCalls.created(Surface.REST, scope, "valued", "carrier", "{\"note\":\"kept\"}");
        ValueCalls.written(Surface.REST, scope, "valued", "carrier", "intro", null, "{\"title\":\"Intro\","
            + "\"body\":\"Text.\"}", "{\"note\":\"on the section\",\"amount\":1.50}");
        ValueCalls.written(Surface.REST, scope, "valued", "carrier", "outro", null, "{\"title\":\"Outro\","
            + "\"body\":\"Text.\"}", null);
        assertThat(ValueCalls.declared(scope, "valued", "{\"amount\":{\"type\":\"number\"}}"))
            .as("version 2 withdraws note").isEqualTo(2);

        String job = started(scope, "{}");
        Response done = ended(scope, job);
        assertThat(done.jsonPath().getString("state")).as(done.asString()).isEqualTo("done");
        String unit = text(entries(scopeId, job, "part-1.zip").get("valued/carrier.json"));
        assertThat(unit).as("the document carries version 1 and its withdrawn field")
            .contains("\"schema_version\":1,").contains("\"values\":{\"note\":\"kept\"}");
        assertThat(unit).as("every section writes its values in the answer form, a number as the string of its "
            + "decimal, the withdrawn field among them, the empty object where it holds none")
            .contains("\"values\":{\"amount\":\"1.50\",\"note\":\"on the section\"}")
            .contains("\"title\":\"Outro\",\"updated_at\"").containsPattern("\"values\":\\{},\"version\":1}}]}$");
    }

    @Test
    void a_filter_selects_what_query_selects_and_the_trash_only_where_it_names_existence() {
        String scope = "export-filtered";
        String scopeId = DatabaseResource.scope(scope);
        seeded(scopeId);

        String bySlug = started(scope, "{\"filter\":\"slug eq 'beta'\"}");
        Response slugged = ended(scope, bySlug);
        assertThat(slugged.jsonPath().getString("state")).as(slugged.asString()).isEqualTo("done");
        assertThat(slugged.jsonPath().getString("filter")).as("the filter as sent").isEqualTo("slug eq 'beta'");
        assertThat(entries(scopeId, bySlug, "part-1.zip").keySet()).containsExactly("default/beta.json");
        JsonPath slugManifest = manifest(scopeId, bySlug);
        assertThat(slugManifest.getString("filter")).isEqualTo("slug eq 'beta'");
        assertThat(slugManifest.getBoolean("trash_included")).isFalse();

        String trashed = started(scope, "{\"filter\":\"existence eq 'trashed'\"}");
        assertThat(ended(scope, trashed).jsonPath().getString("state")).isEqualTo("done");
        Map<String, byte[]> inTrash = entries(scopeId, trashed, "part-1.zip");
        assertThat(inTrash.keySet()).as("the trash, where the filter names existence")
            .containsExactly("default/gamma.json");
        assertThat(text(inTrash.get("default/gamma.json"))).isEqualTo(gamma(scope));
        assertThat(manifest(scopeId, trashed).getBoolean("trash_included")).isTrue();

        String byPerson = started(scope, "{\"filter\":\"creator eq '" + DatabaseResource.WRITER + "'\"}");
        assertThat(ended(scope, byPerson).jsonPath().getString("state")).isEqualTo("done");
        assertThat(entries(scopeId, byPerson, "part-1.zip").keySet())
            .as("a field naming a person is admitted as in query").containsExactly("default/alpha.json");

        Response query = given().queryParam("target", "document").queryParam("filter", "creator eq '"
            + DatabaseResource.WRITER + "'").get("/api/" + scope + "/*");
        assertThat(query.jsonPath().getList("objects.address")).as("what query selects with the same filter")
            .containsExactly("documents://" + scope + "/default/alpha");
    }

    @Test
    void an_empty_scope_has_a_manifest_without_a_part_and_is_done() {
        String scope = "export-empty";
        String scopeId = DatabaseResource.scope(scope);

        String job = started(scope, "");
        Response done = ended(scope, job);

        assertThat(done.jsonPath().getString("state")).as(done.asString()).isEqualTo("done");
        assertThat(exportKeys(scopeId)).containsExactly(key(job, "manifest.json"));
        assertThat(manifest(scopeId, job).getList("parts")).isEmpty();
    }

    @Test
    void a_locked_and_an_archived_scope_are_exported() {
        for (String scope : List.of(DatabaseResource.LOCKED, DatabaseResource.ARCHIVED)) {
            String job = started(scope, "{}");
            assertThat(ended(scope, job).jsonPath().getString("state")).as("the export only reads: " + scope)
                .isEqualTo("done");
        }
    }

    @Test
    void a_second_start_while_a_job_runs_is_refused_naming_exactly_that_job() throws Exception {
        String scope = "export-busy";
        String scopeId = DatabaseResource.scope(scope);
        String document = held(scopeId, "busy");
        String job;
        try (Connection lock = locking(document)) {
            job = started(scope, "{}");

            Response second = start(scope, "{\"filter\":\"slug eq 'busy'\"}");

            assertThat(second.statusCode()).as(second.asString()).isEqualTo(409);
            assertThat(second.jsonPath().getString("reason")).isEqualTo("EXPORT_RUNNING");
            assertThat(second.jsonPath().getString("data.attempted")).isEqualTo("export");
            assertThat(second.jsonPath().getList("data.next")).hasSize(1);
            assertThat(second.jsonPath().getString("data.next[0].call"))
                .isEqualTo("export_read /api/export-busy/admin/exports/" + job);
            assertThat(second.jsonPath().getString("data.next[0].does")).isEqualTo("Reads the export job that waits "
                + "or runs in the scope, its state and, once it ended, its error or the digest of its archive.");
            assertThat(jobs(scopeId)).as("the refused start laid no job down").isEqualTo(1);
            Response named = given().get("/api/export-busy/admin/exports/" + job);
            assertThat(named.jsonPath().getString("state")).as(named.asString()).isIn("queued", "running");
            lock.rollback();
        }
        assertThat(ended(scope, job).jsonPath().getString("state")).isEqualTo("done");
    }

    @Test
    void two_starts_at_the_same_time_lay_down_one_job() throws Exception {
        for (int round = 0; round < 4; round++) {
            String scope = "export-race-" + round;
            String scopeId = DatabaseResource.scope(scope);
            String document = held(scopeId, "race");
            List<Response> answers;
            try (Connection lock = locking(document)) {
                answers = together(() -> start(scope, "{}"), () -> start(scope, "{}"));
                lock.rollback();
            }

            assertThat(answers.get(0).statusCode()).as(describe(answers)).isEqualTo(202);
            assertThat(answers.get(1).statusCode()).as(describe(answers)).isEqualTo(409);
            assertThat(answers.get(1).jsonPath().getString("reason")).isEqualTo("EXPORT_RUNNING");
            assertThat(answers.get(1).jsonPath().getString("data.next[0].call"))
                .endsWith(answers.get(0).jsonPath().getString("job"));
            assertThat(jobs(scopeId)).as("one job for the two starts").isEqualTo(1);
            ended(scope, answers.get(0).jsonPath().getString("job"));
        }
    }

    @Test
    void an_overdue_job_of_either_state_frees_its_scope_and_is_failed_with_its_deadline() {
        String waiting = UUID.randomUUID().toString();
        String waitingScope = "export-overdue-queued";
        String waitingId = DatabaseResource.scope(waitingScope);
        ExportCalls.seedJob(TENANT, waitingId, waiting, "queued", ago(61), ago(61));
        String running = UUID.randomUUID().toString();
        String runningScope = "export-overdue-running";
        String runningId = DatabaseResource.scope(runningScope);
        ExportCalls.seedJob(TENANT, runningId, running, "running", ago(120), ago(61));

        String afterWaiting = started(waitingScope, "{}");
        String afterRunning = started(runningScope, "{}");

        assertThat(ExportCalls.row(waiting)).as("failed first, started and finished at once")
            .isEqualTo("failed|DEADLINE_EXCEEDED|true|true");
        assertThat(ExportCalls.row(running)).isEqualTo("failed|DEADLINE_EXCEEDED|true|true");
        assertThat(ended(waitingScope, afterWaiting).jsonPath().getString("state")).isEqualTo("done");
        assertThat(ended(runningScope, afterRunning).jsonPath().getString("state")).isEqualTo("done");

        String readScope = "export-overdue-read";
        String readId = DatabaseResource.scope(readScope);
        String stale = UUID.randomUUID().toString();
        ExportCalls.seedJob(TENANT, readId, stale, "running", ago(90), ago(60));
        Response readOverdue = read(readScope, stale);
        assertThat(readOverdue.statusCode()).as(readOverdue.asString()).isEqualTo(200);
        assertThat(readOverdue.jsonPath().getString("state")).isEqualTo("failed");
        assertThat(readOverdue.jsonPath().getString("error")).isEqualTo("DEADLINE_EXCEEDED");
        assertThat(readOverdue.jsonPath().getMap("$")).doesNotContainKey("archive_digest");

        String fresh = UUID.randomUUID().toString();
        String freshScope = "export-not-overdue";
        String freshId = DatabaseResource.scope(freshScope);
        ExportCalls.seedJob(TENANT, freshId, fresh, "running", ago(90), ago(59));
        assertThat(read(freshScope, fresh).jsonPath().getString("state")).as("a minute short of the deadline")
            .isEqualTo("running");
        assertThat(start(freshScope, "{}").statusCode()).isEqualTo(409);
    }

    @Test
    void an_archive_is_reached_neither_by_the_delivery_of_attachments_nor_by_the_query_of_unreferenced_objects() {
        String scope = "export-no-attachment";
        String scopeId = DatabaseResource.scope(scope);
        seeded(scopeId);
        String job = started(scope, "{}");
        String digest = ended(scope, job).jsonPath().getString("archive_digest");
        assertThat(exportKeys(scopeId)).isNotEmpty();
        byte[] pdf = AttachmentCalls.pdf("export neighbour");
        assertThat(AttachmentCalls.uploaded(scope, pdf, "application/pdf").statusCode()).isEqualTo(201);

        Response byDigest = given().redirects().follow(false).get("/attachments/" + scope + "/export/" + digest);
        AttachmentCalls.refused(byDigest, "ADDRESS_MALFORMED", 400, "deliver");
        for (String path : List.of("/attachments/" + scope + "/export/" + job, "/attachments/" + scope + "/export/" + job
                    + "/manifest.json", "/attachments/" + scope + "/export/" + job + "/part-1.zip")) {
            Response delivered = given().redirects().follow(false).get(path);
            assertThat(delivered.statusCode()).as(path + ": " + delivered.asString()).isIn(400, 404);
            assertThat(delivered.header(AttachmentCalls.REDIRECT)).as("no redirect into the store").isNull();
        }
        Response unreferenced = AttachmentCalls.unreferenced(scope, Map.of("page_size", 200));
        assertThat(unreferenced.statusCode()).as(unreferenced.asString()).isEqualTo(200);
        assertThat(AttachmentCalls.paths(unreferenced)).as("the uploaded object alone, no key of the archive")
            .containsExactly("/attachments/" + scope + "/file/" + AttachmentCalls.sha256(pdf));
        assertThat(unreferenced.asString()).doesNotContain("/export/", "\"kind\":\"export\"", job);
    }

    @Test
    void a_new_start_after_a_done_and_after_a_failed_job_lays_down_a_new_job_and_leaves_the_old_one_as_it_is() {
        String doneScope = "export-after-done";
        DatabaseResource.scope(doneScope);
        String first = started(doneScope, "{}");
        Response done = ended(doneScope, first);
        assertThat(done.jsonPath().getString("state")).isEqualTo("done");

        String second = started(doneScope, "{}");

        assertThat(second).isNotEqualTo(first);
        assertThat(read(doneScope, first).asString()).as("the done job stays as it was").isEqualTo(done.asString());
        assertThat(ended(doneScope, second).jsonPath().getString("state")).isEqualTo("done");

        String failedScope = "export-after-failed";
        String failedId = DatabaseResource.scope(failedScope);
        String failed = UUID.randomUUID().toString();
        DatabaseResource.execute("INSERT INTO documents.export_job (id, tenant_id, scope_id, state, requested_by, "
            + "created_at, started_at, finished_at, error) VALUES ('" + failed + "', '" + TENANT + "', '" + failedId
            + "', 'failed', '" + DatabaseResource.WRITER + "', '" + ago(30) + "', '" + ago(29) + "', '" + ago(28)
            + "', 'UNEXPECTED_FAILURE')");
        Response before = read(failedScope, failed);

        String after = started(failedScope, "{}");

        assertThat(after).isNotEqualTo(failed);
        assertThat(read(failedScope, failed).asString()).as("the failed job stays as it was")
            .isEqualTo(before.asString());
        assertThat(ExportCalls.row(failed)).isEqualTo("failed|UNEXPECTED_FAILURE|true|true");
        assertThat(ended(failedScope, after).jsonPath().getString("state")).isEqualTo("done");
    }

    @Test
    void a_document_of_more_than_two_pages_of_sections_is_one_unit_with_every_section_in_its_order() {
        String scope = "export-long-document";
        String scopeId = DatabaseResource.scope(scope);
        String document = ExportCalls.seedDocument(TENANT, scopeId, ExportCalls.live("long"));
        DatabaseResource.execute("INSERT INTO documents.section (id, tenant_id, scope_id, document_id, slug, ordinal, "
            + "title, body, language_effective, availability, protected, existence, version, conflict_token, "
            + "created_at, updated_at) SELECT gen_random_uuid(), '" + TENANT + "', '" + scopeId + "', '" + document
            + "', 's' || n, n, 'T' || n, 'B' || n, 'en', 'active', false, 'live', 1, now(), now(), now() FROM "
            + "generate_series(1, 120) AS n");

        String job = started(scope, "{}");
        assertThat(ended(scope, job).jsonPath().getString("state")).isEqualTo("done");

        JsonPath unit = JsonPath.from(text(entries(scopeId, job, "part-1.zip").get("default/long.json")));
        List<String> expected = new ArrayList<>();
        for (int n = 1; n <= 120; n++) {
            expected.add("documents://" + scope + "/default/long/s" + n);
        }
        assertThat(unit.getList("sections.address")).as("three pages of sections, in the order of the outline")
            .containsExactlyElementsOf(expected);
        assertThat(unit.getString("sections[119].fields.body")).isEqualTo("B120");
    }

    @Test
    void a_conditional_change_of_a_job_found_in_another_state_changes_no_row() {
        UUID tenant = UUID.fromString(TENANT);
        String running = UUID.randomUUID().toString();
        ExportCalls.seedJob(TENANT, DatabaseResource.scope("export-conditional-running"), running, "running",
            ago(2), ago(1));
        String waiting = UUID.randomUUID().toString();
        ExportCalls.seedJob(TENANT, DatabaseResource.scope("export-conditional-queued"), waiting, "queued", ago(2),
            ago(2));
        ExportJobView runningJob = run.job(tenant, UUID.fromString(running)).orElseThrow();
        ExportJobView waitingJob = run.job(tenant, UUID.fromString(waiting)).orElseThrow();
        Instant now = Instant.now();

        assertThat(run.begin(tenant, runningJob, now)).as("a begin on a running job").isFalse();
        assertThat(run.finish(tenant, waitingJob, "0".repeat(64), now)).as("a finish on a waiting job").isFalse();
        assertThat(run.fail(tenant, runningJob, "queued", ExportFailure.DEADLINE_EXCEEDED, now))
            .as("a failure of a waiting job on a running one").isFalse();
        assertThat(ExportCalls.row(running)).as("no row changed").isEqualTo("running|-|true|false");
        assertThat(ExportCalls.row(waiting)).isEqualTo("queued|-|false|false");

        assertThat(run.fail(tenant, runningJob, "running", ExportFailure.UNEXPECTED_FAILURE, now)).isTrue();
        assertThat(ExportCalls.row(running)).isEqualTo("failed|UNEXPECTED_FAILURE|true|true");
        assertThat(run.finish(tenant, runningJob, "0".repeat(64), now)).as("a finish on a failed job").isFalse();
        assertThat(ExportCalls.row(running)).isEqualTo("failed|UNEXPECTED_FAILURE|true|true");
    }

    /**
     * Lays down, past every policy and with literal values, three documents
     * of the folder default of the scope {@code scopeId}: alpha, live, with a
     * tag, a machine field and two sections; beta, live, without a section;
     * gamma, in the trash.
     */
    private static void seeded(String scopeId) {
        String alpha = ExportCalls.seedDocument(TENANT, scopeId, document("alpha", "'Alpha  '",
            "'Cafe\u0301 and Caf\u00e9.'", "'en'", "NULL", "'live'", "NULL", "NULL", 2,
            "'2026-12-24T08:30:00.123456Z'", "'2026-12-24T08:00:00Z'", "'" + DatabaseResource.WRITER + "'",
            "'" + DatabaseResource.SECOND + "'"));
        ExportCalls.seedDocument(TENANT, scopeId, document("beta", "'Beta'", "'p'", "'de'", "'Short.'", "'live'",
            "NULL", "NULL", 1, "'2026-12-24T09:00:00Z'", "'2026-12-24T09:00:00Z'", "NULL", "NULL"));
        ExportCalls.seedDocument(TENANT, scopeId, document("gamma", "'Gamma'", "'p'", "'en'", "NULL", "'trashed'",
            "'" + DatabaseResource.WRITER + "'", "'2026-12-24T09:30:00Z'", 1, "'2026-12-24T09:30:00Z'",
            "'2026-12-24T09:10:00Z'", "NULL", "NULL"));
        Map<String, String> intro = section(alpha, "intro", 1, "'Intro'", "E'Line one\\r\\nLine two  \\r\\n'",
            "'active'", "'2027-01-01T00:00:00Z'", false, 1, "'2026-12-24T08:10:00Z'", "NULL");
        ExportCalls.seed("section", UUID.randomUUID().toString(), TENANT, scopeId, intro);
        Map<String, String> outro = section(alpha, "outro", 2, "'Outro'", "'Done.'", "'inactive'", "NULL", true, 3,
            "'2026-12-24T08:20:00Z'", "'" + DatabaseResource.WRITER + "'");
        ExportCalls.seed("section", UUID.randomUUID().toString(), TENANT, scopeId, outro);
        Map<String, String> tag = new LinkedHashMap<>();
        tag.put("document_id", "'" + alpha + "'");
        tag.put("token", "'team'");
        tag.put("created_at", "'2026-12-24T08:00:00Z'");
        ExportCalls.seed("tag_attachment", UUID.randomUUID().toString(), TENANT, scopeId, tag);
        Map<String, String> field = new LinkedHashMap<>();
        field.put("document_id", "'" + alpha + "'");
        field.put("name", "'summary'");
        field.put("value", "'\"Auto summary.\"'::jsonb");
        field.put("written_by", "'probe-agent'");
        field.put("model", "'model-a'");
        field.put("witnessed", "false");
        field.put("input_version", "1");
        field.put("written_at", "'2026-12-24T08:40:00Z'");
        ExportCalls.seed("machine_field", UUID.randomUUID().toString(), TENANT, scopeId, field);
    }

    private static Map<String, String> document(String slug, String title, String purpose, String language,
                                                String summary, String existence, String trashedBy,
                                                String trashedAt, long version, String changed, String created,
                                                String creator, String contributor) {
        Map<String, String> columns = new LinkedHashMap<>();
        columns.put("folder", "'default'");
        columns.put("slug", "'" + slug + "'");
        columns.put("title", title);
        columns.put("purpose", purpose);
        columns.put("language", language);
        columns.put("summary", summary);
        columns.put("existence", existence);
        columns.put("trashed_by", trashedBy);
        columns.put("trashed_at", trashedAt);
        columns.put("version", Long.toString(version));
        columns.put("conflict_token", changed);
        columns.put("created_at", created);
        columns.put("updated_at", changed);
        columns.put("creator", creator);
        columns.put("contributor", contributor);
        return columns;
    }

    private static Map<String, String> section(String document, String slug, long ordinal, String title, String body,
                                               String availability, String validUntil, boolean guarded, long version,
                                               String at, String person) {
        Map<String, String> columns = new LinkedHashMap<>();
        columns.put("document_id", "'" + document + "'");
        columns.put("slug", "'" + slug + "'");
        columns.put("ordinal", Long.toString(ordinal));
        columns.put("title", title);
        columns.put("body", body);
        columns.put("language_effective", "'en'");
        columns.put("availability", availability);
        columns.put("valid_until", validUntil);
        columns.put("protected", Boolean.toString(guarded));
        columns.put("existence", "'live'");
        columns.put("version", Long.toString(version));
        columns.put("conflict_token", at);
        columns.put("created_at", at);
        columns.put("updated_at", at);
        columns.put("creator", person);
        columns.put("contributor", person);
        return columns;
    }

    /** The unit of alpha of {@code scope}, written by hand in the canonical form of RFC 8785. */
    private static String alpha(String scope) {
        return "{\"address\":\"documents://" + scope + "/default/alpha\",\"conflict_token\":"
            + "\"2026-12-24T08:30:00.123456Z\",\"fields\":{\"contributor\":\"probe-second\",\"created_at\":"
            + "\"2026-12-24T08:00:00Z\",\"creator\":\"probe-writer\",\"derived\":{\"summary\":{\"provenance\":"
            + "{\"input_version\":1,\"model\":\"model-a\",\"witnessed\":false,\"written_at\":\"2026-12-24T08:40:00Z\","
            + "\"written_by\":\"probe-agent\"},\"value\":\"Auto summary.\"}},\"existence\":\"live\",\"language\":"
            + "\"en\",\"purpose\":\"Cafe\u0301 and Caf\u00e9.\",\"tags\":[\"team\"],\"title\":\"Alpha  \","
            + "\"updated_at\":\"2026-12-24T08:30:00.123456Z\",\"values\":{},\"version\":2},\"sections\":[{"
            + "\"address\":"
            + "\"documents://" + scope + "/default/alpha/intro\",\"conflict_token\":\"2026-12-24T08:10:00Z\","
            + "\"fields\":{\"availability\":\"active\",\"body\":\"Line one\\r\\nLine two  \\r\\n\",\"created_at\":"
            + "\"2026-12-24T08:10:00Z\",\"existence\":\"live\",\"language_effective\":\"en\",\"protected\":false,"
            + "\"slug\":\"intro\",\"tags\":[],\"title\":\"Intro\",\"updated_at\":\"2026-12-24T08:10:00Z\","
            + "\"valid_until\":\"2027-01-01T00:00:00Z\",\"values\":{},\"version\":1}},{\"address\":"
            + "\"documents://" + scope
            + "/default/alpha/outro\",\"conflict_token\":\"2026-12-24T08:20:00Z\",\"fields\":{\"availability\":"
            + "\"inactive\",\"body\":\"Done.\",\"contributor\":\"probe-writer\",\"created_at\":"
            + "\"2026-12-24T08:20:00Z\",\"creator\":\"probe-writer\",\"existence\":\"live\",\"language_effective\":"
            + "\"en\",\"protected\":true,\"slug\":\"outro\",\"tags\":[],\"title\":\"Outro\",\"updated_at\":"
            + "\"2026-12-24T08:20:00Z\",\"values\":{},\"version\":3}}]}";
    }

    /** The unit of beta of {@code scope}, written by hand in the canonical form of RFC 8785. */
    private static String beta(String scope) {
        return "{\"address\":\"documents://" + scope + "/default/beta\",\"conflict_token\":\"2026-12-24T09:00:00Z\","
            + "\"fields\":{\"created_at\":\"2026-12-24T09:00:00Z\",\"existence\":\"live\",\"language\":\"de\","
            + "\"purpose\":\"p\",\"summary\":\"Short.\",\"tags\":[],\"title\":\"Beta\",\"updated_at\":"
            + "\"2026-12-24T09:00:00Z\",\"values\":{},\"version\":1},\"sections\":[]}";
    }

    /** The unit of gamma of {@code scope}, in the trash, written by hand in the canonical form of RFC 8785. */
    private static String gamma(String scope) {
        return "{\"address\":\"documents://" + scope + "/default/gamma\",\"conflict_token\":\"2026-12-24T09:30:00Z\","
            + "\"fields\":{\"created_at\":\"2026-12-24T09:10:00Z\",\"existence\":\"trashed\",\"language\":\"en\","
            + "\"purpose\":\"p\",\"tags\":[],\"title\":\"Gamma\",\"trashed_at\":\"2026-12-24T09:30:00Z\","
            + "\"trashed_by\":\"probe-writer\",\"updated_at\":\"2026-12-24T09:30:00Z\",\"values\":{},\"version\":1},"
            + "\"sections\":[]}";
    }

    private static JsonPath manifest(String scopeId, String job) {
        return JsonPath.from(text(ObjectStoreResource.bytes(bucket(scopeId), key(job, "manifest.json"))));
    }

    /** Lays down a live document {@code slug} in the scope {@code scopeId} and answers its identity. */
    private static String held(String scopeId, String slug) {
        return ExportCalls.seedDocument(TENANT, scopeId, ExportCalls.live(slug));
    }

    /**
     * A connection of the runtime role whose transaction holds the row of the
     * document {@code id} locked, so that a run waits to read its unit; the
     * caller rolls it back.
     */
    private static Connection locking(String id) throws SQLException {
        Connection connection = DatabaseResource.openAsRuntime(TENANT, DatabaseResource.WRITER);
        try (Statement lock = connection.createStatement()) {
            lock.execute("SELECT id FROM document WHERE id = '" + id + "' FOR UPDATE");
        }
        return connection;
    }

    private static long jobs(String scopeId) {
        return DatabaseResource.asRuntime(TENANT, DatabaseResource.WRITER, "SELECT count(*) FROM export_job WHERE "
            + "scope_id = '" + scopeId + "'");
    }

    private static String ago(long minutes) {
        return Instant.now().minus(Duration.ofMinutes(minutes)).toString();
    }

    /** The answers of the two calls, released together, the success first. */
    private static List<Response> together(Supplier<Response> one, Supplier<Response> other) throws Exception {
        CyclicBarrier start = new CyclicBarrier(2);
        List<Future<Response>> running = new ArrayList<>();
        for (Supplier<Response> call : List.of(one, other)) {
            running.add(CALLERS.submit(() -> {
                start.await(10, TimeUnit.SECONDS);
                return call.get();
            }));
        }
        List<Response> answers = new ArrayList<>();
        for (Future<Response> answer : running) {
            answers.add(answer.get(30, TimeUnit.SECONDS));
        }
        answers.sort(Comparator.comparingInt(Response::statusCode));
        return answers;
    }

    private static String describe(List<Response> answers) {
        return answers.get(0).statusCode() + " " + answers.get(0).asString() + " / " + answers.get(1).statusCode()
            + " " + answers.get(1).asString();
    }
}
