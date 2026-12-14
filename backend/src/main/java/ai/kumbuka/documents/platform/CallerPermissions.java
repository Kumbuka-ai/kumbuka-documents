/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.platform;

import ai.kumbuka.documents.domain.ScopePermission;
import io.quarkus.security.identity.AuthenticationRequestContext;
import io.quarkus.security.identity.SecurityIdentity;
import io.quarkus.security.identity.SecurityIdentityAugmentor;
import io.quarkus.security.runtime.QuarkusSecurityIdentity;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;

import java.util.Set;

/**
 * The permission check of the community edition: gives every authenticated
 * identity the check the security layer runs for a {@link ScopePermission}
 * before a gate's method body (ADR-0053, DEC-0054), answered by the scope
 * directory when the gate is called: the scope from the platform's read
 * contract, the permission from the system roles of the token through
 * {@link SystemRoles}.
 *
 * <p>It stands in for the check of the platform's security library, which this
 * service does not take in yet; a service that embeds the library removes
 * this class together with {@code domain.ScopePermission}.
 */
@ApplicationScoped
public class CallerPermissions implements SecurityIdentityAugmentor {

    private final ScopeDirectory directory;

    public CallerPermissions(ScopeDirectory directory) {
        this.directory = directory;
    }

    @Override
    public Uni<SecurityIdentity> augment(SecurityIdentity identity, AuthenticationRequestContext context) {
        if (identity.isAnonymous()) {
            return Uni.createFrom().item(identity);
        }
        String subject = identity.getPrincipal().getName();
        Set<String> roles = identity.getRoles();
        return Uni.createFrom().item(QuarkusSecurityIdentity.builder(identity)
            .addPermissionChecker(permission -> Uni.createFrom().item(() ->
                permission instanceof ScopePermission scoped && directory.permits(subject, roles, scoped)))
            .build());
    }
}
