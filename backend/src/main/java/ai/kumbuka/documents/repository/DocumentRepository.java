/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.repository;

import ai.kumbuka.documents.domain.Document;
import ai.kumbuka.documents.domain.DocumentPath;
import ai.kumbuka.documents.domain.Occupancy;
import ai.kumbuka.documents.domain.PageRequest;
import ai.kumbuka.documents.domain.Redirect;
import ai.kumbuka.documents.tenancy.TenantBound;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.persistence.TypedQuery;
import jakarta.transaction.Transactional;

import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * The documents in the store, and what stands at their addresses. The access
 * API lives here and nowhere else (C17.1), bound to the tenant and in a
 * transaction on every public method (C19.3). The runtime role holds SELECT,
 * INSERT, UPDATE and DELETE on the table (V1, V2, V5): a document is laid
 * down, read, listed, changed, moved into the trash and back, and deleted by
 * the emptying of the trash alone ({@link #delete}), which takes its
 * sections, tag attachments, edges and attachment references with it by the
 * cascades of V3 and V4, and which the policy document_scope_visible_delete
 * of V5 binds to the scopes the bound subject sees. The
 * redirects a move leaves are read here ({@link #redirects}) and written
 * nowhere in this step. An address is laid down under a lock of its own
 * ({@link #lockAddress}); a document is changed under the lock of its row
 * ({@link #lock}), read again under it (C11.1); the outline and the full
 * document read it under a shared lock ({@link #share}). The catalogue of a
 * scope reads a page of its live documents ({@link #catalogue}) and counts
 * those that follow it ({@link #following}).
 */
@ApplicationScoped
@TenantBound
public class DocumentRepository {

    private static final String SCOPE = "scope";
    private static final String FOLDER = "folder";
    private static final String FOLDERS = "folders";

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
     * Deletes a document this transaction has locked: the emptying of the
     * trash, the one call that deletes a document (REA-0001 S12). The database
     * takes its sections, its tag attachments, its edges and its attachment
     * references with it by the cascades of V3 and V4; a redirect references
     * no document and stays.
     */
    @Transactional
    public void delete(Document document) {
        if (!entities.contains(document)) {
            throw new IllegalStateException("a document is deleted only while the transaction that locked it holds it");
        }
        entities.remove(document);
        entities.flush();
    }

    /**
     * At most {@code request.size() + 1} live documents of {@code folder} of
     * the scope {@code scopeId} after the cursor, in the order asked for, cut
     * by keyset in the store (ADR-0049 C11, C9.3). A document in the trash is
     * left out by the statement itself, so that the pages, their cursors and
     * their order run over the live documents alone (the sections concept,
     * section 13, "The trash").
     */
    @Transactional
    public List<Document> page(UUID scopeId, String folder, PageRequest request) {
        KeysetClause keyset = KeysetClause.of(request);
        TypedQuery<Document> query = entities.createQuery("SELECT d FROM Document d WHERE d.scopeId = :scope"
                + " AND d.folder = :folder AND d.existence = :live" + keyset.where("d") + keyset.order("d"),
                Document.class)
            .setParameter(SCOPE, scopeId).setParameter(FOLDER, folder).setParameter("live", Document.LIVE)
            .setMaxResults(keyset.fetch());
        keyset.bind(query);
        return query.getResultList();
    }

    /**
     * At most {@code clause.fetch()} live documents of the folders
     * {@code folders} of the scope {@code scopeId} after the cursor, by folder
     * and slug ascending, cut by keyset in the store (ADR-0049 C11, C9.3): a
     * page of the catalogue of the scope ({@code digest}, REA-0001 S8). The
     * statement binds the scope and the folders; the tenant is bound by the
     * ORM and the tenant policy. A document in the trash is left out by the
     * statement itself, as in {@link #page}.
     */
    @Transactional
    public List<Document> catalogue(UUID scopeId, Collection<String> folders, KeysetClause.Catalogue clause) {
        TypedQuery<Document> query = entities.createQuery("SELECT d FROM Document d WHERE d.scopeId = :scope"
                + " AND d.folder IN :folders AND d.existence = :live" + clause.where("d") + clause.order("d"),
                Document.class)
            .setParameter(SCOPE, scopeId).setParameter(FOLDERS, folders).setParameter("live", Document.LIVE)
            .setMaxResults(clause.fetch());
        clause.bind(query);
        return query.getResultList();
    }

    /**
     * How many live documents of the folders {@code folders} of the scope
     * {@code scopeId} follow the cursor of {@code clause}: the rest of the
     * catalogue after a page, counted in the store under the condition the
     * page is read with ({@link #catalogue}), one statement.
     */
    @Transactional
    public long following(UUID scopeId, Collection<String> folders, KeysetClause.Catalogue clause) {
        TypedQuery<Long> query = entities.createQuery("SELECT COUNT(d) FROM Document d WHERE d.scopeId = :scope"
                + " AND d.folder IN :folders AND d.existence = :live" + clause.where("d"), Long.class)
            .setParameter(SCOPE, scopeId).setParameter(FOLDERS, folders).setParameter("live", Document.LIVE);
        clause.bind(query);
        return query.getSingleResult();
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

    /**
     * What stands at each of {@code paths} of the scope {@code scopeId} (the
     * rule of resolution, {@code domain.Moved}): a live document or a live
     * section of one, a document in the trash or a live section of one, or
     * the document of a section address without a live section of that slug;
     * a path at which no document stands, live or in the trash, has no entry.
     * Two statements whatever the number of paths, each narrowed by the slugs.
     */
    @Transactional
    public Map<DocumentPath, Occupancy> occupancy(UUID scopeId, Collection<DocumentPath> paths) {
        if (paths.isEmpty()) {
            return Map.of();
        }
        Set<String> slugs = new HashSet<>();
        paths.forEach(path -> slugs.add(path.slug()));
        Map<DocumentPath, UUID> ids = new HashMap<>();
        Map<UUID, Occupancy> states = new HashMap<>();
        entities.createQuery("SELECT d.id, d.folder, d.slug, d.existence FROM Document d WHERE d.scopeId = :scope"
                + " AND d.slug IN :slugs AND d.existence IN :states", Object[].class)
            .setParameter(SCOPE, scopeId).setParameter("slugs", slugs)
            .setParameter("states", List.of(Document.LIVE, Document.TRASHED)).getResultList()
            .forEach(row -> {
                ids.put(new DocumentPath((String) row[1], (String) row[2], Optional.empty()), (UUID) row[0]);
                states.put((UUID) row[0], Document.TRASHED.equals(row[3]) ? Occupancy.TRASHED : Occupancy.LIVE);
            });
        Set<UUID> holders = new HashSet<>();
        Set<String> sectionSlugs = new HashSet<>();
        for (DocumentPath path : paths) {
            UUID document = ids.get(path.document());
            if (document != null && path.section().isPresent()) {
                holders.add(document);
                sectionSlugs.add(path.section().get());
            }
        }
        Set<String> live = new HashSet<>();
        if (!holders.isEmpty()) {
            entities.createQuery("SELECT s.documentId, s.slug FROM Section s WHERE s.documentId IN :documents"
                    + " AND s.slug IN :slugs AND s.existence = :live", Object[].class)
                .setParameter("documents", holders).setParameter("slugs", sectionSlugs)
                .setParameter("live", Document.LIVE).getResultList()
                .forEach(row -> live.add(row[0] + "/" + row[1]));
        }
        Map<DocumentPath, Occupancy> held = new HashMap<>();
        for (DocumentPath path : paths) {
            UUID document = ids.get(path.document());
            if (document == null) {
                continue;
            }
            held.put(path, path.section().isEmpty() || live.contains(document + "/" + path.section().get())
                ? states.get(document) : Occupancy.DOCUMENT_ONLY);
        }
        return held;
    }

    /**
     * The current address of every one of {@code formers} that is the former
     * address of a redirect of the scope {@code scopeId}, both within the scope
     * (V4). One statement, bound to the scope and, by the ORM and the policy,
     * to the tenant -- the columns of {@code uq_redirect_former_address}
     * (tenant, scope, former address), which can serve it --, so that a
     * redirect of another scope or tenant is never read. Nothing here writes a
     * redirect.
     */
    @Transactional
    public Map<String, String> redirects(UUID scopeId, Collection<String> formers) {
        if (formers.isEmpty()) {
            return Map.of();
        }
        Map<String, String> found = new HashMap<>();
        entities.createQuery("SELECT r FROM Redirect r WHERE r.scopeId = :scope AND r.formerAddress IN :formers",
                Redirect.class)
            .setParameter(SCOPE, scopeId).setParameter("formers", Set.copyOf(formers)).getResultList()
            .forEach(redirect -> found.put(redirect.formerAddress(), redirect.currentAddress()));
        return found;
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
