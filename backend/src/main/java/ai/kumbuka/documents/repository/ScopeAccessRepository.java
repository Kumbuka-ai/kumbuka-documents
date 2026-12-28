/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.repository;

import ai.kumbuka.documents.domain.Scope;
import ai.kumbuka.documents.domain.ScopeState;
import ai.kumbuka.documents.domain.Tag;
import ai.kumbuka.documents.tenancy.TenantBound;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.persistence.EntityManager;
import jakarta.transaction.Transactional;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * The read of the platform's read contracts, the views
 * {@code platform.scope_access} (REA-0001 S2) and {@code platform.tag_access},
 * the vocabulary of tags of the scopes (ADR-0054 C20 to C22). Neither relation
 * is this service's: the platform publishes them, the runtime role holds
 * {@code SELECT} on them and nothing else, and both answer for two
 * transaction-local settings, {@code app.tenant_id}, which the tenancy
 * template binds, and {@code app.subject}, which {@link #bindSubject} binds:
 * {@code platform.tag_access} answers the tags of the scopes
 * {@code platform.scope_access} answers.
 *
 * <h2>Why an empty answer is never read as one here</h2>
 *
 * Unbound, either view answers zero rows, and zero rows read exactly like "no
 * such scope" or "no such tag": the plausible repair would be to widen a privilege or to fall back on
 * a table of its own, both repairs of a symptom whose cause was a forgotten
 * binding. So every read checks both settings first and fails loudly where
 * either is unbound, with an {@link IllegalStateException} that names the
 * binding (an {@code UNEXPECTED_FAILURE} at the edge, logged with its
 * reference); only with both bound is an empty answer an absent scope or an
 * undeclared tag.
 *
 * <h2>Native, and why exactly these statements are</h2>
 *
 * The two settings are {@code set_config} and {@code current_setting}, which
 * JPQL has no form for (C17.2). The views themselves are read through the
 * immutable entities {@code domain.Scope} and {@code domain.Tag}.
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
     * Whether the scope {@code scopeId} takes a write now, as the bound
     * subject sees it: its flags read as values by a statement of their own,
     * so that a scope this transaction read before -- and a persistence
     * context holds -- is not read from that copy. A write that holds its
     * locks reads it here at its write boundary.
     */
    @Transactional
    public ScopeState stateNow(UUID scopeId) {
        requireBound();
        List<Object[]> flags = entities.createQuery("SELECT s.locked, s.archived FROM Scope s WHERE s.id = :scope",
                Object[].class)
            .setParameter("scope", scopeId).getResultList();
        if (flags.isEmpty()) {
            return ScopeState.ABSENT;
        }
        return Boolean.TRUE.equals(flags.get(0)[0]) || Boolean.TRUE.equals(flags.get(0)[1]) ? ScopeState.LOCKED
            : ScopeState.WRITABLE;
    }

    /**
     * The scope named {@code slug}, as {@code subject} sees it, the subject
     * bound and the view read in one transaction, for a caller that holds none
     * of its own; empty where the subject sees no scope of that name.
     */
    @Transactional
    public Optional<Scope> findAs(String subject, String slug) {
        bindSubject(subject);
        return find(slug);
    }

    /**
     * The tag {@code token} of the scope {@code scopeId}, of either status, as
     * the bound subject sees it; empty where the scope declares no tag of that
     * token, or the subject does not see the scope. Read by the scope and the
     * token together, never by the token alone, so that the tag of another
     * scope is never the answer.
     */
    @Transactional
    public Optional<Tag> tag(UUID scopeId, String token) {
        requireBound();
        return entities.createQuery("SELECT t FROM Tag t WHERE t.scopeId = :scope AND t.token = :token", Tag.class)
            .setParameter("scope", scopeId).setParameter("token", token).getResultStream().findFirst();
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
