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
 * An edge, the reference from a source of this service to a target address
 * (the data model, class Edge; the concept of sections, declarations and
 * edges, section 5; V4). The table holds outgoing edges only, and the scope of
 * an edge is the scope of its source. Two origins lie in it. An edge of the
 * prose is derived by a write from a section body: source the section, origin
 * {@code prose}, no field definition. An edge of a field is one element of a
 * value of a declared field of type {@code ref}: source the document or the
 * section that carries the value, origin {@code field}, the field definition
 * of the field (V11). Both carry the target as written and the state it had
 * when the write stored it. No row is ever changed: the edges of the prose of
 * a section are replaced as a set by the write that changes its body, the
 * edges of a field of an owner by the write that changes the value of that
 * field, neither touching the other; and the state is computed again on every
 * read (REA-0001 S8), save {@code cross-service-unchecked}, which no read
 * resolves.
 */
@Entity
@Table(name = "edge")
public class Edge {

    /** The origin of an edge the prose of a body yields. */
    public static final String PROSE = "prose";

    /** The origin of an edge an element of a value of a field of type {@code ref} yields. */
    public static final String FIELD = "field";

    /** The state of an edge whose target stands now. */
    public static final String RESOLVED = "resolved";

    /** The state of an edge whose target does not stand now. */
    public static final String UNRESOLVED = "unresolved";

    /**
     * The state a read computes for an edge whose target is a document in the
     * trash or a live section of one, the trash marker (REA-0001 S8); never
     * stored.
     */
    public static final String TRASHED = "trashed";

    /**
     * The state a read computes for an edge whose target is a former address
     * whose current address holds a live object, the redirect marker (the
     * concept, section 13); never stored.
     */
    public static final String MOVED = "moved";

    /**
     * The state of an edge to another service, or of an edge of the prose to
     * another scope of this one: its form is checked, it is never resolved
     * (the concept, section 5). A field takes no target in another scope.
     */
    public static final String CROSS_SERVICE_UNCHECKED = "cross-service-unchecked";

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

    @Column(name = "origin", nullable = false, updatable = false)
    private String origin;

    @Column(name = "field_definition_id", updatable = false)
    private @Nullable UUID fieldDefinitionId;

    @Column(name = "target_address", nullable = false, updatable = false)
    private String targetAddress;

    @Column(name = "target_scope", nullable = false, updatable = false)
    private String targetScope;

    @Column(name = "state", nullable = false, updatable = false)
    private String state;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    /** For the ORM. */
    protected Edge() {
        this.id = new UUID(0, 0);
        this.scopeId = new UUID(0, 0);
        this.origin = PROSE;
        this.targetAddress = "";
        this.targetScope = "";
        this.state = UNRESOLVED;
        this.createdAt = Instant.EPOCH;
    }

    /**
     * An edge from the prose of {@code section} to {@code reference}, in the
     * state {@code state}, stored at {@code now}.
     */
    Edge(Section section, ProseReference reference, String state, Instant now) {
        this.id = UUID.randomUUID();
        this.scopeId = section.scopeId();
        this.sectionId = section.id();
        this.origin = PROSE;
        this.targetAddress = reference.target();
        this.targetScope = reference.scope();
        this.state = state;
        this.createdAt = now;
    }

    /**
     * An edge of the field {@code definition} from {@code document} to
     * {@code reference}, in the state {@code state}, stored at {@code now}.
     */
    Edge(Document document, UUID definition, ProseReference reference, String state, Instant now) {
        this(document.scopeId(), definition, reference, state, now);
        this.documentId = document.id();
    }

    /**
     * An edge of the field {@code definition} from {@code section} to
     * {@code reference}, in the state {@code state}, stored at {@code now}.
     */
    Edge(Section section, UUID definition, ProseReference reference, String state, Instant now) {
        this(section.scopeId(), definition, reference, state, now);
        this.sectionId = section.id();
    }

    private Edge(UUID scopeId, UUID definition, ProseReference reference, String state, Instant now) {
        this.id = UUID.randomUUID();
        this.scopeId = scopeId;
        this.origin = FIELD;
        this.fieldDefinitionId = definition;
        this.targetAddress = reference.target();
        this.targetScope = reference.scope();
        this.state = state;
        this.createdAt = now;
    }
}
