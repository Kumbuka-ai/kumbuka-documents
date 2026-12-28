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

import java.util.Optional;
import java.util.UUID;

/**
 * The stable field definition of a folder (V9; REA-0002 D10): its name,
 * unique per folder for ever, its type, the name of its paired inverse or
 * none, the schema version it arose with, and the schema version from which
 * {@code acyclic} holds, or none. Laid down with the first schema version that
 * declares the name, and never changed but for the one setting of
 * {@code acyclic_from_version} ({@link #acyclicFrom(long)}): every column but
 * that one is mapped as not updatable, the runtime role holds UPDATE on that
 * column alone, and a trigger of V9 refuses a second change of it.
 */
@Entity
@Table(name = "field_definition")
public class FieldDefinition {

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

    @Column(name = "name", nullable = false, updatable = false)
    private String name;

    @Column(name = "type", nullable = false, updatable = false)
    private String type;

    @Column(name = "inverse", updatable = false)
    private @Nullable String inverse;

    @Column(name = "created_in", nullable = false, updatable = false)
    private long createdIn;

    @Column(name = "acyclic_from_version")
    private @Nullable Long acyclicFromVersion;

    /** For the ORM. */
    protected FieldDefinition() {
        this.id = new UUID(0, 0);
        this.scopeId = new UUID(0, 0);
        this.folderId = new UUID(0, 0);
        this.name = "";
        this.type = "";
    }

    /**
     * The definition of {@code field} in the folder {@code folderId}, arising
     * with the schema version {@code version}; {@code acyclic} holds from that
     * version where the field declares it.
     */
    FieldDefinition(UUID id, UUID scopeId, UUID folderId, FieldDeclaration field, long version) {
        this.id = id;
        this.scopeId = scopeId;
        this.folderId = folderId;
        this.name = field.name();
        this.type = field.type();
        this.inverse = field.inverse().orElse(null);
        this.createdIn = version;
        this.acyclicFromVersion = field.acyclic() ? version : null;
    }

    /** Its technical identity. */
    public UUID id() {
        return id;
    }

    /** The scope it belongs to. */
    public UUID scopeId() {
        return scopeId;
    }

    /** The folder it is a field of. */
    public UUID folderId() {
        return folderId;
    }

    /** Its name, unique in its folder. */
    public String name() {
        return name;
    }

    /** Its type, which the name keeps. */
    public String type() {
        return type;
    }

    /** The name of its paired inverse, fixed with the definition; empty for no pairing. */
    public Optional<String> inverse() {
        return Optional.ofNullable(inverse);
    }

    /** The number of the schema version it arose with. */
    public long createdIn() {
        return createdIn;
    }

    /** The number of the schema version from which {@code acyclic} holds; empty where it does not. */
    public Optional<Long> acyclicFrom() {
        return Optional.ofNullable(acyclicFromVersion);
    }

    /**
     * Records that {@code acyclic} holds from the schema version
     * {@code version} on, where it holds from no version yet.
     *
     * @throws IllegalStateException where it holds already: the version once recorded stays
     */
    void acyclicFrom(long version) {
        if (acyclicFromVersion != null) {
            throw new IllegalStateException("acyclic holds already, from the version once recorded");
        }
        this.acyclicFromVersion = version;
    }
}
