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
 * The settings row of a folder of a scope (V3; the data model, class Folder):
 * its title and its purpose. A scope has the folder {@code default} without a
 * row (REA-0001 D8, {@link Folders}); a row arises with the first setting
 * written for a folder, and no call of this step writes one.
 *
 * <p>Immutable: the service reads the row for the catalogue of a scope
 * ({@code digest}, REA-0001 S8) and writes nothing to it; the runtime role
 * holds {@code SELECT} on the table and nothing else (V3). The column
 * {@code withdrawn} decides nothing in this step, so it is not mapped; it
 * comes with the folder declarations. Neither are the conflict token and the
 * times, which no answer of this step shows.
 */
@Entity
@Immutable
@Table(name = "folder")
public class Folder {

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

    @Column(name = "selector", nullable = false, updatable = false)
    private String selector;

    @Column(name = "title", nullable = false, updatable = false)
    private String title;

    @Column(name = "purpose", nullable = false, updatable = false)
    private String purpose;

    /** For the ORM. */
    protected Folder() {
        this.id = new UUID(0, 0);
        this.scopeId = new UUID(0, 0);
        this.selector = "";
        this.title = "";
        this.purpose = "";
    }

    /** Its technical identity. */
    public UUID id() {
        return id;
    }

    /** The scope it belongs to. */
    public UUID scopeId() {
        return scopeId;
    }

    /** The selector of the folder, its name in an address. */
    public String selector() {
        return selector;
    }

    /** The title the folder carries. */
    public String title() {
        return title;
    }

    /** What the folder is for. */
    public String purpose() {
        return purpose;
    }
}
