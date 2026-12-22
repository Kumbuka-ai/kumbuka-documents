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

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/**
 * A tag attachment (the data model, section 4; ADR-0054; V3): a token of the
 * vocabulary of a scope attached to exactly one owner, a document or a
 * section of that scope, each for itself -- a section inherits nothing from
 * its document, and a document nothing from its sections. An attachment is a
 * relation of its owner, not a state of it: laying one down or deleting it
 * changes neither the version, nor the time, nor the conflict token of the
 * owner (ADR-0054 C16). The token is stored as text: a token is declared once
 * in a scope and never renamed (ADR-0054 C14), so within the scope it is the
 * identity of the tag. Who attached it is not stored; the data model does not
 * carry it. No row is ever changed: {@code tag_attach} inserts one,
 * {@code tag_detach} deletes it, and the cascades of V3 take it with its
 * owner.
 */
@Entity
@Table(name = "tag_attachment")
public class TagAttachment {

    /**
     * The order the tokens of an object are read in: by their bytes in UTF-8,
     * unsigned, whatever the collation of the database.
     */
    public static final Comparator<String> BYTE_ORDER = (left, right) -> Arrays.compareUnsigned(
        left.getBytes(StandardCharsets.UTF_8), right.getBytes(StandardCharsets.UTF_8));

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

    @Column(name = "document_id", updatable = false)
    private @Nullable UUID documentId;

    @Column(name = "section_id", updatable = false)
    private @Nullable UUID sectionId;

    @Column(name = "token", nullable = false, updatable = false)
    private String token;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    /** For the ORM. */
    protected TagAttachment() {
        this.id = new UUID(0, 0);
        this.scopeId = new UUID(0, 0);
        this.token = "";
        this.createdAt = Instant.EPOCH;
    }

    private TagAttachment(UUID scopeId, @Nullable UUID documentId, @Nullable UUID sectionId, String token,
                          Instant now) {
        this.id = UUID.randomUUID();
        this.scopeId = scopeId;
        this.documentId = documentId;
        this.sectionId = sectionId;
        this.token = token;
        this.createdAt = now;
    }

    /** The attachment of {@code token} to {@code document}, laid down at {@code now}. */
    static TagAttachment of(Document document, String token, Instant now) {
        return new TagAttachment(document.scopeId(), document.id(), null, token, now);
    }

    /** The attachment of {@code token} to {@code section}, laid down at {@code now}. */
    static TagAttachment of(Section section, String token, Instant now) {
        return new TagAttachment(section.scopeId(), null, section.id(), token, now);
    }

    /** {@code tokens}, sorted by {@link #BYTE_ORDER}. */
    public static List<String> inByteOrder(Collection<String> tokens) {
        return tokens.stream().sorted(BYTE_ORDER).toList();
    }
}
