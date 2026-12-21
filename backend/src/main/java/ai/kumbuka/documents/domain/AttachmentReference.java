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
import org.hibernate.annotations.TenantId;
import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.util.UUID;

/**
 * An entry of the reference index (the data model, class AttachmentReference;
 * the concept of sections, declarations and edges, section 21; V4): a section
 * that names an object of the attachment store of its scope by its kind and its
 * digest. Derived by the write that changes the body of the section, once per
 * object, and deleted with the section; never changed.
 */
@Entity
@Table(name = "attachment_reference")
public class AttachmentReference {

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

    @Column(name = "section_id", nullable = false, updatable = false)
    private UUID sectionId;

    @Column(name = "kind", nullable = false, updatable = false)
    private String kind;

    @Column(name = "sha256", nullable = false, updatable = false)
    private String sha256;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    /** For the ORM. */
    protected AttachmentReference() {
        this.id = new UUID(0, 0);
        this.scopeId = new UUID(0, 0);
        this.sectionId = new UUID(0, 0);
        this.kind = "";
        this.sha256 = "";
        this.createdAt = Instant.EPOCH;
    }

    /** The reference of {@code section} to {@code object}, stored at {@code now}. */
    AttachmentReference(Section section, AttachmentObject object, Instant now) {
        this.id = UUID.randomUUID();
        this.scopeId = section.scopeId();
        this.sectionId = section.id();
        this.kind = object.kind();
        this.sha256 = object.sha256();
        this.createdAt = now;
    }
}
