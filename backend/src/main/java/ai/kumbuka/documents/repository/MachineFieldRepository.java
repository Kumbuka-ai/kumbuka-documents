/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.repository;

import ai.kumbuka.documents.domain.MachineField;
import ai.kumbuka.documents.tenancy.TenantBound;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.persistence.EntityManager;
import jakarta.transaction.Transactional;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The machine-maintained fields in the store (V6). The access API lives here
 * and nowhere else (C17.1), bound to the tenant and in a transaction on every
 * public method (C19.3). The runtime role holds SELECT, INSERT, UPDATE and
 * DELETE on the table (V6): {@code derive} inserts a field the object does
 * not carry, writes one it carries anew, and deletes one it sends as
 * {@code null}; a read with {@code include=meta} reads the fields of its
 * object. The fields of one object are read with one statement, whatever
 * their number, by the unique index of the owner and the name. A query reads
 * the input versions of the machine-maintained summaries of the objects of a
 * page with one statement for the page, bound to the scope it reads, where
 * its selection names their state ({@link #summariesOfDocuments},
 * {@link #summariesOfSections}).
 */
@ApplicationScoped
@TenantBound
public class MachineFieldRepository {

    private static final String OWNER = "owner";
    private static final String SCOPE = "scope";

    private final EntityManager entities;

    public MachineFieldRepository(EntityManager entities) {
        this.entities = entities;
    }

    /**
     * The fields of the document {@code documentId} of the scope
     * {@code scopeId}, with one statement: the machine fields of the head of
     * a unit of an export, detached from the persistence context once read.
     */
    @Transactional
    public List<MachineField> ofDocumentIn(UUID scopeId, UUID documentId) {
        List<MachineField> fields = entities.createQuery("SELECT f FROM MachineField f WHERE f.scopeId = :scope"
                + " AND f.documentId = :document", MachineField.class)
            .setParameter(SCOPE, scopeId).setParameter("document", documentId).getResultList();
        fields.forEach(entities::detach);
        return fields;
    }

    /**
     * The fields of the sections {@code sectionIds} of the scope
     * {@code scopeId}, with one statement: the machine fields of one page of
     * the sections of a unit of an export, detached from the persistence
     * context once read; none without a section.
     */
    @Transactional
    public List<MachineField> ofSectionsIn(UUID scopeId, Collection<UUID> sectionIds) {
        if (sectionIds.isEmpty()) {
            return List.of();
        }
        List<MachineField> fields = entities.createQuery("SELECT f FROM MachineField f WHERE f.scopeId = :scope"
                + " AND f.sectionId IN :sections", MachineField.class)
            .setParameter(SCOPE, scopeId).setParameter("sections", sectionIds).getResultList();
        fields.forEach(entities::detach);
        return fields;
    }

    /** The fields of the document {@code documentId}; empty where it carries none. */
    @Transactional
    public List<MachineField> ofDocument(UUID documentId) {
        return entities.createQuery("SELECT f FROM MachineField f WHERE f.documentId = :owner", MachineField.class)
            .setParameter(OWNER, documentId).getResultList();
    }

    /** The fields of the section {@code sectionId}; empty where it carries none. */
    @Transactional
    public List<MachineField> ofSection(UUID sectionId) {
        return entities.createQuery("SELECT f FROM MachineField f WHERE f.sectionId = :owner", MachineField.class)
            .setParameter(OWNER, sectionId).getResultList();
    }

    /**
     * The input version of the machine-maintained summary of each of the
     * documents {@code documentIds} of the scope {@code scopeId}, by document,
     * one statement bound to the scope; a document without one is absent.
     */
    @Transactional
    public Map<UUID, Long> summariesOfDocuments(UUID scopeId, Collection<UUID> documentIds) {
        return summaries("SELECT f.documentId, f.inputVersion FROM MachineField f WHERE f.scopeId = :scope"
            + " AND f.name = :name AND f.documentId IN :owners", scopeId, documentIds);
    }

    /**
     * The input version of the machine-maintained summary of each of the
     * sections {@code sectionIds} of the scope {@code scopeId}, by section,
     * one statement bound to the scope; a section without one is absent.
     */
    @Transactional
    public Map<UUID, Long> summariesOfSections(UUID scopeId, Collection<UUID> sectionIds) {
        return summaries("SELECT f.sectionId, f.inputVersion FROM MachineField f WHERE f.scopeId = :scope"
            + " AND f.name = :name AND f.sectionId IN :owners", scopeId, sectionIds);
    }

    private Map<UUID, Long> summaries(String statement, UUID scopeId, Collection<UUID> owners) {
        Map<UUID, Long> versions = new HashMap<>();
        if (owners.isEmpty()) {
            return versions;
        }
        entities.createQuery(statement, Object[].class).setParameter(SCOPE, scopeId)
            .setParameter("name", MachineField.SUMMARY).setParameter("owners", owners).getResultList()
            .forEach(row -> versions.put((UUID) row[0], ((Number) row[1]).longValue()));
        return versions;
    }

    /** Stores a new field. */
    @Transactional
    public void insert(MachineField field) {
        entities.persist(field);
        entities.flush();
    }

    /** Writes the changes of a field this transaction read. */
    @Transactional
    public void save(MachineField field) {
        held(field);
        entities.flush();
    }

    /** Deletes a field this transaction read. */
    @Transactional
    public void delete(MachineField field) {
        held(field);
        entities.remove(field);
        entities.flush();
    }

    private void held(MachineField field) {
        if (!entities.contains(field)) {
            throw new IllegalStateException("a machine field is changed only while the transaction that read it "
                + "holds it");
        }
    }
}
