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
 * A value of a field of type {@code choice} in one membership (V9): its name,
 * unique within the membership, its description and its place. Immutable, as
 * its version is.
 */
@Entity
@Immutable
@Table(name = "schema_choice_value")
public class SchemaChoiceValue {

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

    @Column(name = "name", nullable = false, updatable = false)
    private String name;

    @Column(name = "description", updatable = false)
    private @Nullable String description;

    @Column(name = "ordinal", nullable = false, updatable = false)
    private int ordinal;

    /** For the ORM. */
    protected SchemaChoiceValue() {
        this.id = new UUID(0, 0);
        this.scopeId = new UUID(0, 0);
        this.schemaVersionFieldId = new UUID(0, 0);
        this.name = "";
    }

    /** The value {@code value} of the membership {@code member}, at {@code ordinal}. */
    SchemaChoiceValue(UUID id, UUID scopeId, UUID member, ChoiceValue value, int ordinal) {
        this.id = id;
        this.scopeId = scopeId;
        this.schemaVersionFieldId = member;
        this.name = value.name();
        this.description = value.description().orElse(null);
        this.ordinal = ordinal;
    }

    /** The membership it is a value of. */
    public UUID schemaVersionFieldId() {
        return schemaVersionFieldId;
    }

    /** Its place among the values of its membership, from 0. */
    public int ordinal() {
        return ordinal;
    }

    /** The value as a declaration names it. */
    public ChoiceValue value() {
        return new ChoiceValue(name, Optional.ofNullable(description));
    }
}
