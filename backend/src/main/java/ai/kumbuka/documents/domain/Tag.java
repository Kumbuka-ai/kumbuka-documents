/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.Immutable;

import java.util.UUID;

/**
 * A tag of a scope's vocabulary as the platform's read contract answers it for
 * the bound tenant and subject: one row of the view {@code platform.tag_access}
 * (ADR-0054 C20 to C22), which the platform publishes and on which the runtime
 * role holds {@code SELECT} and nothing else. The vocabulary is the
 * platform's: this service declares no tag, withdraws none, holds no copy and
 * never reads the platform's base table. The view joins every tag to
 * {@code platform.scope_access}, so a tag of a scope the bound subject does not
 * see, or of another tenant, is no row at all.
 *
 * <p>Immutable: the service reads the contract and writes nothing to it. The
 * view carries no tenant column -- its tenant comes from the join on
 * {@code platform.scope_access}, which carries the tenant predicate in its own
 * definition --, so this entity, unlike every other, has no {@code @TenantId}.
 * The view also publishes {@code description}, which decides nothing in this
 * service, so it is not mapped.
 */
@Entity
@Immutable
@Table(name = "tag_access", schema = "platform")
public class Tag {

    /** The status of a tag that takes new attachments. */
    public static final String DECLARED = "declared";

    /** The status of a tag that takes no new attachment; the standing ones stay (ADR-0054 C11 to C13). */
    public static final String WITHDRAWN = "withdrawn";

    @Id
    @Column(name = "tag_id", nullable = false)
    private UUID id;

    @Column(name = "scope_id", nullable = false)
    private UUID scopeId;

    @Column(name = "token", nullable = false)
    private String token;

    @Column(name = "status", nullable = false)
    private String status;

    /** For the ORM. */
    protected Tag() {
        this.id = new UUID(0, 0);
        this.scopeId = new UUID(0, 0);
        this.token = "";
        this.status = WITHDRAWN;
    }

    /** Its identity in the platform's vocabulary; no attachment stores it, since the token is the tag's identity in its scope. */
    public UUID id() {
        return id;
    }

    /** The scope that declares it. */
    public UUID scopeId() {
        return scopeId;
    }

    /** Its token, the identity of the tag within its scope (ADR-0054 C14). */
    public String token() {
        return token;
    }

    /** Whether the platform has withdrawn it. */
    public boolean withdrawn() {
        return WITHDRAWN.equals(status);
    }
}
