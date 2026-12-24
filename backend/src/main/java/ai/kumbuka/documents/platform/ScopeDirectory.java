/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.platform;

import ai.kumbuka.documents.domain.ScopePermission;
import ai.kumbuka.documents.repository.ScopeAccessRepository;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.transaction.Transactional;

import java.util.Collection;
import java.util.Optional;
import java.util.UUID;

/**
 * The platform's answer to two questions about a scope: whether a caller sees
 * it, and whether the caller holds a permission of this service there.
 *
 * <p>The two halves come from two places, as in kumbuka-memory. Which scopes a
 * subject may enter is read from the platform's read contract,
 * {@code platform.scope_access}, under the bound tenant and subject
 * (REA-0001 S2). Which permissions of this service the caller holds comes from
 * the system roles of its token through the fixed mapping {@link SystemRoles}.
 * The write right the view publishes ({@code can_write}) decides nothing in
 * this service; the lock and the retirement of a scope are object rules the
 * domain service decides after the permission ({@code SCOPE_LOCKED}, C8.7).
 *
 * <p>A caller sees a scope where the view answers it and the caller holds a
 * permission of this service; a caller that holds none sees no scope of it,
 * and a call naming one answers {@code NOT_FOUND}, never a permission refusal
 * (REQ-0017, C8.7).
 */
@ApplicationScoped
public class ScopeDirectory {

    private final ScopeAccessRepository scopes;

    public ScopeDirectory(ScopeAccessRepository scopes) {
        this.scopes = scopes;
    }

    /** The scope named {@code slug}, where the caller -- {@code subject} with {@code roles} -- sees it. */
    @Transactional
    public Optional<VisibleScope> visible(String subject, Collection<String> roles, String slug) {
        if (SystemRoles.permissionsOf(roles).isEmpty()) {
            return Optional.empty();
        }
        scopes.bindSubject(subject);
        return scopes.find(slug).map(scope -> new VisibleScope(scope.id(), scope.slug(),
            scope.locked() || scope.archived()));
    }

    /** Whether the caller -- {@code subject} with {@code roles} -- holds {@code permission} in the scope it names. */
    @Transactional
    public boolean permits(String subject, Collection<String> roles, ScopePermission permission) {
        if (!SystemRoles.permissionsOf(roles).contains(permission.getName())) {
            return false;
        }
        scopes.bindSubject(subject);
        return scopes.find(permission.scope()).isPresent();
    }

    /**
     * A scope a caller sees.
     *
     * @param id     its technical identity, which a document stores and a log line names (C13.3)
     * @param slug   its name, which a call addresses
     * @param frozen whether the scope is locked or retired, so that it takes no write
     *               ({@code SCOPE_LOCKED}, C8.7); read with its name, for a call that decides the
     *               lock before the permission
     */
    public record VisibleScope(UUID id, String slug, boolean frozen) {
    }
}
