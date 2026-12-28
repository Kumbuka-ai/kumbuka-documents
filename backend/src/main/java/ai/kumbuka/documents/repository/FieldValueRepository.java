/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.repository;

import ai.kumbuka.documents.domain.FieldValue;
import ai.kumbuka.documents.domain.FieldValueItem;
import ai.kumbuka.documents.domain.StoredValue;
import ai.kumbuka.documents.tenancy.TenantBound;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.persistence.EntityManager;
import jakarta.transaction.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The values of the declared fields in the store (V10). The access API lives
 * here and nowhere else (C17.1), bound to the tenant and in a transaction on
 * every public method (C19.3). The runtime role holds SELECT and INSERT on
 * both tables, DELETE on field_value alone, and no UPDATE (V10): create and
 * edit lay a value and its elements down ({@link #insert}), edit deletes the value that stands of a
 * field it writes anew or removes, its elements with it by the cascade of V10,
 * and fails where the deletion does not take exactly that value
 * ({@link #delete}), and a read reads the values of one document
 * ({@link #ofDocument}).
 *
 * <p>Every statement binds the scope in its own statement, as the statements
 * of the schema versions do: the tables carry restrictive policies for INSERT
 * and, field_value, for DELETE alone, so without that binding a read of a session of the tenant
 * would reach the rows of every scope of the tenant; the tenant policy and the
 * ORM bind the tenant. The values of one document are read with one
 * statement, whatever their number, by the unique index of the owner and the
 * definition and the unique index of the value and the position.
 */
@ApplicationScoped
@TenantBound
public class FieldValueRepository {

    private static final String SCOPE = "scope";

    private final EntityManager entities;

    public FieldValueRepository(EntityManager entities) {
        this.entities = entities;
    }

    /**
     * The values of the document {@code documentId} of the scope
     * {@code scopeId}, each with its elements in the order of their
     * positions, with one statement; a value without an element, the empty
     * list of a field that is many, with none.
     */
    @Transactional
    public List<StoredValue> ofDocument(UUID scopeId, UUID documentId) {
        List<Object[]> rows = entities.createQuery("SELECT v.id, v.fieldDefinitionId, i.value FROM FieldValue v "
                + "LEFT JOIN FieldValueItem i ON i.fieldValueId = v.id AND i.scopeId = :scope "
                + "WHERE v.scopeId = :scope AND v.documentId = :document ORDER BY v.id, i.position", Object[].class)
            .setParameter(SCOPE, scopeId).setParameter("document", documentId).getResultList();
        Map<UUID, Held> held = new LinkedHashMap<>();
        for (Object[] row : rows) {
            Held value = held.computeIfAbsent((UUID) row[0], id -> new Held((UUID) row[1], new ArrayList<>()));
            if (row[2] != null) {
                value.elements().add((String) row[2]);
            }
        }
        List<StoredValue> stored = new ArrayList<>();
        held.forEach((id, value) -> stored.add(new StoredValue(id, value.definition(), value.elements())));
        return List.copyOf(stored);
    }

    /** A value as its rows are read: its field definition and the elements found so far. */
    private record Held(UUID definition, List<String> elements) {
    }

    /** Lays down a value or an element of one. */
    @Transactional
    public void insert(Object row) {
        if (!(row instanceof FieldValue) && !(row instanceof FieldValueItem)) {
            throw new IllegalArgumentException("a row of field_value or field_value_item, not a "
                + row.getClass().getSimpleName());
        }
        entities.persist(row);
    }

    /**
     * Deletes the value {@code valueId} of the scope {@code scopeId}; its
     * elements go by the cascade of V10. The value was read in this
     * transaction, so the statement must delete exactly it: where it deletes
     * no row -- a restrictive policy hides it, or a concurrent call took it --
     * or more than one, the call fails and its transaction rolls back, so that
     * a field is never laid down a second time beside the value it was to
     * replace and no write ends as if it had replaced it.
     *
     * @throws IllegalStateException where the statement deletes other than one row
     */
    @Transactional
    public void delete(UUID scopeId, UUID valueId) {
        int deleted = entities.createQuery("DELETE FROM FieldValue v WHERE v.scopeId = :scope AND v.id = :value")
            .setParameter(SCOPE, scopeId).setParameter("value", valueId).executeUpdate();
        if (deleted != 1) {
            throw new IllegalStateException("the deletion of a field value read in this transaction deleted "
                + deleted + " rows");
        }
    }

    /** Writes every row this transaction laid down, so that a refusal of the database falls here. */
    @Transactional
    public void save() {
        entities.flush();
    }
}
