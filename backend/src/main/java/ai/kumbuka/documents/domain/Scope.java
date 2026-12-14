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
 * A scope as the platform's read contract answers it for the bound tenant and
 * subject: one row of the view {@code platform.scope_access}, which the
 * platform publishes and on which the runtime role holds {@code SELECT} and
 * nothing else (REA-0001 S2). The service holds no scope table of its own and
 * never reads the platform's base tables; the view answers whether the bound
 * subject may enter the scope, and a scope it may not enter is no row at all.
 *
 * <p>Immutable: the service reads the contract and writes nothing to it.
 * {@code archived} and {@code locked} are the platform's axes of the scope,
 * read on every write; {@code canWrite} is the subject's write right as the
 * platform publishes it.
 */
@Entity
@Immutable
@Table(name = "scope_access", schema = "platform")
public class Scope {

    @Id
    @Column(name = "scope_id", nullable = false)
    private UUID id;

    @TenantId
    @Convert(converter = StringUuidConverter.class)
    @Column(name = "tenant_id", nullable = false, updatable = false)
    private @Nullable String tenantId;

    @Column(name = "slug", nullable = false)
    private String slug;

    @Column(name = "archived", nullable = false)
    private boolean archived;

    @Column(name = "locked", nullable = false)
    private boolean locked;

    @Column(name = "can_write", nullable = false)
    private boolean canWrite;

    /** For the ORM. */
    protected Scope() {
        this.id = new UUID(0, 0);
        this.slug = "";
    }

    /** Its technical identity, which a log line names (C13.3) and a document stores. */
    public UUID id() {
        return id;
    }

    /** Its name, which an address carries. */
    public String slug() {
        return slug;
    }

    /** Whether the scope is retired; it takes no write (REA-0001 S2, SCOPE_LOCKED). */
    public boolean archived() {
        return archived;
    }

    /** Whether the scope's content is frozen; it takes no write (C8.7, SCOPE_LOCKED). */
    public boolean locked() {
        return locked;
    }

    /**
     * Whether the platform grants the bound subject the write right here. The
     * view derives it as not locked and not muted, so a locked scope answers
     * false for every subject.
     */
    public boolean canWrite() {
        return canWrite;
    }
}
