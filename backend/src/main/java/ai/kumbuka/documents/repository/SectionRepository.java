/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.repository;

import ai.kumbuka.documents.domain.Section;
import ai.kumbuka.documents.tenancy.TenantBound;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.persistence.TypedQuery;
import jakarta.transaction.Transactional;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * The sections in the store. The access API lives here and nowhere else
 * (C17.1), bound to the tenant and in a transaction on every public method
 * (C19.3). The runtime role holds SELECT, INSERT, UPDATE and DELETE on the
 * table (V3): a section is laid down, read, changed, placed and removed. A
 * section is changed or removed under the lock of its row, read again under
 * it (C11.1), and only by a call that holds the lock of its document first,
 * so that two calls on one document always take their locks in one order.
 */
@ApplicationScoped
@TenantBound
public class SectionRepository {

    private static final String DOCUMENT = "document";

    private final EntityManager entities;

    public SectionRepository(EntityManager entities) {
        this.entities = entities;
    }

    /** The section {@code slug} of the document {@code documentId}. */
    @Transactional
    public Optional<Section> find(UUID documentId, String slug) {
        return bySlug(documentId, slug).getResultStream().findFirst();
    }

    /** The section {@code id}. */
    @Transactional
    public Optional<Section> find(UUID id) {
        return entities.createQuery("SELECT s FROM Section s WHERE s.id = :id", Section.class)
            .setParameter("id", id).getResultStream().findFirst();
    }

    /**
     * The section {@code slug} of the document {@code documentId}, its row
     * locked for the transaction ({@code PESSIMISTIC_WRITE}) and read again
     * under the lock (C11.1). A row another transaction removes while this one
     * waits for its lock is not found.
     */
    @Transactional
    public Optional<Section> lock(UUID documentId, String slug) {
        return bySlug(documentId, slug).setLockMode(LockModeType.PESSIMISTIC_WRITE).getResultStream().findFirst()
            .map(this::underLock);
    }

    /**
     * Every section of the document {@code documentId} in the order of the
     * outline, each row locked for the transaction and read again under the
     * lock (C11.1), for a call that places them anew.
     */
    @Transactional
    public List<Section> lockOutline(UUID documentId) {
        return entities.createQuery("SELECT s FROM Section s WHERE s.documentId = :document ORDER BY s.ordinal",
                Section.class)
            .setParameter(DOCUMENT, documentId).setLockMode(LockModeType.PESSIMISTIC_WRITE).getResultList()
            .stream().map(this::underLock).toList();
    }

    /** The highest ordinal of the document {@code documentId}; 0 where it has no section. */
    @Transactional
    public long lastOrdinal(UUID documentId) {
        Long last = entities.createQuery("SELECT max(s.ordinal) FROM Section s WHERE s.documentId = :document",
                Long.class)
            .setParameter(DOCUMENT, documentId).getSingleResult();
        return last == null ? 0 : last;
    }

    /** Stores a new section. */
    @Transactional
    public Section insert(Section section) {
        entities.persist(section);
        entities.flush();
        return section;
    }

    /** Writes the changes of sections this transaction holds. */
    @Transactional
    public void save(Section section) {
        if (!entities.contains(section)) {
            throw new IllegalStateException("a section is saved only while the transaction that changed it holds it");
        }
        entities.flush();
    }

    /**
     * Deletes a section this transaction holds, at once: in the community
     * edition a removed section is gone (REA-0001 S12). The database takes its
     * tag attachments, edges and attachment references with it by the
     * cascades of V3 and V4.
     */
    @Transactional
    public void delete(Section section) {
        if (!entities.contains(section)) {
            throw new IllegalStateException("a section is deleted only while the transaction that locked it holds it");
        }
        entities.remove(section);
        entities.flush();
    }

    private TypedQuery<Section> bySlug(UUID documentId, String slug) {
        return entities.createQuery("SELECT s FROM Section s WHERE s.documentId = :document AND s.slug = :slug",
                Section.class)
            .setParameter(DOCUMENT, documentId).setParameter("slug", slug);
    }

    private Section underLock(Section section) {
        entities.refresh(section);
        return section;
    }
}
