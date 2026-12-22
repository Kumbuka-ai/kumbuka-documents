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
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * A document: the head of the first kind of object of the service, as the
 * community edition holds it (the data model of both editions). Its address is
 * the scope, the folder and the slug; the slug is frozen at creation and unique
 * per scope and folder. The time is read from the injected clock, and the
 * conflict token is the moment of the last change (C10.1).
 *
 * <p>An edit changes the head -- title, purpose and summary -- and the order
 * of the sections through {@link #change}; the slug, the folder and the
 * language stay as laid down. A section appended or removed changes the
 * outline, which is data of the document, through {@link #touch}. A trash
 * moves it from live to the trash through {@link #trash}, which writes the
 * columns of the trash ({@code trashed_by}, {@code trashed_at}), and a restore
 * of the administration surface moves it back through {@link #restore}, which
 * empties them; folder, slug and address stay (REA-0001 S10, A5).
 */
@Entity
@Table(name = "document")
public class Document {

    /** The existence of a document that stands, as a create lays it down. */
    public static final String LIVE = "live";

    /** The existence of a document in the trash, which takes no write of its sections (REA-0001 S6). */
    public static final String TRASHED = "trashed";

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
    Document(UUID id, UUID scopeId, DocumentDraft draft, Instant now) {
        this.id = id;
        this.scopeId = scopeId;
        this.folder = draft.folder();
        this.slug = draft.slug();
        this.title = draft.title();
        this.purpose = draft.purpose();
        this.language = draft.language();
        this.existence = LIVE;
        this.version = 1;
        this.conflictToken = now;
        this.createdAt = now;
        this.updatedAt = now;
    }

    /**
     * Changes the head to {@code edit}, where the edit changes anything: the
     * fields it sends take their new values, the version rises by one, and the
     * time of the change becomes the conflict token and {@code updated_at}
     * (REA-0001 S6, C10.1). An edit whose every field equals what stands, and
     * whose order of the sections, where it sends one, is the order that
     * stands, changes nothing, neither the version nor the time nor the token.
     *
     * @param edit      what the call sends
     * @param reordered whether the edit gives the sections another order, which the caller has already placed
     * @param at        the time of the change, never earlier than the token it replaces
     * @return whether the document changed
     */
    boolean change(DocumentEdit edit, boolean reordered, Instant at) {
        boolean changes = reordered || edit.title().filter(text -> !text.equals(title)).isPresent()
            || edit.purpose().filter(text -> !text.equals(purpose)).isPresent()
            || edit.summary().filter(text -> !Objects.equals(text, summary)).isPresent();
        if (!changes) {
            return false;
        }
        edit.title().ifPresent(text -> this.title = text);
        edit.purpose().ifPresent(text -> this.purpose = text);
        edit.summary().ifPresent(text -> this.summary = text);
        this.version = version + 1;
        this.conflictToken = at;
        this.updatedAt = at;
        return true;
    }

    /**
     * Records a change of the outline that changes no field of the document --
     * a section appended by a write or taken out by a remove: the time and the
     * token move, the version stays, since no field of the document changed
     * (REA-0001 S6, the sections concept, section 8).
     *
     * @param at the time of the change, never earlier than the token it replaces
     */
    void touch(Instant at) {
        this.conflictToken = at;
        this.updatedAt = at;
    }

    /**
     * Moves it into the trash: its existence becomes {@code trashed},
     * {@code trashed_by} names {@code by} and {@code trashed_at}, the time and
     * the token become {@code at}; the version stays, since no field of its
     * content changed (REA-0001 S10, A5). Only a live document is moved; the
     * caller refuses one in the trash before.
     *
     * @param by the acting subject
     * @param at the time of the change, never earlier than the token it replaces
     */
    void trash(String by, Instant at) {
        if (trashed()) {
            throw new IllegalStateException("a document in the trash is not moved into it again");
        }
        this.existence = TRASHED;
        this.trashedBy = by;
        this.trashedAt = at;
        this.conflictToken = at;
        this.updatedAt = at;
    }

    /**
     * Brings it back from the trash: its existence becomes {@code live},
     * {@code trashed_by} and {@code trashed_at} become empty, the time and the
     * token become {@code at}; the version stays, since no field of its content
     * changed (REA-0001 S10, A5). Only a document in the trash is restored; the
     * caller refuses a live one before.
     *
     * @param at the time of the change, never earlier than the token it replaces
     */
    void restore(Instant at) {
        if (!trashed()) {
            throw new IllegalStateException("a live document is not restored");
        }
        this.existence = LIVE;
        this.trashedBy = null;
        this.trashedAt = null;
        this.conflictToken = at;
        this.updatedAt = at;
    }

    /** Whether it lies in the trash. */
    boolean trashed() {
        return TRASHED.equals(existence);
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
