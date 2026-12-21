/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.repository;

import ai.kumbuka.documents.domain.Document;
import ai.kumbuka.documents.domain.PageRequest;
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
 * The documents in the store. The access API lives here and nowhere else
 * (C17.1), bound to the tenant and in a transaction on every public method
 * (C19.3). The runtime role holds SELECT, INSERT and UPDATE on the table and
 * nothing else, so a document is laid down, read, listed and changed, and
 * never removed, in this step. An address is laid down under a lock of its own
 * ({@link #lockAddress}); a document is changed under the lock of its row
 * ({@link #lock}), read again under it (C11.1); the outline and the full
 * document read it under a shared lock ({@link #share}).
 */
@ApplicationScoped
@TenantBound
public class DocumentRepository {

    private static final String SCOPE = "scope";
    private static final String FOLDER = "folder";

    private final EntityManager entities;

    public DocumentRepository(EntityManager entities) {
        this.entities = entities;
    }

    /**
     * Takes the lock of one address, held until the transaction ends, and
     * waits while another transaction holds it: a transaction-bound advisory
     * lock of PostgreSQL over the scope, the folder and the slug, the parts
     * of {@code uq_document_address} (the scope's identity names its tenant).
     * No row lock can serialise two creates on a free address, since neither
     * finds a row; under this lock the second looks for the occupant only once
     * the first has committed, and finds it.
     */
    @Transactional
    public void lockAddress(UUID scopeId, String folder, String slug) {
        entities.createNativeQuery("SELECT 1 FROM (SELECT pg_advisory_xact_lock(hashtextextended("
                + "CAST(:lock AS text), 0))) AS held")
            .setParameter("lock", LockText.of("address", scopeId.toString(), folder, slug))
            .getSingleResult();
    }

    /** The document at {@code folder}/{@code slug} of the scope {@code scopeId}. */
    @Transactional
    public Optional<Document> find(UUID scopeId, String folder, String slug) {
        return byAddress(scopeId, folder, slug).getResultStream().findFirst();
    }

    /**
     * The document at {@code folder}/{@code slug} of the scope {@code scopeId},
     * its row locked for the transaction ({@code PESSIMISTIC_WRITE}) and read
     * again under the lock: where the transaction already holds the document,
     * the refresh replaces what it read before the lock with the row as it
     * stands (C11.1).
     */
    @Transactional
    public Optional<Document> lock(UUID scopeId, String folder, String slug) {
        return byAddress(scopeId, folder, slug).setLockMode(LockModeType.PESSIMISTIC_WRITE).getResultStream()
            .findFirst().map(this::underLock);
    }

    /**
     * The document at {@code folder}/{@code slug} of the scope {@code scopeId},
     * its row under a shared lock for the transaction
     * ({@code PESSIMISTIC_READ}) and read again under it (C11.1): a call that
     * locks the row to change it waits until this transaction ends, and other
     * readers do not.
     */
    @Transactional
    public Optional<Document> share(UUID scopeId, String folder, String slug) {
        return byAddress(scopeId, folder, slug).setLockMode(LockModeType.PESSIMISTIC_READ).getResultStream()
            .findFirst().map(this::underLock);
    }

    /** Writes the changes of a document this transaction holds. */
    @Transactional
    public void save(Document document) {
        if (!entities.contains(document)) {
            throw new IllegalStateException("a document is saved only while the transaction that changed it holds it");
        }
        entities.flush();
    }

    /**
     * At most {@code request.size() + 1} documents of {@code folder} of the
     * scope {@code scopeId} after the cursor, in the order asked for, cut by
     * keyset in the store (ADR-0049 C11, C9.3).
     */
    @Transactional
    public List<Document> page(UUID scopeId, String folder, PageRequest request) {
        KeysetClause keyset = KeysetClause.of(request);
        TypedQuery<Document> query = entities.createQuery("SELECT d FROM Document d WHERE d.scopeId = :scope"
                + " AND d.folder = :folder" + keyset.where("d") + keyset.order("d"), Document.class)
            .setParameter(SCOPE, scopeId).setParameter(FOLDER, folder).setMaxResults(keyset.fetch());
        keyset.bind(query);
        return query.getResultList();
    }

    /** The document {@code id} of the scope {@code scopeId}. */
    @Transactional
    public Optional<Document> find(UUID scopeId, UUID id) {
        return entities.createQuery("SELECT d FROM Document d WHERE d.scopeId = :scope AND d.id = :id",
                Document.class)
            .setParameter(SCOPE, scopeId).setParameter("id", id).getResultStream().findFirst();
    }

    /** Stores a new document. */
    @Transactional
    public Document insert(Document document) {
        entities.persist(document);
        entities.flush();
        return document;
    }

    private TypedQuery<Document> byAddress(UUID scopeId, String folder, String slug) {
        return entities.createQuery("SELECT d FROM Document d WHERE d.scopeId = :scope AND d.folder = :folder"
                + " AND d.slug = :slug", Document.class)
            .setParameter(SCOPE, scopeId).setParameter(FOLDER, folder).setParameter("slug", slug);
    }

    private Document underLock(Document document) {
        entities.refresh(document);
        return document;
    }
}
