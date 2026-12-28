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
 * The value of a declared field on its owner (V10; the data model of both
 * editions, class FieldValue): the field definition it is a value of, and its
 * owner, a document or a section. Its elements are rows of their own
 * ({@link FieldValueItem}); a field that is many and holds the empty list is
 * a value without an element, distinct from a field never written, which has
 * no value (DEC-0060 C4). No column is updated: the runtime role holds no
 * UPDATE on the table, and a field written anew is a value deleted and laid
 * down again (DEC-0060 C3). It carries no {@code @Immutable}: the edit deletes
 * it with a bulk statement of the query language, which the ORM guards on an
 * entity marked immutable (its setting
 * {@code hibernate.query.immutable_entity_update_query_handling_mode}). A
 * document writes its values through create, edit and raise, a section its
 * own through write.
 */
@Entity
@Table(name = "field_value")
public class FieldValue {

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

    /** The document it is a value of; absent where its owner is a section. */
    @Column(name = "document_id", updatable = false)
    private @Nullable UUID documentId;

    /** The section it is a value of; absent where its owner is a document. */
    @Column(name = "section_id", updatable = false)
    private @Nullable UUID sectionId;

    @Column(name = "field_definition_id", nullable = false, updatable = false)
    private UUID fieldDefinitionId;

    /** For the ORM. */
    protected FieldValue() {
        this.id = new UUID(0, 0);
        this.scopeId = new UUID(0, 0);
        this.fieldDefinitionId = new UUID(0, 0);
    }

    /** A new value of the field definition {@code fieldDefinitionId} on the document {@code document}. */
    FieldValue(UUID id, Document document, UUID fieldDefinitionId) {
        this.id = id;
        this.scopeId = document.scopeId();
        this.documentId = document.id();
        this.fieldDefinitionId = fieldDefinitionId;
    }

    /** A new value of the field definition {@code fieldDefinitionId} on the section {@code section}. */
    FieldValue(UUID id, Section section, UUID fieldDefinitionId) {
        this.id = id;
        this.scopeId = section.scopeId();
        this.sectionId = section.id();
        this.fieldDefinitionId = fieldDefinitionId;
    }

    /** Its technical identity. */
    public UUID id() {
        return id;
    }

    /** The scope it belongs to. */
    public UUID scopeId() {
        return scopeId;
    }

    /** The document it is a value of; empty where its owner is a section. */
    public Optional<UUID> documentId() {
        return Optional.ofNullable(documentId);
    }

    /** The section it is a value of; empty where its owner is a document. */
    public Optional<UUID> sectionId() {
        return Optional.ofNullable(sectionId);
    }

    /** The field definition it is a value of. */
    public UUID fieldDefinitionId() {
        return fieldDefinitionId;
    }
}
