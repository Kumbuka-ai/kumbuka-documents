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

import java.util.List;
import java.util.UUID;

/**
 * The machine-maintained fields in the store (V6). The access API lives here
 * and nowhere else (C17.1), bound to the tenant and in a transaction on every
 * public method (C19.3). The runtime role holds SELECT, INSERT, UPDATE and
 * DELETE on the table (V6): {@code derive} inserts a field the object does
 * not carry, writes one it carries anew, and deletes one it sends as
 * {@code null}; a read with {@code include=meta} reads the fields of its
 * object. The fields of one object are read with one statement, whatever
 * their number, by the unique index of the owner and the name.
 */
@ApplicationScoped
@TenantBound
public class MachineFieldRepository {

    private static final String OWNER = "owner";

    private final EntityManager entities;

    public MachineFieldRepository(EntityManager entities) {
        this.entities = entities;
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
