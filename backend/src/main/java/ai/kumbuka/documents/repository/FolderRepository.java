/*
 * Copyright (c) 2026-2027 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.repository;

import ai.kumbuka.documents.domain.Folder;
import ai.kumbuka.documents.domain.FolderKey;
import ai.kumbuka.documents.tenancy.TenantBound;
import ai.kumbuka.documents.tenancy.TenantContext;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.persistence.TypedQuery;
import jakarta.transaction.Transactional;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * The rows of the folders in the store (V3, V8). The access API lives here and
 * nowhere else (C17.1), bound to the tenant and in a transaction on every
 * public method (C19.3). The runtime role holds SELECT, INSERT and UPDATE on
 * columns of the table and no DELETE (V8, V9): {@code folder_create} lays a
 * row down ({@link #insert}), {@code folder_withdraw}, {@code folder_restore}
 * and {@code folder_declare} change it under its lock ({@link #lock},
 * {@link #save}), and the create of a document reads the row of its folder
 * under the same lock and sets the time of its first document.
 *
 * <p>Every statement that finds a row binds the scope in its own statement
 * ({@link #of}, {@link #find}, {@link #findById}, {@link #keys},
 * {@link #lock}, {@link #share}); the refresh
 * under a lock and the update of a row address the row such a statement found,
 * by its identity. The table's restrictive
 * policy {@code folder_scope_visible} holds for INSERT alone, so without that
 * binding a session of the tenant would read the rows of every scope of the
 * tenant, those of the scopes its subject sees and those of the others alike;
 * the tenant policy and the ORM bind the tenant.
 *
 * <p>Two creations of one selector in one scope at the same moment are
 * serialised by a transaction-bound advisory lock over the scope and the
 * selector ({@link #lockSelector}), as two creates of one address of a
 * document are: no row exists to lock before the first has laid it down, and
 * {@code uq_folder_selector} stays the last wall, never the regular way of
 * the refusal. A rename by {@code folder_declare} takes the lock of the new
 * selector as well, so that it and a declaration or another rename onto the
 * same selector are serialised the same way.
 */
@ApplicationScoped
@TenantBound
public class FolderRepository {

    private static final String SCOPE = "scope";
    private static final String SELECTOR = "selector";

    private final EntityManager entities;
    private final TenantContext tenants;

    public FolderRepository(EntityManager entities, TenantContext tenants) {
        this.entities = entities;
        this.tenants = tenants;
    }

    /** The rows of every folder of the scope {@code scopeId}, withdrawn or not, in no particular order. */
    @Transactional
    public List<Folder> of(UUID scopeId) {
        return entities.createQuery("SELECT f FROM Folder f WHERE f.scopeId = :scope", Folder.class)
            .setParameter(SCOPE, scopeId).getResultList();
    }

    /** The row of the folder {@code selector} of the scope {@code scopeId}. */
    @Transactional
    public Optional<Folder> find(UUID scopeId, String selector) {
        return bySelector(scopeId, selector).getResultStream().findFirst();
    }

    /** The row of identity {@code id} of the scope {@code scopeId}: the folder an idempotency key names. */
    @Transactional
    public Optional<Folder> findById(UUID scopeId, UUID id) {
        return entities.createQuery("SELECT f FROM Folder f WHERE f.scopeId = :scope AND f.id = :id", Folder.class)
            .setParameter(SCOPE, scopeId).setParameter("id", id).getResultStream().findFirst();
    }

    /**
     * The row of the folder {@code selector} of the scope {@code scopeId},
     * locked for the transaction ({@code PESSIMISTIC_WRITE}) and read again
     * under the lock (C11.1): a withdrawal, a restore and the create of a
     * document under the folder wait for each other and each reads what the
     * one before it committed.
     */
    @Transactional
    public Optional<Folder> lock(UUID scopeId, String selector) {
        return bySelector(scopeId, selector).setLockMode(LockModeType.PESSIMISTIC_WRITE).getResultStream()
            .findFirst().map(this::underLock);
    }

