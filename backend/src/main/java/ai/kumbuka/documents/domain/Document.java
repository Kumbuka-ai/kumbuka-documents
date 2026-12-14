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

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * A document: the head of the first kind of object of the service, as the
 * community edition holds it (the data model of both editions). Its address is
 * the scope, the folder and the slug; the slug is frozen at creation and unique
 * per scope and folder. The time is read from the injected clock, and the
 * conflict token is the moment of the last change (C10.1).
 *
 * <p>No call of this step changes a document once it stands, so the entity has
 * no method that does; the columns of the trash ({@code trashed_by},
 * {@code trashed_at}) and the summary stay empty until the calls that write
 * them arrive.
 */
@Entity
@Table(name = "document")
public class Document {

    /** The existence of a document that stands; the one state this step writes. */
    public static final String LIVE = "live";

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

    @Column(name = "folder", nullable = false, updatable = false)
    private String folder;

    @Column(name = "slug", nullable = false, updatable = false)
    private String slug;

    @Column(name = "title", nullable = false)
    private String title;

    @Column(name = "purpose", nullable = false)
    private String purpose;

    @Column(name = "language", nullable = false)
    private String language;

    /** The summary; absent where the document has none. */
    @Column(name = "summary")
    private @Nullable String summary;

    @Column(name = "existence", nullable = false)
    private String existence;

    @Column(name = "trashed_by")
    private @Nullable String trashedBy;

    @Column(name = "trashed_at")
    private @Nullable Instant trashedAt;

    @Column(name = "version", nullable = false)
    private long version;

    @Column(name = "conflict_token", nullable = false)
    private Instant conflictToken;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    /** For the ORM. */
    protected Document() {
        this.id = new UUID(0, 0);
        this.scopeId = new UUID(0, 0);
        this.folder = "";
        this.slug = "";
        this.title = "";
        this.purpose = "";
        this.language = "";
        this.existence = LIVE;
        this.conflictToken = Instant.EPOCH;
        this.createdAt = Instant.EPOCH;
        this.updatedAt = Instant.EPOCH;
    }

    /** A new document, live, at version 1, its conflict token the moment it is laid down. */
    Document(UUID id, UUID scopeId, String folder, String slug, String title, String purpose, String language,
             Instant now) {
        this.id = id;
        this.scopeId = scopeId;
        this.folder = folder;
        this.slug = slug;
        this.title = title;
        this.purpose = purpose;
        this.language = language;
        this.existence = LIVE;
        this.version = 1;
        this.conflictToken = now;
        this.createdAt = now;
        this.updatedAt = now;
    }

    /** Its internal identity, which no address names. */
    public UUID id() {
        return id;
    }

    /** The technical identity of its scope. */
    public UUID scopeId() {
        return scopeId;
    }

    public String folder() {
        return folder;
    }

    public String slug() {
        return slug;
    }

    public String title() {
        return title;
    }

    public String purpose() {
        return purpose;
    }

    public String language() {
        return language;
    }

    /** The summary; empty where the document has none. */
    public Optional<String> summary() {
        return Optional.ofNullable(summary);
    }

    public String existence() {
        return existence;
    }

    /** Who moved it to the trash; empty while it is live. */
    public Optional<String> trashedBy() {
        return Optional.ofNullable(trashedBy);
    }

    /** When it was moved to the trash; empty while it is live. */
    public Optional<Instant> trashedAt() {
        return Optional.ofNullable(trashedAt);
    }

    public long version() {
        return version;
    }

    public Instant conflictToken() {
        return conflictToken;
    }

    public Instant createdAt() {
        return createdAt;
    }

    public Instant updatedAt() {
        return updatedAt;
    }
}
