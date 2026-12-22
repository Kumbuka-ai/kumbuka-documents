/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.repository;

import ai.kumbuka.documents.domain.Folder;
import ai.kumbuka.documents.tenancy.TenantBound;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.persistence.EntityManager;
import jakarta.transaction.Transactional;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

/**
 * The settings rows of the folders in the store (V3). The access API lives
 * here and nowhere else (C17.1), bound to the tenant and in a transaction on
 * every public method (C19.3). The runtime role holds SELECT on the table and
 * nothing else (V3): the catalogue of a scope reads the rows of its folders,
 * and nothing writes one in this step.
 *
 * <p>The read binds the scope and the selectors in its own statement. The
 * table's restrictive policy {@code folder_scope_visible} holds for INSERT
 * alone, so without that binding a session of the tenant would read the rows
 * of every scope of the tenant, those of the scopes its subject sees and those
 * of the others alike; the tenant policy and the ORM bind the tenant.
 */
@ApplicationScoped
@TenantBound
public class FolderRepository {

    private final EntityManager entities;

    public FolderRepository(EntityManager entities) {
        this.entities = entities;
    }

    /** The rows of the folders {@code selectors} of the scope {@code scopeId}; a folder without one has none. */
    @Transactional
    public List<Folder> of(UUID scopeId, Collection<String> selectors) {
        return entities.createQuery("SELECT f FROM Folder f WHERE f.scopeId = :scope AND f.selector IN :selectors",
                Folder.class)
            .setParameter("scope", scopeId).setParameter("selectors", selectors).getResultList();
    }
}
