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
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.persistence.EntityManager;
import jakarta.transaction.Transactional;

import java.time.Instant;
import java.util.Optional;

/**
 * The idempotency ledger (C10.4): a key belongs to the caller that sent it, and
 * expired keys of a caller are removed when that caller next writes a key,
 * with no background job.
 */
@ApplicationScoped
@TenantBound
public class IdempotencyRepository {

    private final EntityManager entities;

    public IdempotencyRepository(EntityManager entities) {
        this.entities = entities;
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
