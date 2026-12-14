/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import java.security.Permission;
import java.util.Objects;

/**
 * A permission of this service over the scope a call addresses: what a method
 * of a domain service declares with {@code @PermissionsAllowed}, checked
 * before its body runs (ADR-0053, DEC-0054; C8.7, "permission before object
 * rules").
 *
 * <p>It stands in for the permission over a scope of the platform's security
 * library, which a service of the platform embeds and which this service
 * does not take in yet. A service that takes the library in replaces this
 * class and the check of
 * {@code platform.CallerPermissions} by it; the gates keep their form.
 */
public final class ScopePermission extends Permission {

    private static final long serialVersionUID = 1L;

    private final String scope;

    /**
     * Built by the security layer for every call of a gate.
     *
     * @param name  the permission, {@code <service>.<object>.<act>}
     * @param scope the slug of the scope the call addresses, bound by name to the method's parameter
     */
    public ScopePermission(String name, String scope) {
        super(name);
        this.scope = scope;
    }

    /** The slug of the scope the call addresses. */
    public String scope() {
        return scope;
    }

    @Override
    public boolean implies(Permission permission) {
        return equals(permission);
    }

    @Override
    public String getActions() {
        return "";
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof ScopePermission that && getName().equals(that.getName()) && scope.equals(that.scope);
    }

    @Override
    public int hashCode() {
        return Objects.hash(getName(), scope);
    }
}
