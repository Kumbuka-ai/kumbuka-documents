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
 * The membership of a field definition in a schema version (V9; REA-0002
 * D10): its place in the declaration and what the version declares of the
 * field and may change from version to version -- {@code required},
 * {@code many}, the description, {@code maintained} and the resolution
 * obligation; the values of a choice and the target folders are rows of their
 * own ({@link SchemaChoiceValue}, {@link SchemaTargetFolder}). Immutable, as
 * its version is.
 */
@Entity
@Immutable
@Table(name = "schema_version_field")
public class SchemaVersionField {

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

    @Column(name = "schema_version_id", nullable = false, updatable = false)
    private UUID schemaVersionId;

    @Column(name = "field_definition_id", nullable = false, updatable = false)
    private UUID fieldDefinitionId;

    @Column(name = "ordinal", nullable = false, updatable = false)
    private int ordinal;

    @Column(name = "required", nullable = false, updatable = false)
    private boolean required;

    @Column(name = "many", nullable = false, updatable = false)
    private boolean many;

    @Column(name = "description", updatable = false)
    private @Nullable String description;

    @Column(name = "maintained", nullable = false, updatable = false)
    private String maintained;

    @Column(name = "resolution_obligation", nullable = false, updatable = false)
    private boolean resolutionObligation;

    /** For the ORM. */
    protected SchemaVersionField() {
        this.id = new UUID(0, 0);
        this.scopeId = new UUID(0, 0);
        this.schemaVersionId = new UUID(0, 0);
        this.fieldDefinitionId = new UUID(0, 0);
        this.maintained = FieldDeclaration.CALLER;
    }

    /** The membership of {@code definition} in {@code version}, as {@code field} declares it at {@code ordinal}. */
    SchemaVersionField(UUID id, SchemaVersion version, FieldDefinition definition, int ordinal,
                       FieldDeclaration field) {
        this.id = id;
        this.scopeId = version.scopeId();
        this.schemaVersionId = version.id();
        this.fieldDefinitionId = definition.id();
        this.ordinal = ordinal;
        this.required = field.required();
        this.many = field.many();
        this.description = field.description().orElse(null);
        this.maintained = field.maintained();
        this.resolutionObligation = field.resolution();
    }

    /** Its technical identity. */
    public UUID id() {
        return id;
    }

    /** The schema version it is a member of. */
    public UUID schemaVersionId() {
        return schemaVersionId;
    }

    /** The field definition it is the membership of. */
    public UUID fieldDefinitionId() {
        return fieldDefinitionId;
    }

    /** Its place in the declaration, from 0. */
    public int ordinal() {
        return ordinal;
    }

    /** Whether a document must carry the field. */
    public boolean required() {
        return required;
    }

    /** Whether the field takes a list of values. */
    public boolean many() {
        return many;
    }

    /** Its description; empty where the declaration gave none. */
    public Optional<String> description() {
        return Optional.ofNullable(description);
    }

    /** Who writes the value of the field. */
    public String maintained() {
        return maintained;
    }

    /** Whether a reference of the field carries the resolution obligation. */
    public boolean resolutionObligation() {
        return resolutionObligation;
    }
}
