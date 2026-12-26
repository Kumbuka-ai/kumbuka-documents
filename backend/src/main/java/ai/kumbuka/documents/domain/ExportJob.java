/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import ai.kumbuka.documents.tenancy.StringUuidConverter;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.TenantId;
import org.jspecify.annotations.Nullable;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.UUID;

/**
 * The export job of a scope (REA-0001 S13; the data model of both editions,
 * class ExportJob), the row of {@code export_job} of V4: the scope it
 * exports, its state, the filter it was started with, who started it, its
 * times, and, once it ended, the fixed error of a failure or the digest of
 * its archive. The database holds the state on the row (the checks of V4).
 *
 * <p>The entity is laid down {@code queued} by the start and changed
 * afterwards only by conditional statements of the repository, each on the
 * state it expects ({@code repository.ExportJobRepository}), never by a
 * setter: a change that finds the row in another state changes nothing.
 *
 * <p>A job that is still {@code queued} {@value #LIMIT_MINUTES} minutes after
 * its {@code created_at}, or still {@code running} that long after its
 * {@code started_at}, is overdue ({@link #overdue}): the run that carried it
 * is taken for gone, and the job counts as aborted.
 */
@Entity
@Table(name = "export_job")
public class ExportJob {

    /** A job that waits for its run. */
    public static final String QUEUED = "queued";

    /** A job whose run has begun. */
    public static final String RUNNING = "running";

    /** A job whose archive lies in the store, its manifest last. */
    public static final String DONE = "done";

    /** A job that ended without an archive. */
    public static final String FAILED = "failed";

    /** The minutes a job may wait, and the minutes it may run, before it is overdue. */
    public static final long LIMIT_MINUTES = 60;

    /** The time a job may wait, and the time it may run, before it is overdue (REA-0001 A4, provisional). */
    public static final Duration LIMIT = Duration.ofMinutes(LIMIT_MINUTES);

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    /** The tenancy axis, layer 1 of the enforcement model: set and filtered by the ORM. */
    @TenantId
    @Convert(converter = StringUuidConverter.class)
    @Column(name = "tenant_id", nullable = false, updatable = false)
    private @Nullable String tenantId;

    @Column(name = "scope_id", nullable = false, updatable = false)
    private UUID scopeId;

    @Column(name = "state", nullable = false)
    private String state;

    /** The filter as the start was sent it; null where it was sent none. */
    @Column(name = "selection", updatable = false)
    private @Nullable String selection;

    @Column(name = "requested_by", nullable = false, updatable = false)
    private String requestedBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "started_at")
    private @Nullable Instant startedAt;

    @Column(name = "finished_at")
    private @Nullable Instant finishedAt;

    @Column(name = "error")
    private @Nullable String error;

    @Column(name = "archive_digest")
    private @Nullable String archiveDigest;

    /** For the ORM. */
    protected ExportJob() {
        this.id = new UUID(0, 0);
        this.scopeId = new UUID(0, 0);
        this.state = QUEUED;
        this.requestedBy = "";
        this.createdAt = Instant.EPOCH;
    }

    /**
     * A job of the scope {@code scopeId} that waits for its run, started by
     * {@code requestedBy} at {@code createdAt}, with the filter
     * {@code selection} as the start was sent it.
     */
    ExportJob(UUID id, UUID scopeId, Optional<String> selection, String requestedBy, Instant createdAt) {
        this.id = id;
        this.scopeId = scopeId;
        this.state = QUEUED;
        this.selection = selection.orElse(null);
        this.requestedBy = requestedBy;
        this.createdAt = createdAt;
    }

    /**
     * Whether a job in {@code state}, created at {@code createdAt} and started
     * at {@code startedAt}, is overdue at {@code now}: {@code queued} and
     * created {@link #LIMIT} or longer ago, or {@code running} and started
     * {@link #LIMIT} or longer ago. A job that ended is never overdue.
     */
    static boolean overdue(String state, Instant createdAt, Optional<Instant> startedAt, Instant now) {
        return switch (state) {
            case QUEUED -> !now.isBefore(createdAt.plus(LIMIT));
            case RUNNING -> startedAt.filter(started -> !now.isBefore(started.plus(LIMIT))).isPresent();
            default -> false;
        };
    }

    public UUID id() {
        return id;
    }

    /** The tenant of the row, as the ORM laid it down and reads it. */
    public Optional<UUID> tenant() {
        return Optional.ofNullable(tenantId).map(UUID::fromString);
    }

    public UUID scopeId() {
        return scopeId;
    }

    public String state() {
        return state;
    }

    /** The filter as the start was sent it; empty where it was sent none. */
    public Optional<String> selection() {
        return Optional.ofNullable(selection);
    }

    public String requestedBy() {
        return requestedBy;
    }

    public Instant createdAt() {
        return createdAt.truncatedTo(ChronoUnit.MICROS);
    }

    public Optional<Instant> startedAt() {
        return Optional.ofNullable(startedAt).map(at -> at.truncatedTo(ChronoUnit.MICROS));
    }

    public Optional<Instant> finishedAt() {
        return Optional.ofNullable(finishedAt).map(at -> at.truncatedTo(ChronoUnit.MICROS));
    }

    /** The fixed error of a failed job ({@link ExportFailure}); empty otherwise. */
    public Optional<String> error() {
        return Optional.ofNullable(error);
    }

    /** The SHA-256 of the manifest of a done job, 64 lower-case hexadecimal digits; empty otherwise. */
    public Optional<String> archiveDigest() {
        return Optional.ofNullable(archiveDigest);
    }
}
