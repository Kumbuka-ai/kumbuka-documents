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
import io.restassured.response.Response;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.locks.LockSupport;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The calls on the export of a scope the contract tests make -- the start, the
 * listing, the read, the fetch of an object of an archive and the deletion of
 * a job, on REST, the one surface that carries them -- and what
 * they read of the store and the database around them: the job as it ends,
 * the objects of its archive, the entries of a part, and rows laid down past
 * every policy. The helpers that need a call to succeed -- {@code started},
 * {@code ended}, {@code listed}, the seeding -- fail loudly where it is
 * refused or a job does not end in time; {@code start}, {@code read},
 * {@code list}, {@code fetch} and {@code delete} answer what the service
 * answers, refusals among them. It holds no test.
 */
final class ExportCalls {

    /** How long a test waits for a job to end. */
    private static final Duration ENDING = Duration.ofSeconds(90);

    /** How long a test waits between two reads of a job that has not ended. */
    private static final Duration POLL = Duration.ofMillis(200);

    private ExportCalls() {
    }

    /** The path of the start of an export of {@code scope}. */
    static String exports(String scope) {
        return "/api/" + scope + "/admin/exports";
    }

    /** A start of an export of {@code scope} with {@code body}, as JSON. */
    static Response start(String scope, String body) {
        return given().contentType("application/json").body(body).post(exports(scope));
    }

    /** A start of an export of {@code scope} that is answered 202; answers the job. */
    static String started(String scope, String body) {
        Response started = start(scope, body);
        assertThat(started.statusCode()).as(started.asString()).isEqualTo(202);
        return started.jsonPath().getString("job");
    }

    /** A read of the job {@code job} of {@code scope}. */
    static Response read(String scope, String job) {
        return given().get(exports(scope) + "/" + job);
    }

    /** The job {@code job} of {@code scope} once it is done or failed, read on REST; fails loudly after a while. */
    static Response ended(String scope, String job) {
        Instant until = Instant.now().plus(ENDING);
        while (true) {
            Response read = read(scope, job);
            assertThat(read.statusCode()).as(read.asString()).isEqualTo(200);
            String state = read.jsonPath().getString("state");
            if ("done".equals(state) || "failed".equals(state)) {
                return read;
            }
            assertThat(Instant.now()).as("the job ends within " + ENDING + ": " + read.asString()).isBefore(until);
            LockSupport.parkNanos(POLL.toNanos());
        }
    }

    /** The bucket of the scope of identity {@code scopeId}. */
    static String bucket(String scopeId) {
        return ObjectStoreResource.bucket(scopeId);
    }

    /** The key of the object {@code name} of the archive of {@code job}: {@code export/<job>/<name>}. */
    static String key(String job, String name) {
        return "export/" + job + "/" + name;
    }

