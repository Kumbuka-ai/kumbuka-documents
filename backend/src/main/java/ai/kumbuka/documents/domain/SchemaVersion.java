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
import org.hibernate.annotations.Immutable;
import org.hibernate.annotations.TenantId;
import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.util.UUID;

/**
 * A schema version of a folder (V9; REA-0002 S2): its number, from 1 per
 * folder, the version of the meta-schema it was checked against (D9), and the
 * time it was laid down. Immutable: no column is updated, and the runtime role
 * holds neither UPDATE nor DELETE on the table, since a schema version is
 * never changed or removed.
 */
@Entity
@Immutable
@Table(name = "schema_version")
public class SchemaVersion {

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

    @Column(name = "folder_id", nullable = false, updatable = false)
    private UUID folderId;

    @Column(name = "number", nullable = false, updatable = false)
    private long number;

    @Column(name = "meta_schema_version", nullable = false, updatable = false)
    private int metaSchemaVersion;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    /** For the ORM. */
    protected SchemaVersion() {
        this.id = new UUID(0, 0);
        this.scopeId = new UUID(0, 0);
        this.folderId = new UUID(0, 0);
        this.createdAt = Instant.EPOCH;
    }

    SchemaVersion(UUID id, UUID scopeId, UUID folderId, long number, int metaSchemaVersion, Instant at) {
        this.id = id;
        this.scopeId = scopeId;
        this.folderId = folderId;
        this.number = number;
        this.metaSchemaVersion = metaSchemaVersion;
        this.createdAt = at;
    }

    /** Its technical identity. */
    public UUID id() {
        return id;
    }

    /** The scope it belongs to. */
    public UUID scopeId() {
        return scopeId;
    }

    /** The folder it is a version of. */
    public UUID folderId() {
        return folderId;
    }

    /** Its number, from 1 per folder. */
    public long number() {
        return number;
    }

    /** The version of the meta-schema it was checked against. */
    public int metaSchemaVersion() {
        return metaSchemaVersion;
    }

    /** When it was laid down. */
    public Instant createdAt() {
        return createdAt;
    }
}
