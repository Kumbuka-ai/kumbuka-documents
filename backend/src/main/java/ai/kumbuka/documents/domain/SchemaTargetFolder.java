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

import java.util.Optional;
import java.util.UUID;

/**
 * A target folder of a membership of a field of type {@code ref} (V9): the
 * identity of a folder row of the same scope, never the text of its
 * selector, so that a rename of the target leaves the membership valid; or
 * {@code default}, which has no row (REA-0001 D8). Immutable, as its version
 * is.
 */
@Entity
@Immutable
@Table(name = "schema_target_folder")
public class SchemaTargetFolder {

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

    @Column(name = "schema_version_field_id", nullable = false, updatable = false)
    private UUID schemaVersionFieldId;

    @Column(name = "folder_id", updatable = false)
    private @Nullable UUID folderId;

    @Column(name = "target_default", nullable = false, updatable = false)
    private boolean targetDefault;

    @Column(name = "ordinal", nullable = false, updatable = false)
    private int ordinal;

    /** For the ORM. */
    protected SchemaTargetFolder() {
        this.id = new UUID(0, 0);
        this.scopeId = new UUID(0, 0);
        this.schemaVersionFieldId = new UUID(0, 0);
    }

    /** The target {@code folder} of the membership {@code member} at {@code ordinal}; empty for {@code default}. */
    SchemaTargetFolder(UUID id, UUID scopeId, UUID member, Optional<UUID> folder, int ordinal) {
        this.id = id;
        this.scopeId = scopeId;
        this.schemaVersionFieldId = member;
        this.folderId = folder.orElse(null);
        this.targetDefault = folder.isEmpty();
        this.ordinal = ordinal;
    }

    /** The membership it is a target of. */
    public UUID schemaVersionFieldId() {
        return schemaVersionFieldId;
    }

    /** The folder row it names; empty for {@code default}. */
    public Optional<UUID> folderId() {
        return Optional.ofNullable(folderId);
    }

    /** Its place among the targets of its membership, from 0. */
    public int ordinal() {
        return ordinal;
    }
}
