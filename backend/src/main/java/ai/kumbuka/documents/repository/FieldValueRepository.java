/*
 * Copyright (c) 2026-2027 JBAConsult - Architekturberatung Johannes Bayer-Albert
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
import org.hibernate.Session;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The values of the declared fields in the store (V10). The access API lives
 * here and nowhere else (C17.1), bound to the tenant and in a transaction on
 * every public method (C19.3). The runtime role holds SELECT and INSERT on
 * both tables, DELETE on field_value alone, and no UPDATE (V10): create, edit,
 * raise and write lay a value and its elements down ({@link #insert}) on a
 * document or a section, and write them in JDBC batches of at most
 * {@value #BATCH} rows each ({@link #save}), so that the rows of a table up
 * to {@value #BATCH} take one batch, and every further {@value #BATCH} one
 * batch more -- a value of ten elements takes the statements a value of one
 * does, as the test of the statement count measures --; edit, raise and write delete the value that stands
 * of a field they write anew or remove, its elements with it by the cascade of
 * V10, and fail where the deletion does not take exactly that value
 * ({@link #delete}); a read reads the values of one document
 * ({@link #ofDocument}), of one section ({@link #ofSection}), of the sections
 * of a page ({@link #ofSections}), and a raise those of every section of its
 * document ({@link #ofSectionsOfDocument}).
 *
 * <p>Every statement binds the scope in its own statement, as the statements
 * of the schema versions do: the tables carry restrictive policies for INSERT
 * and, field_value, for DELETE alone, so without that binding a read of a session of the tenant
 * would reach the rows of every scope of the tenant; the tenant policy and the
 * ORM bind the tenant. The values of one owner, and of the sections of a page
 * or of a document, are read with one statement, whatever their number, by
 * the unique index of the owner and the definition and the unique index of
 * the value and the position.
 */
@ApplicationScoped
@TenantBound
public class FieldValueRepository {

    private static final String SCOPE = "scope";

    /** How many rows one statement of a batch carries, as for the edges. */
    private static final int BATCH = 500;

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
        return List.copyOf(grouped(entities.createQuery("SELECT v.documentId, v.id, v.fieldDefinitionId, i.value "
                + "FROM FieldValue v LEFT JOIN FieldValueItem i ON i.fieldValueId = v.id AND i.scopeId = :scope "
                + "WHERE v.scopeId = :scope AND v.documentId = :document ORDER BY v.id, i.position", Object[].class)
            .setParameter(SCOPE, scopeId).setParameter("document", documentId).getResultList())
            .getOrDefault(documentId, List.of()));
    }

    /**
     * The values of the section {@code sectionId} of the scope
     * {@code scopeId}, as {@link #ofDocument} reads those of a document: one
     * statement.
     */
    @Transactional
    public List<StoredValue> ofSection(UUID scopeId, UUID sectionId) {
        return ofSections(scopeId, List.of(sectionId)).getOrDefault(sectionId, List.of());
    }

    /**
     * The values of the sections {@code sectionIds} of the scope
     * {@code scopeId}, by section, each with its elements in the order of
     * their positions: one statement for every section of a page, whatever
     * their number, and none where the page names no section; a section
     * without a value is absent.
     */
    @Transactional
    public Map<UUID, List<StoredValue>> ofSections(UUID scopeId, Collection<UUID> sectionIds) {
        if (sectionIds.isEmpty()) {
            return Map.of();
        }
        return grouped(entities.createQuery("SELECT v.sectionId, v.id, v.fieldDefinitionId, i.value "
                + "FROM FieldValue v LEFT JOIN FieldValueItem i ON i.fieldValueId = v.id AND i.scopeId = :scope "
                + "WHERE v.scopeId = :scope AND v.sectionId IN :sections ORDER BY v.id, i.position", Object[].class)
            .setParameter(SCOPE, scopeId).setParameter("sections", sectionIds).getResultList());
    }

    /**
     * The values of every section of the document {@code documentId} of the
     * scope {@code scopeId}, by the slug of the section, the sections in the
     * order of the outline: one statement, whatever the number of the
     * sections; a section without a value is absent. The raise of a document
     * checks them against the version it raises the document to.
     */
    @Transactional
    public Map<String, List<StoredValue>> ofSectionsOfDocument(UUID scopeId, UUID documentId) {
        return grouped(entities.createQuery("SELECT s.slug, v.id, v.fieldDefinitionId, i.value "
                + "FROM FieldValue v JOIN Section s ON s.id = v.sectionId "
                + "LEFT JOIN FieldValueItem i ON i.fieldValueId = v.id AND i.scopeId = :scope "
                + "WHERE v.scopeId = :scope AND s.documentId = :document ORDER BY s.ordinal, v.id, i.position",
                Object[].class)
            .setParameter(SCOPE, scopeId).setParameter("document", documentId).getResultList());
    }

    /**
     * The rows {@code (owner, value, definition, element)} of one statement,
     * as values by their owner in the order the statement found the owners:
     * each value with its elements in the order of the rows, a value without
     * an element with none.
     */
    private static <K> Map<K, List<StoredValue>> grouped(List<Object[]> rows) {
        Map<K, Map<UUID, Held>> held = new LinkedHashMap<>();
        for (Object[] row : rows) {
            @SuppressWarnings("unchecked")
            K owner = (K) row[0];
            Held value = held.computeIfAbsent(owner, key -> new LinkedHashMap<>())
                .computeIfAbsent((UUID) row[1], id -> new Held((UUID) row[2], new ArrayList<>()));
            if (row[3] != null) {
                value.elements().add((String) row[3]);
            }
        }
        Map<K, List<StoredValue>> stored = new LinkedHashMap<>();
        held.forEach((owner, values) -> {
            List<StoredValue> owned = new ArrayList<>();
            values.forEach((id, value) -> owned.add(new StoredValue(id, value.definition(), value.elements())));
            stored.put(owner, List.copyOf(owned));
        });
        return stored;
    }

    /** A value as its rows are read: its field definition and the elements found so far. */
    private record Held(UUID definition, List<String> elements) {
    }

    /** Lays down a value or an element of one; {@link #save} writes it. */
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

    /**
     * Writes every row this transaction laid down, so that a refusal of the
     * database falls here: the consecutive rows of one table in JDBC batches
     * of at most {@value #BATCH} rows each, not row by row with a round trip
     * each.
     */
    @Transactional
    public void save() {
        Session session = entities.unwrap(Session.class);
        Integer before = session.getJdbcBatchSize();
        session.setJdbcBatchSize(BATCH);
        try {
            entities.flush();
        } finally {
            session.setJdbcBatchSize(before);
        }
    }
}
