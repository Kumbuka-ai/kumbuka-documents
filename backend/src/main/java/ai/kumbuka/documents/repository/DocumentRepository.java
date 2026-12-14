/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.repository;

import ai.kumbuka.documents.domain.Document;
import ai.kumbuka.documents.tenancy.TenantBound;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.persistence.EntityManager;
import jakarta.transaction.Transactional;

import java.util.Optional;
import java.util.UUID;

/**
 * The documents in the store. The access API lives here and nowhere else
 * (C17.1), bound to the tenant and in a transaction on every public method
 * (C19.3). The runtime role holds SELECT and INSERT on the table and nothing
 * else, so a document is laid down and read, and never changed, in this step.
 * An address is laid down under a lock of its own ({@link #lockAddress}).
 */
@ApplicationScoped
@TenantBound
public class DocumentRepository {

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
        return entities.createQuery("SELECT d FROM Document d WHERE d.scopeId = :scope AND d.folder = :folder"
                + " AND d.slug = :slug", Document.class)
            .setParameter("scope", scopeId).setParameter("folder", folder).setParameter("slug", slug)
            .getResultStream().findFirst();
    }

    /** The document {@code id} of the scope {@code scopeId}. */
    @Transactional
    public Optional<Document> find(UUID scopeId, UUID id) {
        return entities.createQuery("SELECT d FROM Document d WHERE d.scopeId = :scope AND d.id = :id",
                Document.class)
            .setParameter("scope", scopeId).setParameter("id", id).getResultStream().findFirst();
    }

    /** Stores a new document. */
    @Transactional
    public Document insert(Document document) {
        entities.persist(document);
        entities.flush();
        return document;
    }
}