    /**
     * The row of the folder {@code selector} of the scope {@code scopeId},
     * under a shared lock for the transaction ({@code PESSIMISTIC_READ}) and
     * read again under it (C11.1): the raise of a document reads the schema
     * version in force of the folder under it. A shared lock and the lock a
     * declaration takes to change the row ({@link #lock}) exclude each other,
     * so a raise waits for a declaration that holds the row and reads the
     * version it committed, and a declaration waits for a raise that holds
     * it; raises and reads do not wait for each other.
     */
    @Transactional
    public Optional<Folder> share(UUID scopeId, String selector) {
        return bySelector(scopeId, selector).setLockMode(LockModeType.PESSIMISTIC_READ).getResultStream()
            .findFirst().map(this::underLock);
    }

    /**
     * Takes the lock of the selector {@code selector} of the scope
     * {@code scopeId}, held until the transaction ends, and waits while
     * another transaction holds it: a transaction-bound advisory lock of
     * PostgreSQL over the scope and the selector, as
     * {@link DocumentRepository#lockAddress} takes one over an address.
     */
    @Transactional
    public void lockSelector(UUID scopeId, String selector) {
        advisory(LockText.of("folder", scopeId.toString(), selector));
    }

    /**
     * Takes the lock of the declarations of the scope {@code scopeId}, held
     * until the transaction ends, and waits while another transaction holds
     * it: a transaction-bound advisory lock of PostgreSQL over the scope, of
     * another text than every lock of a selector. A declaration reads the
     * folders its target selectors name and the field definitions and
     * pairings that concern its names and its target folders, in other
     * folders of the scope too, to decide the freedom of the name of an
     * inverse; under this lock two declarations of two folders of one scope
     * are serialised, so that neither decides against what the other has not
     * yet committed.
     */
    @Transactional
    public void lockDeclarations(UUID scopeId) {
        advisory(LockText.of("folder-declarations", scopeId.toString()));
    }

    /**
     * The folders of the scope {@code scopeId} that carry one of the
     * selectors {@code selectors}, the target folders a declaration names,
     * read as values at the moment of the read -- after the locks of the
     * declaration are held --, never from a folder this transaction holds
     * from earlier, so that a rename that committed before the locks is seen.
     * One native statement, bound to the scope and, by a parameter, to the
     * tenant the ORM binds, beside the tenant policy; the selectors are one
     * array parameter, so that the number of its parameters is the same for
     * every number of selectors.
     */
    @Transactional
    public List<FolderKey> keys(UUID scopeId, Collection<String> selectors) {
        if (selectors.isEmpty()) {
            return List.of();
        }
        List<?> rows = entities.createNativeQuery("SELECT f.id, f.selector, f.withdrawn FROM folder f"
                + " WHERE f.tenant_id = :tenant AND f.scope_id = :scope"
                + " AND f.selector = ANY(CAST(:selectors AS text[]))")
            .setParameter("tenant", tenants.current()).setParameter(SCOPE, scopeId)
            .setParameter("selectors", Set.copyOf(selectors).toArray(String[]::new)).getResultList();
        return rows.stream().map(row -> (Object[]) row).map(row -> new FolderKey((UUID) row[0], (String) row[1],
            (Boolean) row[2])).toList();
    }

    /** Lays down the row of a folder. */
    @Transactional
    public Folder insert(Folder folder) {
        entities.persist(folder);
        entities.flush();
        return folder;
    }

    /** Writes the changes of a folder this transaction holds. */
    @Transactional
    public void save(Folder folder) {
        if (!entities.contains(folder)) {
            throw new IllegalStateException("a folder is saved only while the transaction that changed it holds it");
        }
        entities.flush();
    }

    /** Takes the transaction-bound advisory lock over {@code text}, one of the two native statements of this class. */
    private void advisory(String text) {
        entities.createNativeQuery("SELECT 1 FROM (SELECT pg_advisory_xact_lock(hashtextextended("
                + "CAST(:lock AS text), 0))) AS held")
            .setParameter("lock", text)
            .getSingleResult();
    }

    private TypedQuery<Folder> bySelector(UUID scopeId, String selector) {
        return entities.createQuery("SELECT f FROM Folder f WHERE f.scopeId = :scope AND f.selector = :selector",
                Folder.class)
            .setParameter(SCOPE, scopeId).setParameter(SELECTOR, selector);
    }

    private Folder underLock(Folder folder) {
        entities.refresh(folder);
        return folder;
    }
}
