/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.repository;

import ai.kumbuka.documents.domain.Scope;
import ai.kumbuka.documents.tenancy.TenantBound;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.persistence.EntityManager;
import jakarta.transaction.Transactional;

import java.util.List;
import java.util.Optional;

/**
 * The read of the platform's read contract, the view
 * {@code platform.scope_access} (REA-0001 S2). The relation is not this
 * service's: the platform publishes it, the runtime role holds {@code SELECT}
 * on it and nothing else, and it answers for two transaction-local settings,
 * {@code app.tenant_id}, which the tenancy template binds, and
 * {@code app.subject}, which {@link #bindSubject} binds.
 *
 * <h2>Why an empty answer is never read as one here</h2>
 *
 * Unbound, the view answers zero rows, and zero rows read exactly like "no such
 * scope": the plausible repair would be to widen a privilege or to fall back on
 * a table of its own, both repairs of a symptom whose cause was a forgotten
 * binding. So every read checks both settings first and fails loudly where
 * either is unbound, with an {@link IllegalStateException} that names the
 * binding (an {@code UNEXPECTED_FAILURE} at the edge, logged with its
 * reference); only with both bound is an empty answer an absent scope.
 *
 * <h2>Native, and why exactly these statements are</h2>
 *
 * The two settings are {@code set_config} and {@code current_setting}, which
 * JPQL has no form for (C17.2). The view itself is read through the immutable
 * entity {@code domain.Scope}.
 */
@ApplicationScoped
@TenantBound
public class ScopeAccessRepository {

    private final EntityManager entities;

    public ScopeAccessRepository(EntityManager entities) {
        this.entities = entities;
    }

    /**
     * Binds the calling subject for this transaction. {@code is_local = true}
     * is the whole safety property: the value resets at commit or rollback and
     * never rides a pooled connection into the next caller's transaction.
     */
    @Transactional
    public void bindSubject(String subject) {
        if (subject.isBlank()) {
            throw new IllegalStateException("there is no subject to bind to app.subject; the read contract "
                + "answers for a subject and would answer no scope without one");
        }
        entities.createNativeQuery("SELECT set_config('app.subject', :subject, true)")
            .setParameter("subject", subject).getSingleResult();
    }

    /** The scope named {@code slug}, as the bound subject sees it; empty where it sees none of that name. */
    @Transactional
    public Optional<Scope> find(String slug) {
        requireBound();
        return entities.createQuery("SELECT s FROM Scope s WHERE s.slug = :slug", Scope.class)
            .setParameter("slug", slug).getResultStream().findFirst();
    }

    /**
     * Fails loudly where {@code app.tenant_id} or {@code app.subject} is
     * unbound. It runs before the read rather than interpreting its answer,
     * because after the fact the two cases are the same zero rows.
     */
    private void requireBound() {
        List<?> bound = entities.createNativeQuery("SELECT NULLIF(current_setting('app.tenant_id', true), '') IS NOT "
            + "NULL AND NULLIF(current_setting('app.subject', true), '') IS NOT NULL").getResultList();
        if (bound.isEmpty() || !Boolean.TRUE.equals(bound.get(0))) {
            throw new IllegalStateException("app.tenant_id or app.subject is not bound, so the read contract would "
                + "answer no scope at all, which reads as no such scope; bind both before reading it");
        }
    }
}
