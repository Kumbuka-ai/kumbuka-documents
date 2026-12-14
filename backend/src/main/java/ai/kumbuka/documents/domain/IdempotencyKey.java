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
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.TenantId;
import org.jspecify.annotations.Nullable;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

/**
 * A spent idempotency key: the caller's key, the fingerprint of the call it
 * came with, and the document that call laid down (C10.4). Held 24 hours.
 */
@Entity
@Table(name = "idempotency_key")
public class IdempotencyKey {

    /** How long a key is held. */
    public static final Duration HELD = Duration.ofHours(24);

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id")
    private @Nullable Long id;

    @TenantId
    @Convert(converter = StringUuidConverter.class)
    @Column(name = "tenant_id", nullable = false, updatable = false)
    private @Nullable String tenantId;

    @Column(name = "scope_id", nullable = false, updatable = false)
    private UUID scopeId;

    @Column(name = "caller", nullable = false, updatable = false)
    private String caller;

    @Column(name = "key", nullable = false, updatable = false)
    private String key;

    @Column(name = "fingerprint", nullable = false, updatable = false)
    private String fingerprint;

    @Column(name = "object_id", nullable = false, updatable = false)
    private UUID objectId;

    @Column(name = "first_seen_at", nullable = false, updatable = false)
    private Instant firstSeenAt;

    /** For the ORM. */
    protected IdempotencyKey() {
        this(new UUID(0, 0), "", "", "", new UUID(0, 0), Instant.EPOCH);
    }

    IdempotencyKey(UUID scopeId, String caller, String key, String fingerprint, UUID objectId, Instant firstSeenAt) {
        this.scopeId = scopeId;
        this.caller = caller;
        this.key = key;
        this.fingerprint = fingerprint;
        this.objectId = objectId;
        this.firstSeenAt = firstSeenAt;
    }

    /** The fingerprint of the call the key came with. */
    public String fingerprint() {
        return fingerprint;
    }

    /** The scope of the document the call laid down. */
    public UUID scopeId() {
        return scopeId;
    }

    /** The document the call laid down. */
    public UUID objectId() {
        return objectId;
    }
}
