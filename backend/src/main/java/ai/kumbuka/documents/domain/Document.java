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
 * <p>An edit changes the head -- title, purpose and summary -- through
 * {@link #change}, which also counts a new order of the sections and a
 * changed value of a declared field, both written by the caller before, as a
 * change of the document; the slug, the folder and the language stay as laid
 * down. The schema version changes by a raise alone ({@link #raise}), whose
 * column the repository writes by a statement of its own
 * ({@code DocumentRepository#raise}). A section appended or removed changes the
 * outline, which is data of the document, through {@link #touch}. A trash
 * moves it from live to the trash through {@link #trash}, which writes the
 * columns of the trash ({@code trashed_by}, {@code trashed_at}), and a restore
 * of the administration surface moves it back through {@link #restore}, which
 * empties them; folder, slug and address stay (REA-0001 S10, A5).
 *
 * <p>{@code creator} names the subject of the call that laid the document
 * down; it is set once, by the constructor, and never changed.
 * {@code contributor} names the subject of the call that last set
 * {@code updated_at}: every method that sets the time takes a {@link Stamp}
 * and sets both from it in one place ({@link #stamp}), so that neither moves
 * without the other. A document laid down before V7, or by the image before
 * it, carries neither; the next change of such a document sets
 * {@code contributor} and leaves {@code creator} empty. A change the image
 * before V7 makes moves {@code updated_at} and leaves {@code contributor} as
 * it stands.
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

    /** Who laid it down; empty for a document laid down before V7. Never changed after the insert. */
    @Column(name = "creator", updatable = false)
    private @Nullable String creator;

    /** Who made the last change of this service that set {@code updated_at}; see the class. */
    @Column(name = "contributor")
    private @Nullable String contributor;

    /**
     * The schema version it carries (V10): the version in force of its folder
     * when it was laid down, or when it was last raised; absent in
     * {@code default}, in a folder without a schema version and for a document
     * laid down before V10 and never raised. Mapped as not updatable, so that
     * no flush of a change of the document writes it: the raise sets it here
     * and the repository writes it by one statement of its own
     * ({@code DocumentRepository#raise}).
     */
    @Column(name = "schema_version_id", updatable = false)
    private @Nullable UUID schemaVersionId;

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

    /**
     * A new document, live, at version 1, its conflict token the moment it is
     * laid down, its {@code creator} and {@code contributor} the subject who
     * lays it down, without a schema version.
     */
    Document(UUID id, UUID scopeId, DocumentDraft draft, Stamp laid) {
        this(id, scopeId, draft, laid, Optional.empty());
    }

    /**
     * A new document as {@link #Document(UUID, UUID, DocumentDraft, Stamp)}
     * lays it down, carrying {@code schemaVersion}, the schema version in
     * force of its folder, where the folder has one (REA-0002 S4).
     */
    Document(UUID id, UUID scopeId, DocumentDraft draft, Stamp laid, Optional<UUID> schemaVersion) {
        this.id = id;
        this.schemaVersionId = schemaVersion.orElse(null);
        this.scopeId = scopeId;
        this.folder = draft.folder();
        this.slug = draft.slug();
        this.title = draft.title();
        this.purpose = draft.purpose();
        this.language = draft.language();
        this.existence = LIVE;
        this.version = 1;
        this.createdAt = laid.at();
        this.creator = laid.by();
        stamp(laid);
    }

    /**
     * Changes the head to {@code edit}, where the edit changes anything: the
     * fields it sends take their new values, the version rises by one, and the
     * time of the change becomes the conflict token and {@code updated_at},
     * its subject {@code contributor} (REA-0001 S6, C10.1). An edit whose every field equals what stands,
     * whose order of the sections, where it sends one, is the order that
     * stands, and whose values, where it sends them, are those that stand,
     * changes nothing, neither the version nor the time nor the token.
     *
     * @param edit      what the call sends
     * @param beyond    whether the edit changed the document beyond its head: gave the sections another order,
     *                  which the caller has already placed, or changed a value of a declared field, which the
     *                  caller has already written
     * @param change    who changes it and when, the time never earlier than the token it replaces
     * @return whether the document changed
     */
    boolean change(DocumentEdit edit, boolean beyond, Stamp change) {
        boolean changes = beyond || edit.title().filter(text -> !text.equals(title)).isPresent()
            || edit.purpose().filter(text -> !text.equals(purpose)).isPresent()
            || edit.summary().filter(text -> !Objects.equals(text, summary)).isPresent();
        if (!changes) {
            return false;
        }
        edit.title().ifPresent(text -> this.title = text);
        edit.purpose().ifPresent(text -> this.purpose = text);
        edit.summary().ifPresent(text -> this.summary = text);
        this.version = version + 1;
        stamp(change);
        return true;
    }

    /**
     * Raises it to the schema version {@code version}, the version in force
     * of its folder (REA-0002 S4): the version rises by one, and the time of
     * the change becomes the conflict token and {@code updated_at}, its
     * subject {@code contributor}. The caller has checked the values of the
     * document and of its sections against {@code version} before, and
     * writes the column through the repository, since the mapping does not.
     *
     * @param version the identity of the schema version it carries from now on
     * @param change  who raises it and when, the time never earlier than the token it replaces
     */
    void raise(UUID version, Stamp change) {
        this.schemaVersionId = version;
        this.version = this.version + 1;
        stamp(change);
    }

    /**
     * Records a change of the outline that changes no field of the document --
     * a section appended by a write or taken out by a remove: the time, the
     * token and {@code contributor} move, the version stays, since no field of
     * the document changed (REA-0001 S6, the sections concept, section 8).
     *
     * @param change who changes it and when, the time never earlier than the token it replaces
     */
    void touch(Stamp change) {
        stamp(change);
    }

    /**
     * Moves it into the trash: its existence becomes {@code trashed},
     * {@code trashed_by} and {@code contributor} name the subject of
     * {@code change}, and {@code trashed_at}, the time and the token become its
     * time; the version stays, since no field of its content changed (REA-0001
     * S10, A5). Only a live document is moved; the caller refuses one in the
     * trash before.
     *
     * @param change who moves it and when, the time never earlier than the token it replaces
     */
    void trash(Stamp change) {
        if (trashed()) {
            throw new IllegalStateException("a document in the trash is not moved into it again");
        }
        this.existence = TRASHED;
        this.trashedBy = change.by();
        this.trashedAt = change.at();
        stamp(change);
    }

    /**
     * Brings it back from the trash: its existence becomes {@code live},
     * {@code trashed_by} and {@code trashed_at} become empty, the time and the
     * token become the time of {@code change} and {@code contributor} its
     * subject; the version stays, since no field of its content changed
     * (REA-0001 S10, A5). Only a document in the trash is restored; the caller
     * refuses a live one before.
     *
     * @param change who restores it and when, the time never earlier than the token it replaces
     */
    void restore(Stamp change) {
        if (!trashed()) {
            throw new IllegalStateException("a live document is not restored");
        }
        this.existence = LIVE;
        this.trashedBy = null;
        this.trashedAt = null;
        stamp(change);
    }

    /**
     * The one place that sets {@code updated_at}: the time of {@code change}
     * becomes the conflict token and {@code updated_at}, its subject
     * {@code contributor}.
     */
    private void stamp(Stamp change) {
        this.conflictToken = change.at();
        this.updatedAt = change.at();
        this.contributor = change.by();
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

    /** Who laid it down; empty for a document laid down before V7. */
    public Optional<String> creator() {
        return Optional.ofNullable(creator);
    }

    /** Who made the last change of this service that set {@code updated_at} (see the class); empty where none did. */
    public Optional<String> contributor() {
        return Optional.ofNullable(contributor);
    }

    /** The schema version it carries; empty where it carries none (see the field). */
    public Optional<UUID> schemaVersionId() {
        return Optional.ofNullable(schemaVersionId);
    }
}
