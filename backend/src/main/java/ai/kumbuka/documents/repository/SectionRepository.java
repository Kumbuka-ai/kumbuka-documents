/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.repository;

import ai.kumbuka.documents.domain.OutlineTotals;
import ai.kumbuka.documents.domain.Section;
import ai.kumbuka.documents.domain.SectionLine;
import ai.kumbuka.documents.tenancy.TenantBound;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.persistence.TypedQuery;
import jakarta.transaction.Transactional;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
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
 * The outline is read without the bodies: its sums by one aggregate
 * ({@link #totals}), its rows with the size the store counts
 * ({@link #lines}).
 */
@ApplicationScoped
@TenantBound
public class SectionRepository {

    private static final String DOCUMENT = "document";
    private static final String AFTER = "after";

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

    /**
     * The sums over every section of the document {@code documentId}: how
     * many there are and the sum of the sizes of their bodies in bytes of
     * UTF-8, one aggregate of the store; no body is loaded.
     */
    @Transactional
    public OutlineTotals totals(UUID documentId) {
        Object[] sums = entities.createQuery("SELECT count(s), sum(octet_length(s.body)) FROM Section s"
                + " WHERE s.documentId = :document", Object[].class)
            .setParameter(DOCUMENT, documentId).getSingleResult();
        long size = sums[1] == null ? 0 : ((Number) sums[1]).longValue();
        return new OutlineTotals(((Number) sums[0]).longValue(), size);
    }

    /**
     * At most {@code limit} rows of the outline of the document
     * {@code documentId} after the ordinal {@code after}, in the order of the
     * outline, each with the size of its body as the store counts it in bytes
     * of UTF-8, its stored availability and the end of its validity window,
     * and its identity, which its tags are read by; no body is loaded.
     */
    @Transactional
    public List<SectionLine> lines(UUID documentId, long after, int limit) {
        return entities.createQuery("SELECT s.id, s.slug, s.title, s.ordinal, octet_length(s.body), s.availability,"
                + " s.validUntil, s.version FROM Section s WHERE s.documentId = :document AND s.ordinal > :after"
                + " ORDER BY s.ordinal", Object[].class)
            .setParameter(DOCUMENT, documentId).setParameter(AFTER, after).setMaxResults(limit).getResultList()
            .stream().map(row -> new SectionLine((UUID) row[0], (String) row[1], (String) row[2],
                ((Number) row[3]).longValue(), ((Number) row[4]).longValue(), (String) row[5],
                Optional.ofNullable((Instant) row[6]), ((Number) row[7]).longValue())).toList();
    }

    /**
     * The bodies of the sections of the document {@code documentId} from the
     * ordinal {@code first} to {@code last}, by their ordinals.
     */
    @Transactional
    public Map<Long, String> bodies(UUID documentId, long first, long last) {
        Map<Long, String> bodies = new HashMap<>();
        entities.createQuery("SELECT s.ordinal, s.body FROM Section s WHERE s.documentId = :document"
                + " AND s.ordinal BETWEEN :first AND :last", Object[].class)
            .setParameter(DOCUMENT, documentId).setParameter("first", first).setParameter("last", last)
            .getResultList().forEach(row -> bodies.put(((Number) row[0]).longValue(), (String) row[1]));
        return bodies;
    }

    /** How many sections of the document {@code documentId} stand after the ordinal {@code after}. */
    @Transactional
    public long countAfter(UUID documentId, long after) {
        return entities.createQuery("SELECT count(s) FROM Section s WHERE s.documentId = :document"
                + " AND s.ordinal > :after", Long.class)
            .setParameter(DOCUMENT, documentId).setParameter(AFTER, after).getSingleResult();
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
