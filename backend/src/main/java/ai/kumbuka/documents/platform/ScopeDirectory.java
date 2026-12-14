/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.platform;

import ai.kumbuka.documents.domain.DocumentService;
import ai.kumbuka.documents.domain.Scope;
import ai.kumbuka.documents.domain.ScopePermission;
import ai.kumbuka.documents.repository.ScopeAccessRepository;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.transaction.Transactional;

import java.util.Optional;
import java.util.UUID;

/**
 * The platform's answer to two questions about a scope: whether a subject sees
 * it, and which permissions of this service the subject holds in it. Both are
 * read from the platform's read contract, {@code platform.scope_access}, under
 * the bound tenant and subject (REA-0001 S2); nothing is read from the token
 * (C15.3).
 *
 * <p><strong>The permissions of the community edition.</strong> The community
 * edition has no role source: the view is its one statement of what a subject
 * may do in a scope. A subject that sees a scope -- the view answers its row --
 * holds the read permission there, {@value DocumentService#PERMISSION_READ}; a subject
 * that sees none holds no permission of this service, and a call naming the
 * scope answers {@code NOT_FOUND}, never a permission refusal (REQ-0017, C8.7).
 * The create permission, {@value DocumentService#PERMISSION_CREATE}, is the platform's
 * write right, {@code can_write}. The view derives that right as "not locked and
 * not muted", so in a locked scope it is false for every subject; the lock is
 * an object rule the service decides after the permission (C8.7), so in a
 * locked scope the permission is granted to a subject that sees the scope and
 * the write is then refused with {@code SCOPE_LOCKED}. A muted member in an
 * unlocked scope holds the read permission alone and is refused with
 * {@code SCOPE_READ_ONLY}.
 */
@ApplicationScoped
public class ScopeDirectory {

    private final ScopeAccessRepository scopes;

    public ScopeDirectory(ScopeAccessRepository scopes) {
        this.scopes = scopes;
    }

    /** The scope named {@code slug}, where {@code subject} sees it. */
    @Transactional
    public Optional<VisibleScope> visible(String subject, String slug) {
        scopes.bindSubject(subject);
        return scopes.find(slug).map(scope -> new VisibleScope(scope.id(), scope.slug()));
    }

    /** Whether {@code subject} holds {@code permission} in the scope it names. */
    @Transactional
    public boolean permits(String subject, ScopePermission permission) {
        scopes.bindSubject(subject);
        Optional<Scope> scope = scopes.find(permission.scope());
        if (scope.isEmpty()) {
            return false;
        }
        return switch (permission.getName()) {
            case DocumentService.PERMISSION_READ -> true;
            case DocumentService.PERMISSION_CREATE -> scope.get().canWrite() || scope.get().locked();
            default -> false;
        };
    }

    /**
     * A scope a caller sees.
     *
     * @param id   its technical identity, which a document stores and a log line names (C13.3)
     * @param slug its name, which a call addresses
     */
    public record VisibleScope(UUID id, String slug) {
    }
}
