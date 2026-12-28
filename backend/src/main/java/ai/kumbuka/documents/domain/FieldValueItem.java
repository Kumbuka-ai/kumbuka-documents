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

import java.util.UUID;

/**
 * One element of the value of a declared field (V10): its position from 0
 * and the element as text in the form the service stores it
 * ({@link TypeCheck#stored}). A field that is not many holds one, a field that
 * is many one per element of its list, in its order. Immutable: it is laid
 * down with its value and deleted with it.
 */
@Entity
@Immutable
@Table(name = "field_value_item")
public class FieldValueItem {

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

    @Column(name = "field_value_id", nullable = false, updatable = false)
    private UUID fieldValueId;

    @Column(name = "position", nullable = false, updatable = false)
    private int position;

    @Column(name = "value", nullable = false, updatable = false)
    private String value;

    /** For the ORM. */
    protected FieldValueItem() {
        this.id = new UUID(0, 0);
        this.scopeId = new UUID(0, 0);
        this.fieldValueId = new UUID(0, 0);
        this.value = "";
    }

    /** The element {@code value} of {@code owner} at {@code position}. */
    FieldValueItem(UUID id, FieldValue owner, int position, String value) {
        this.id = id;
        this.scopeId = owner.scopeId();
        this.fieldValueId = owner.id();
        this.position = position;
        this.value = value;
    }

    /** Its technical identity. */
    public UUID id() {
        return id;
    }

    /** The value it is an element of. */
    public UUID fieldValueId() {
        return fieldValueId;
    }

    /** Its position in its value, from 0. */
    public int position() {
        return position;
    }

    /** The element as stored. */
    public String value() {
        return value;
    }
}