    /** The entries of the part {@code name} of the archive of {@code job} in the bucket of {@code scopeId}, in order. */
    static Map<String, byte[]> entries(String scopeId, String job, String name) {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(ObjectStoreResource.bytes(
                bucket(scopeId), key(job, name))))) {
            for (ZipEntry entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                entries.put(entry.getName(), zip.readAllBytes());
            }
        } catch (IOException unreadable) {
            throw new UncheckedIOException(unreadable);
        }
        return entries;
    }

    /** The text of {@code bytes} in UTF-8. */
    static String text(byte[] bytes) {
        return new String(bytes, StandardCharsets.UTF_8);
    }

    /** The SHA-256 of {@code bytes}, 64 lower-case hexadecimal digits, computed here. */
    static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException absent) {
            throw new IllegalStateException("no SHA-256 in this runtime", absent);
        }
    }

    /**
     * Lays down, past every policy, the export job {@code job} of the scope
     * {@code scopeId} of {@code tenant} in {@code state}, created at
     * {@code created} and, unless it waits, started at {@code started}: for a
     * test that needs a job no run carries.
     */
    static void seedJob(String tenant, String scopeId, String job, String state, String created, String started) {
        String startedAt = "queued".equals(state) ? "NULL" : "'" + started + "'";
        DatabaseResource.execute("INSERT INTO documents.export_job (id, tenant_id, scope_id, state, selection, "
            + "requested_by, created_at, started_at) VALUES ('" + job + "', '" + tenant + "', '" + scopeId + "', '"
            + state + "', NULL, '" + DatabaseResource.WRITER + "', '" + created + "', " + startedAt + ")");
    }

    /**
     * The row of the job {@code job} as the runtime role reads it in the bound
     * tenant: its state, its error or {@code -}, and whether it has started and
     * finished, joined by {@code |}.
     */
    static String row(String job) {
        return DatabaseResource.textAsRuntime(DatabaseResource.TENANT, DatabaseResource.WRITER, "SELECT state || '|' "
            + "|| coalesce(error, '-') || '|' || (started_at IS NOT NULL) || '|' || (finished_at IS NOT NULL) FROM "
            + "export_job WHERE id = '" + job + "'");
    }

    /**
     * Lays down, past every policy, a document of the scope {@code scopeId}
     * of {@code tenant} with the columns {@code columns} -- name to SQL
     * literal -- beside its identity, tenant and scope, and answers its
     * identity.
     */
    static String seedDocument(String tenant, String scopeId, Map<String, String> columns) {
        String id = java.util.UUID.randomUUID().toString();
        seed("document", id, tenant, scopeId, columns);
        return id;
    }

    /** The columns of a live document {@code slug} of the folder default, laid down now, of version 1. */
    static Map<String, String> live(String slug) {
        Map<String, String> columns = new LinkedHashMap<>();
        columns.put("folder", "'default'");
        columns.put("slug", "'" + slug + "'");
        columns.put("title", "'t'");
        columns.put("purpose", "'p'");
        columns.put("language", "'en'");
        columns.put("existence", "'live'");
        columns.put("version", "1");
        columns.put("conflict_token", "now()");
        columns.put("created_at", "now()");
        columns.put("updated_at", "now()");
        return columns;
    }

    /** Lays down, past every policy, a row of {@code table} with the identity {@code id} and {@code columns}. */
    static void seed(String table, String id, String tenant, String scopeId, Map<String, String> columns) {
        StringBuilder names = new StringBuilder("id, tenant_id, scope_id");
        StringBuilder values = new StringBuilder("'" + id + "', '" + tenant + "', '" + scopeId + "'");
        columns.forEach((name, value) -> {
            names.append(", ").append(name);
            values.append(", ").append(value);
        });
        DatabaseResource.execute("INSERT INTO documents." + table + " (" + names + ") VALUES (" + values + ")");
    }

    /** A listing of the export jobs of {@code scope} with {@code parameters} in its query. */
    static Response list(String scope, Map<String, ?> parameters) {
        return given().queryParams(parameters).get(exports(scope));
    }

    /** The path of the object {@code file} of the archive of the job {@code job} of {@code scope}. */
    static String filePath(String scope, String job, String file) {
        return exports(scope) + "/" + job + "/" + file;
    }

    /** A fetch of the object {@code file} of the archive of the job {@code job} of {@code scope}, no redirect followed. */
    static Response fetch(String scope, String job, String file) {
        return given().redirects().follow(false).get(filePath(scope, job, file));
    }

    /** A deletion of the job {@code job} of {@code scope}, without a body. */
    static Response delete(String scope, String job) {
        return given().delete(exports(scope) + "/" + job);
    }

    /**
     * The jobs of {@code scope} the listing hands out, following its cursors
     * with {@code pageSize}, each page answered 200 and of exactly
     * {@code {objects, next_cursor}}; answers the identities in their order.
     */
    static List<String> listed(String scope, int pageSize) {
        List<String> jobs = new java.util.ArrayList<>();
        String after = null;
        for (int page = 0; page < 100; page++) {
            Map<String, Object> parameters = new LinkedHashMap<>();
            parameters.put("page_size", pageSize);
            if (after != null) {
                parameters.put("after", after);
            }
            Response listed = list(scope, parameters);
            assertThat(listed.statusCode()).as(listed.asString()).isEqualTo(200);
            assertThat(listed.jsonPath().getMap("$").keySet()).as("a page is objects and its cursor, nothing more")
                .isSubsetOf("objects", "next_cursor").contains("objects");
            jobs.addAll(listed.jsonPath().getList("objects.job"));
            after = listed.jsonPath().getString("next_cursor");
            if (after == null) {
                return jobs;
            }
        }
        throw new AssertionError("the listing of " + scope + " did not end within 100 pages");
    }

    /**
     * Lays down, past every policy, the export job {@code job} of the scope
     * {@code scopeId} of {@code tenant} that ended: {@code done} with the
     * digest {@code digest}, or {@code failed} with the fixed error
     * {@code UNEXPECTED_FAILURE}, created at {@code created}, started a second
     * and finished two seconds after it: for a test that needs an ended job no
     * run carried.
     */
    static void seedEnded(String tenant, String scopeId, String job, String state, String created, String digest) {
        boolean done = "done".equals(state);
        DatabaseResource.execute("INSERT INTO documents.export_job (id, tenant_id, scope_id, state, selection, "
            + "requested_by, created_at, started_at, finished_at, error, archive_digest) VALUES ('" + job + "', '"
            + tenant + "', '" + scopeId + "', '" + state + "', NULL, '" + DatabaseResource.WRITER + "', '" + created
            + "', timestamptz '" + created + "' + interval '1 second', timestamptz '" + created
            + "' + interval '2 seconds', " + (done ? "NULL" : "'UNEXPECTED_FAILURE'") + ", "
            + (done ? "'" + digest + "'" : "NULL") + ")");
    }

    /** How many rows of {@code export_job} carry the identity {@code job}, whatever their tenant, read past every policy. */
    static long rows(String job) {
        return DatabaseResource.countPastPolicies("SELECT count(*) FROM documents.export_job WHERE id = '" + job + "'");
    }

    /** The keys of the bucket of the scope {@code scopeId} under {@code export/<job>/}. */
    static List<String> jobKeys(String scopeId, String job) {
        return exportKeys(scopeId).stream().filter(key -> key.startsWith("export/" + job + "/")).toList();
    }

    /** The keys of the bucket of the scope {@code scopeId} under {@code export/}. */
    static List<String> exportKeys(String scopeId) {
        return ObjectStoreResource.keys(bucket(scopeId)).stream().filter(key -> key.startsWith("export/")).toList();
    }
}
