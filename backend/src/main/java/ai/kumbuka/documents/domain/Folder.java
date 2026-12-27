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
import org.hibernate.annotations.DynamicUpdate;
import org.hibernate.annotations.TenantId;
import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * The row of a folder of a scope (V3, V8; the data model, class Folder): a
 * selector the scope declares, with its title and its purpose (REA-0002 S1).
 * A scope has the folder {@code default} without a row (REA-0001 D8,
 * {@link Folders}); every other folder of a scope is a row, laid down by
 * {@code folder_create} on the administration surface.
 *
 * <p>The scope and the time of the insert are mapped as not updatable, so
 * that no update of the row writes them: a folder is withdrawn
 * ({@link #withdraw}) and restored ({@link #restore}), its title, its purpose
 * and its selector are changed by its declaration ({@link #declare}, V9), each
 * moving its time and its conflict token (C10.1), and the create of the first
 * document under it sets {@code first_document_at} once
 * ({@link #firstDocument}). An update writes the columns it changed and no
 * other ({@code @DynamicUpdate}). No call deletes a row: the runtime role
 * holds no DELETE on the table (V8).
 */
@Entity
@DynamicUpdate
@Table(name = "folder")
public class Folder {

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

    @Column(name = "selector", nullable = false)
    private String selector;

    @Column(name = "title", nullable = false)
    private String title;

    @Column(name = "purpose", nullable = false)
    private String purpose;

    @Column(name = "withdrawn", nullable = false)
    private boolean withdrawn;

    @Column(name = "conflict_token", nullable = false)
    private Instant conflictToken;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "first_document_at")
    private @Nullable Instant firstDocumentAt;

    /** For the ORM. */
    protected Folder() {
        this.id = new UUID(0, 0);
        this.scopeId = new UUID(0, 0);
        this.selector = "";
        this.title = "";
        this.purpose = "";
        this.conflictToken = Instant.EPOCH;
        this.createdAt = Instant.EPOCH;
        this.updatedAt = Instant.EPOCH;
    }

    /**
     * A folder created now: open, its time and its conflict token
     * {@code at}, no document under it yet.
     *
     * @param id      its technical identity
     * @param scopeId the scope it belongs to
     * @param draft   its selector, its title and its purpose
     * @param at      the time of the creation
     */
    Folder(UUID id, UUID scopeId, FolderDraft draft, Instant at) {
        this.id = id;
        this.scopeId = scopeId;
        this.selector = draft.selector();
        this.title = draft.title();
        this.purpose = draft.purpose();
        this.withdrawn = false;
        this.conflictToken = at;
        this.createdAt = at;
        this.updatedAt = at;
    }

    /** Its technical identity. */
    public UUID id() {
        return id;
    }

    /** The scope it belongs to. */
    public UUID scopeId() {
        return scopeId;
    }

    /** The selector of the folder, its name in an address. */
    public String selector() {
        return selector;
    }

    /** The title the folder carries. */
    public String title() {
        return title;
    }

    /** What the folder is for. */
    public String purpose() {
        return purpose;
    }

    /** Whether the folder is withdrawn: it takes no new document. */
    public boolean withdrawn() {
        return withdrawn;
    }

    /** The moment its conflict token names. */
    public Instant conflictToken() {
        return conflictToken;
    }

    /** When it was declared. */
    public Instant createdAt() {
        return createdAt;
    }

    /** When it last changed. */
    public Instant updatedAt() {
        return updatedAt;
    }

    /** When the first document was laid down under it; empty while none was. */
    public Optional<Instant> firstDocumentAt() {
        return Optional.ofNullable(firstDocumentAt);
    }

    /** Withdraws the open folder at {@code at}: its time and its conflict token move. */
    void withdraw(Instant at) {
        if (withdrawn) {
            throw new IllegalStateException("a withdrawn folder is not withdrawn again");
        }
        this.withdrawn = true;
        this.conflictToken = at;
        this.updatedAt = at;
    }

    /** Restores the withdrawn folder at {@code at}: its time and its conflict token move. */
    void restore(Instant at) {
        if (!withdrawn) {
            throw new IllegalStateException("an open folder is not restored");
        }
        this.withdrawn = false;
        this.conflictToken = at;
        this.updatedAt = at;
    }

    /**
     * Gives the folder {@code title}, {@code purpose} and {@code selector} by
     * its declaration at {@code at}: its time and its conflict token move. The
     * caller has decided that the declaration changes the folder and that the
     * selector is free and may be taken.
     */
    void declare(String title, String purpose, String selector, Instant at) {
        this.title = title;
        this.purpose = purpose;
        this.selector = selector;
        this.conflictToken = at;
        this.updatedAt = at;
    }

    /**
     * Records {@code at} as the time of the first document under the folder,
     * where none is recorded; a time once recorded stays. Neither its time
     * nor its conflict token moves: a document laid down under a folder
     * changes nothing a caller of the folder reads.
     */
    void firstDocument(Instant at) {
        if (firstDocumentAt == null) {
            this.firstDocumentAt = at;
        }
    }
}
