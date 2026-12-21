/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import ai.kumbuka.documents.tenancy.StringUuidConverter;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.Immutable;
import org.hibernate.annotations.TenantId;
import org.jspecify.annotations.Nullable;

import java.util.UUID;

/**
 * A redirect, the former address a move leaves behind and the current address
 * it leads to (the concept of sections, declarations and edges, section 13;
 * V4): both within the scope, {@code <folder>/<document>} or
 * {@code <folder>/<document>/<section>}, without scheme and scope.
 *
 * <p>Immutable: this step reads redirects and writes none. The verb move,
 * which lays them down and collapses their chains, is not built yet; until it
 * is, a redirect is laid down by a test alone. The times of the row are not
 * mapped, since nothing here reads them.
 */
@Entity
@Immutable
@Table(name = "redirect")
public class Redirect {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    /** The tenancy axis, layer 1 of the enforcement model: set and filtered by the ORM. */
    @TenantId
    @Convert(converter = StringUuidConverter.class)
    @Column(name = "tenant_id", nullable = false, updatable = false)
    private @Nullable String tenantId;

    @Column(name = "scope_id", nullable = false, updatable = false)
    private UUID scopeId;

    @Column(name = "former_address", nullable = false, updatable = false)
    private String formerAddress;

    @Column(name = "current_address", nullable = false, updatable = false)
    private String currentAddress;

    /** For the ORM. */
    protected Redirect() {
        this.id = new UUID(0, 0);
        this.scopeId = new UUID(0, 0);
        this.formerAddress = "";
        this.currentAddress = "";
    }

    /** The former address, within the scope. */
    public String formerAddress() {
        return formerAddress;
    }

    /** The current address, within the scope. */
    public String currentAddress() {
        return currentAddress;
    }
}
