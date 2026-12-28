/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.repository;

import ai.kumbuka.documents.domain.DefinedField;
import ai.kumbuka.documents.domain.FieldDefinition;
import ai.kumbuka.documents.domain.FolderKey;
import ai.kumbuka.documents.domain.QueryField;
import ai.kumbuka.documents.domain.SchemaChoiceValue;
import ai.kumbuka.documents.domain.SchemaTargetFolder;
import ai.kumbuka.documents.domain.SchemaVersion;
import ai.kumbuka.documents.domain.SchemaVersionField;
import ai.kumbuka.documents.tenancy.TenantBound;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.persistence.EntityManager;
import jakarta.persistence.TypedQuery;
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
 * version {@code acyclic} holds ({@link #save}); nothing is deleted. The
 * values of a document read the schema version it carries
 * ({@link #version}) and the members of that version, with their
 * definitions and the values of a choice ({@link #members},
 * {@link #definitionsOf}, {@link #choicesOf}). The filter of query reads
 * every field definition of the folder it lists, with {@code many} of the
 * latest version that declares it ({@link #queryFields}).
 *
 * <p>The checks of a declaration are driven by the declaration: every
 * statement reads only what the names and the target folders of the
 * declaration concern -- the definitions of its names, the definitions that
 * take the name of one of its inverses in its target folders, the pairings
 * that point into them --, joins the memberships and target folders it needs
 * in the statement, and never loads the history of the scope or binds a list
 * of identities it read before; a list it binds is a list of the declaration
 * (at most 200 names, at most 50 target folders of one field). The values a
 * check reads beside another folder ({@link DefinedField}, {@link FolderKey})
 * are read as values with the selector a folder carries at the moment of the
 * read, never from an entity this transaction may hold from earlier.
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
    private static final String FOLDER = "folder";
    private static final String VERSION = "version";

    /**
     * The statement a check reads field definitions beside another folder by,
     * each as values with the selector of its folder, bound to the scope; the
     * check adds its conditions after it.
     */
    private static final String DEFINED = "SELECT new ai.kumbuka.documents.domain.DefinedField(d.id, d.folderId, "
        + "d.name, d.inverse, d.createdIn, f.selector) FROM FieldDefinition d, Folder f WHERE f.id = d.folderId "
        + "AND f.scopeId = :scope AND d.scopeId = :scope";

    private final EntityManager entities;

    public SchemaRepository(EntityManager entities) {
        this.entities = entities;
    }

    /** The schema version in force of the folder {@code folderId}: the one of the highest number. */
    @Transactional
    public Optional<SchemaVersion> inForce(UUID scopeId, UUID folderId) {
        return entities.createQuery("SELECT v FROM SchemaVersion v WHERE v.scopeId = :scope AND v.folderId = :folder "
                + "ORDER BY v.number DESC", SchemaVersion.class)
            .setParameter(SCOPE, scopeId).setParameter(FOLDER, folderId).setMaxResults(1).getResultStream()
            .findFirst();
    }

    /**
     * The schema version {@code versionId} of the scope {@code scopeId}: the
     * version a document carries, whose number a read of the document shows
     * and whose members its values are checked and read against.
     */
    @Transactional
    public Optional<SchemaVersion> version(UUID scopeId, UUID versionId) {
        return entities.createQuery("SELECT v FROM SchemaVersion v WHERE v.scopeId = :scope AND v.id = :version",
                SchemaVersion.class)
            .setParameter(SCOPE, scopeId).setParameter(VERSION, versionId).getResultStream().findFirst();
    }

    /**
     * The field definitions of the folder {@code folderId} whose names are
     * among {@code names}, the names of a declaration: the definitions it
     * declares again, whose fixed properties it is held against.
     */
    @Transactional
    public List<FieldDefinition> definitionsNamed(UUID scopeId, UUID folderId, Collection<String> names) {
        if (names.isEmpty()) {
            return List.of();
        }
        return entities.createQuery("SELECT d FROM FieldDefinition d WHERE d.scopeId = :scope "
                + "AND d.folderId = :folder AND d.name IN :names", FieldDefinition.class)
            .setParameter(SCOPE, scopeId).setParameter(FOLDER, folderId).setParameter("names", names)
            .getResultList();
    }

    /**
     * The field definitions named {@code name} in the folders {@code folderIds},
     * the target folders of one field of a declaration, ever declared: the
     * definitions that take the name of its inverse there.
     */
    @Transactional
    public List<DefinedField> named(UUID scopeId, String name, Collection<UUID> folderIds) {
        if (folderIds.isEmpty()) {
            return List.of();
        }
        return entities.createQuery(DEFINED + " AND d.name = :name AND d.folderId IN :folders", DefinedField.class)
            .setParameter(SCOPE, scopeId).setParameter("name", name).setParameter("folders", folderIds)
            .getResultList();
    }

    /**
     * The field definitions of the scope paired under the inverse
     * {@code inverse} that pointed, in any schema version, into one of the
     * folders {@code folderIds} or, where {@code intoDefault}, into
     * {@code default}: the target folders of one field of a declaration,
     * where the name of its inverse is taken by another pairing.
     */
    @Transactional
    public List<DefinedField> pairing(UUID scopeId, String inverse, Collection<UUID> folderIds,
                                      boolean intoDefault) {
        if (folderIds.isEmpty() && !intoDefault) {
            return List.of();
        }
        String into;
        if (folderIds.isEmpty()) {
            into = "t.targetDefault = true";
        } else if (intoDefault) {
            into = "(t.folderId IN :folders OR t.targetDefault = true)";
        } else {
            into = "t.folderId IN :folders";
        }
        TypedQuery<DefinedField> query = entities.createQuery(DEFINED + " AND d.inverse = :inverse AND "
                + pointing(into), DefinedField.class)
            .setParameter(SCOPE, scopeId).setParameter("inverse", inverse);
        if (!folderIds.isEmpty()) {
            query.setParameter("folders", folderIds);
        }
        return query.getResultList();
    }

    /**
     * The field definitions of the scope paired under one of the inverses
     * {@code inverses} -- the names a declaration declares for the first
     * time -- that pointed, in any schema version, into the folder
     * {@code folderId}: the names a foreign pairing takes there.
     */
    @Transactional
    public List<DefinedField> pairingInto(UUID scopeId, Collection<String> inverses, UUID folderId) {
        if (inverses.isEmpty()) {
            return List.of();
        }
        return entities.createQuery(DEFINED + " AND d.inverse IN :inverses AND " + pointing("t.folderId = :folder"),
                DefinedField.class)
            .setParameter(SCOPE, scopeId).setParameter("inverses", inverses).setParameter(FOLDER, folderId)
            .getResultList();
    }

    /**
     * The declared fields of the folder {@code selector} of the scope
     * {@code scopeId} as the filter of {@code query} reads them
     * ({@link QueryField}): every field definition the folder ever declared,
     * withdrawn by the version in force or not, each with {@code many} as the
     * latest schema version of the folder that declares it has it, by name;
     * none for a folder the scope has no row of, {@code default} among them.
     * One statement, whatever the number of fields and versions; the scope is
     * bound in it and in its subquery.
     */
    @Transactional
    public List<QueryField> queryFields(UUID scopeId, String selector) {
        return entities.createQuery("SELECT new ai.kumbuka.documents.domain.QueryField(d.id, d.name, d.type, m.many) "
                + "FROM Folder f, FieldDefinition d, SchemaVersionField m, SchemaVersion v "
                + "WHERE f.scopeId = :scope AND f.selector = :selector AND d.scopeId = :scope AND d.folderId = f.id "
                + "AND m.scopeId = :scope AND m.fieldDefinitionId = d.id AND v.scopeId = :scope "
                + "AND v.id = m.schemaVersionId AND v.number = (SELECT MAX(w.number) FROM SchemaVersion w, "
                + "SchemaVersionField n WHERE w.scopeId = :scope AND n.scopeId = :scope AND n.schemaVersionId = w.id "
                + "AND n.fieldDefinitionId = d.id) ORDER BY d.name", QueryField.class)
            .setParameter(SCOPE, scopeId).setParameter("selector", selector).getResultList();
    }

    /** The memberships of the schema version {@code versionId}, by their place in the declaration. */
    @Transactional
    public List<SchemaVersionField> members(UUID scopeId, UUID versionId) {
        return entities.createQuery("SELECT m FROM SchemaVersionField m WHERE m.scopeId = :scope "
                + "AND m.schemaVersionId = :version ORDER BY m.ordinal", SchemaVersionField.class)
            .setParameter(SCOPE, scopeId).setParameter(VERSION, versionId).getResultList();
    }

    /** The field definitions the memberships of the schema version {@code versionId} name. */
    @Transactional
    public List<FieldDefinition> definitionsOf(UUID scopeId, UUID versionId) {
        return entities.createQuery("SELECT d FROM FieldDefinition d, SchemaVersionField m "
                + "WHERE m.fieldDefinitionId = d.id AND m.scopeId = :scope AND d.scopeId = :scope "
                + "AND m.schemaVersionId = :version", FieldDefinition.class)
            .setParameter(SCOPE, scopeId).setParameter(VERSION, versionId).getResultList();
    }

    /** The choice values of the memberships of the schema version {@code versionId}, by membership and place. */
    @Transactional
    public List<SchemaChoiceValue> choicesOf(UUID scopeId, UUID versionId) {
        return entities.createQuery("SELECT c FROM SchemaChoiceValue c, SchemaVersionField m "
                + "WHERE c.schemaVersionFieldId = m.id AND m.scopeId = :scope AND c.scopeId = :scope "
                + "AND m.schemaVersionId = :version ORDER BY c.schemaVersionFieldId, c.ordinal",
                SchemaChoiceValue.class)
            .setParameter(SCOPE, scopeId).setParameter(VERSION, versionId).getResultList();
    }

    /** The target folders of the memberships of the schema version {@code versionId}, by membership and place. */
    @Transactional
    public List<SchemaTargetFolder> targetsOf(UUID scopeId, UUID versionId) {
        return entities.createQuery("SELECT t FROM SchemaTargetFolder t, SchemaVersionField m "
                + "WHERE t.schemaVersionFieldId = m.id AND m.scopeId = :scope AND t.scopeId = :scope "
                + "AND m.schemaVersionId = :version ORDER BY t.schemaVersionFieldId, t.ordinal",
                SchemaTargetFolder.class)
            .setParameter(SCOPE, scopeId).setParameter(VERSION, versionId).getResultList();
    }

    /**
     * The folders the schema version {@code versionId} names as target
     * folders, each with the selector it carries at the moment of the read.
     */
    @Transactional
    public List<FolderKey> targetFolders(UUID scopeId, UUID versionId) {
        return entities.createQuery("SELECT DISTINCT new ai.kumbuka.documents.domain.FolderKey(f.id, f.selector, "
                + "f.withdrawn) FROM Folder f, SchemaTargetFolder t, SchemaVersionField m "
                + "WHERE f.id = t.folderId AND t.schemaVersionFieldId = m.id AND f.scopeId = :scope "
                + "AND m.scopeId = :scope AND t.scopeId = :scope AND m.schemaVersionId = :version", FolderKey.class)
            .setParameter(SCOPE, scopeId).setParameter(VERSION, versionId).getResultList();
    }

    /**
     * The condition that the definition {@code d} has a membership, in any
     * schema version of its folder, with a target folder {@code t} that
     * satisfies {@code into}.
     */
    private static String pointing(String into) {
        return "EXISTS (SELECT 1 FROM SchemaVersionField m, SchemaTargetFolder t WHERE m.fieldDefinitionId = d.id "
            + "AND m.scopeId = :scope AND t.schemaVersionFieldId = m.id AND t.scopeId = :scope AND " + into + ")";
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
