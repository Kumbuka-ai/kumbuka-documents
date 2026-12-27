/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.repository;

import ai.kumbuka.documents.domain.FieldDefinition;
import ai.kumbuka.documents.domain.SchemaChoiceValue;
import ai.kumbuka.documents.domain.SchemaTargetFolder;
import ai.kumbuka.documents.domain.SchemaVersion;
import ai.kumbuka.documents.domain.SchemaVersionField;
import ai.kumbuka.documents.tenancy.TenantBound;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.persistence.EntityManager;
import jakarta.transaction.Transactional;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * The schema versions of the folders in the store, with their field
 * definitions, memberships, choice values and target folders (V9). The access
 * API lives here and nowhere else (C17.1), bound to the tenant and in a
 * transaction on every public method (C19.3). The runtime role holds SELECT
 * and INSERT on the five tables and UPDATE on
 * {@code field_definition.acyclic_from_version} alone (V9): the declaration of
 * a folder lays rows down ({@link #insert}) and records once from which
 * version {@code acyclic} holds ({@link #save}); nothing is deleted.
 *
 * <p>Every statement binds the scope in its own statement: the tables carry a
 * restrictive policy for INSERT alone (and {@code field_definition} one for
 * UPDATE), so without that binding a session of the tenant would read the
 * rows of every scope of the tenant; the tenant policy and the ORM bind the
 * tenant. The reads under a declaration run after the lock of the folder row
 * and the lock of the declarations of the scope
 * ({@link FolderRepository#lockDeclarations}), so they read what every
 * declaration before committed.
 */
@ApplicationScoped
@TenantBound
public class SchemaRepository {

    private static final String SCOPE = "scope";

    private final EntityManager entities;

    public SchemaRepository(EntityManager entities) {
        this.entities = entities;
    }

    /** The schema version in force of the folder {@code folderId}: the one of the highest number. */
    @Transactional
    public Optional<SchemaVersion> inForce(UUID scopeId, UUID folderId) {
        return entities.createQuery("SELECT v FROM SchemaVersion v WHERE v.scopeId = :scope AND v.folderId = :folder "
                + "ORDER BY v.number DESC", SchemaVersion.class)
            .setParameter(SCOPE, scopeId).setParameter("folder", folderId).setMaxResults(1).getResultStream()
            .findFirst();
    }

    /** Every field definition of every folder of the scope {@code scopeId}, in no particular order. */
    @Transactional
    public List<FieldDefinition> definitions(UUID scopeId) {
        return entities.createQuery("SELECT d FROM FieldDefinition d WHERE d.scopeId = :scope", FieldDefinition.class)
            .setParameter(SCOPE, scopeId).getResultList();
    }

    /** The field definitions of identity in {@code ids} of the scope {@code scopeId}. */
    @Transactional
    public List<FieldDefinition> definitions(UUID scopeId, Collection<UUID> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        return entities.createQuery("SELECT d FROM FieldDefinition d WHERE d.scopeId = :scope AND d.id IN :ids",
                FieldDefinition.class)
            .setParameter(SCOPE, scopeId).setParameter("ids", ids).getResultList();
    }

    /** The memberships of the schema version {@code versionId}, by their place in the declaration. */
    @Transactional
    public List<SchemaVersionField> members(UUID scopeId, UUID versionId) {
        return entities.createQuery("SELECT m FROM SchemaVersionField m WHERE m.scopeId = :scope "
                + "AND m.schemaVersionId = :version ORDER BY m.ordinal", SchemaVersionField.class)
            .setParameter(SCOPE, scopeId).setParameter("version", versionId).getResultList();
    }

    /** The memberships, in every schema version, of the field definitions of identity in {@code definitionIds}. */
    @Transactional
    public List<SchemaVersionField> membersOf(UUID scopeId, Collection<UUID> definitionIds) {
        if (definitionIds.isEmpty()) {
            return List.of();
        }
        return entities.createQuery("SELECT m FROM SchemaVersionField m WHERE m.scopeId = :scope "
                + "AND m.fieldDefinitionId IN :definitions", SchemaVersionField.class)
            .setParameter(SCOPE, scopeId).setParameter("definitions", definitionIds).getResultList();
    }

    /** The choice values of the memberships of identity in {@code memberIds}, by membership and place. */
    @Transactional
    public List<SchemaChoiceValue> choices(UUID scopeId, Collection<UUID> memberIds) {
        if (memberIds.isEmpty()) {
            return List.of();
        }
        return entities.createQuery("SELECT c FROM SchemaChoiceValue c WHERE c.scopeId = :scope "
                + "AND c.schemaVersionFieldId IN :members ORDER BY c.schemaVersionFieldId, c.ordinal",
                SchemaChoiceValue.class)
            .setParameter(SCOPE, scopeId).setParameter("members", memberIds).getResultList();
    }

    /** The target folders of the memberships of identity in {@code memberIds}, by membership and place. */
    @Transactional
    public List<SchemaTargetFolder> targets(UUID scopeId, Collection<UUID> memberIds) {
        if (memberIds.isEmpty()) {
            return List.of();
        }
        return entities.createQuery("SELECT t FROM SchemaTargetFolder t WHERE t.scopeId = :scope "
                + "AND t.schemaVersionFieldId IN :members ORDER BY t.schemaVersionFieldId, t.ordinal",
                SchemaTargetFolder.class)
            .setParameter(SCOPE, scopeId).setParameter("members", memberIds).getResultList();
    }

    /** Lays down a row of a schema version, a field definition, a membership, a choice value or a target folder. */
    @Transactional
    public void insert(Object row) {
        entities.persist(row);
    }

    /** Writes every row this transaction laid down or changed, so that a refusal of the database falls here. */
    @Transactional
    public void save() {
        entities.flush();
    }
}
