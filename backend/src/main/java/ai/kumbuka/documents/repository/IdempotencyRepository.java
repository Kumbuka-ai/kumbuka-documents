/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.repository;

import ai.kumbuka.documents.domain.IdempotencyKey;
import ai.kumbuka.documents.tenancy.TenantBound;
import ai.kumbuka.documents.tenancy.TenantContext;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.persistence.EntityManager;
import jakarta.transaction.Transactional;

import java.time.Instant;
import java.util.Optional;

/**
 * The idempotency ledger (C10.4): a key belongs to the caller that sent it, and
 * expired keys of a caller are removed when that caller next writes a key,
 * with no background job. A key is used under a lock of its own
 * ({@link #lockKeyUse}), so that two calls with one key never both lay down a
 * document.
 */
@ApplicationScoped
@TenantBound
public class IdempotencyRepository {

    private final EntityManager entities;
    private final TenantContext tenants;

    public IdempotencyRepository(EntityManager entities, TenantContext tenants) {
        this.entities = entities;
        this.tenants = tenants;
    }

    /**
     * Takes the lock of one caller's key in the bound tenant, held until the
     * transaction ends, and waits while another transaction holds it.
     *
     * <p>A transaction-bound advisory lock of PostgreSQL over the three values
     * the unique key of {@code idempotency_key} carries, as kumbuka-memory
     * takes it. No row lock can serialise the first two calls under a new key:
     * neither finds a row to lock. Under this lock the second reads the ledger
     * only once the first has committed, and so reads the first's row as a
     * repeat does. Each part is written with its length in front, so two
     * triples that differ never name one lock; two texts that hash alike wait
     * on each other and decide nothing for each other.
     */
    @Transactional
    public void lockKeyUse(String caller, String key) {
        entities.createNativeQuery("SELECT 1 FROM (SELECT pg_advisory_xact_lock(hashtextextended("
                + "CAST(:lock AS text), 0))) AS held")
            .setParameter("lock", LockText.of("key", tenants.current().toString(), caller, key))
            .getSingleResult();
    }

    /** The key {@code key} the caller spent and that is still held. */
    @Transactional
    public Optional<IdempotencyKey> spent(String caller, String key) {
        return entities.createQuery("SELECT k FROM IdempotencyKey k WHERE k.caller = :caller AND k.key = :key",
                IdempotencyKey.class)
            .setParameter("caller", caller).setParameter("key", key).getResultStream().findFirst();
    }

    /** Removes the keys of the caller first seen before {@code before}. */
    @Transactional
    public void removeExpired(String caller, Instant before) {
        entities.createQuery("DELETE FROM IdempotencyKey k WHERE k.caller = :caller AND k.firstSeenAt < :before")
            .setParameter("caller", caller).setParameter("before", before).executeUpdate();
    }

    /** Records a spent key. */
    @Transactional
    public void spend(IdempotencyKey key) {
        entities.persist(key);
        entities.flush();
    }
}
