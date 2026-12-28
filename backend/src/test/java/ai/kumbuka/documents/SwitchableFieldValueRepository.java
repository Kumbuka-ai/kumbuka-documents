/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents;

import ai.kumbuka.documents.repository.FieldValueRepository;
import ai.kumbuka.documents.tenancy.TenantBound;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Alternative;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * A test double of the repository of the values of declared fields, enabled
 * by {@link WithTestParts} alone: the repository of the service, whose check
 * of the count a deletion took can be switched off, so that a test observes
 * the rollback of a call go and come back (C22.4). Switched on, it is the
 * repository as it stands; switched off, the statement still runs, and a
 * deletion that took no row or more than one passes as if it had taken its
 * value. It holds no test.
 */
@Alternative
@ApplicationScoped
@TenantBound
public class SwitchableFieldValueRepository extends FieldValueRepository {

    private static final AtomicBoolean COUNTLESS = new AtomicBoolean();

    @Inject
    public SwitchableFieldValueRepository(EntityManager entities) {
        super(entities);
    }

    /** The constructor the container needs for the client proxy of this bean, which hands every call on. */
    protected SwitchableFieldValueRepository() {
        super(null);
    }

    /** Switches the check of the count off until {@link #restore}. */
    public static void bypass() {
        COUNTLESS.set(true);
    }

    /** Switches the check of the count on again. */
    public static void restore() {
        COUNTLESS.set(false);
    }

    /**
     * Deletes as the repository does; with the check switched off, the
     * refusal of a count other than one is dropped. The call of the
     * repository's own method from here is not intercepted, so its refusal
     * marks no transaction for rollback.
     */
    @Override
    public void delete(UUID scopeId, UUID valueId) {
        try {
            super.delete(scopeId, valueId);
        } catch (IllegalStateException counted) {
            if (!COUNTLESS.get()) {
                throw counted;
            }
        }
    }
}
