/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.repository;

import ai.kumbuka.documents.domain.TagAttachment;
import ai.kumbuka.documents.tenancy.TenantBound;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.persistence.EntityManager;
import jakarta.persistence.TypedQuery;
import jakarta.transaction.Transactional;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * The tag attachments in the store (ADR-0054; V3). The access API lives here
 * and nowhere else (C17.1), bound to the tenant and in a transaction on every
 * public method (C19.3). The runtime role holds SELECT, INSERT and DELETE on
 * the table and no UPDATE (V3): {@code tag_attach} inserts a row,
 * {@code tag_detach} deletes it, and a read reads the tokens of the objects it
 * answers. The tokens of the objects of one answer are read with a fixed
 * number of statements, whatever the number of objects: one per kind of owner
 * the answer reads, {@link #ofDocuments} for its documents and
 * {@link #ofSections} for its sections, never one per row of a page. A query
 * reads them bound to the scope it reads as well, where its selection names
 * {@code tags} ({@link #ofDocuments(UUID, Collection)},
 * {@link #ofSections(UUID, Collection)}). The export reads them bound to the
 * scope and cut at a number of rows ({@link #ofDocumentUpTo},
 * {@link #ofSectionUpTo}, {@link #ofSectionsUpTo}), so that it never holds
 * more of them than that number; where a page of sections carries more, it
 * reads them section by section, one statement per section, which is no
 * answer of a call.
 * The order of the tokens is the domain's ({@link TagAttachment#BYTE_ORDER}),
 * not the collation's, so no statement here sorts.
 */
@ApplicationScoped
@TenantBound
public class TagAttachmentRepository {

    private static final String TOKEN = "token";
    private static final String SCOPE = "scope";
    private static final String OWNER = "owner";
    private static final String OWNERS = "owners";

    private final EntityManager entities;

    public TagAttachmentRepository(EntityManager entities) {
        this.entities = entities;
    }

    /** The tokens attached to each of the documents {@code documentIds}, by document; one without any is absent. */
    @Transactional
    public Map<UUID, List<String>> ofDocuments(Collection<UUID> documentIds) {
        return byOwner("SELECT t.documentId, t.token FROM TagAttachment t WHERE t.documentId IN :owners", documentIds);
    }

    /** The tokens attached to each of the sections {@code sectionIds}, by section; one without any is absent. */
    @Transactional
    public Map<UUID, List<String>> ofSections(Collection<UUID> sectionIds) {
        return byOwner("SELECT t.sectionId, t.token FROM TagAttachment t WHERE t.sectionId IN :owners", sectionIds);
    }

    /**
     * The tokens attached to each of the documents {@code documentIds} of the
     * scope {@code scopeId}, by document, the statement bound to the scope;
     * one without any is absent.
     */
    @Transactional
    public Map<UUID, List<String>> ofDocuments(UUID scopeId, Collection<UUID> documentIds) {
        return byOwner("SELECT t.documentId, t.token FROM TagAttachment t WHERE t.scopeId = :scope"
            + " AND t.documentId IN :owners", scopeId, documentIds);
    }

    /**
     * The tokens attached to each of the sections {@code sectionIds} of the
     * scope {@code scopeId}, by section, the statement bound to the scope; one
     * without any is absent.
     */
    @Transactional
    public Map<UUID, List<String>> ofSections(UUID scopeId, Collection<UUID> sectionIds) {
        return byOwner("SELECT t.sectionId, t.token FROM TagAttachment t WHERE t.scopeId = :scope"
            + " AND t.sectionId IN :owners", scopeId, sectionIds);
    }

    /**
     * At most {@code rows} of the tokens attached to the document
     * {@code documentId} of the scope {@code scopeId}, the statement bound to
     * the scope and cut at {@code rows}, in no order: for the export, which
     * takes them only where fewer than {@code rows} come and orders them
     * itself.
     */
    @Transactional
    public List<String> ofDocumentUpTo(UUID scopeId, UUID documentId, int rows) {
        return entities.createQuery("SELECT t.token FROM TagAttachment t WHERE t.scopeId = :scope"
                + " AND t.documentId = :owner", String.class)
            .setParameter(SCOPE, scopeId).setParameter(OWNER, documentId).setMaxResults(rows).getResultList();
    }

    /**
     * At most {@code rows} of the tokens attached to the section
     * {@code sectionId} of the scope {@code scopeId}, as
     * {@link #ofDocumentUpTo} reads those of a document.
     */
    @Transactional
    public List<String> ofSectionUpTo(UUID scopeId, UUID sectionId, int rows) {
        return entities.createQuery("SELECT t.token FROM TagAttachment t WHERE t.scopeId = :scope"
                + " AND t.sectionId = :owner", String.class)
            .setParameter(SCOPE, scopeId).setParameter(OWNER, sectionId).setMaxResults(rows).getResultList();
    }

    /**
     * At most {@code rows} attachments of the sections {@code sectionIds} of
     * the scope {@code scopeId}, their tokens by section, the statement bound
     * to the scope and cut at {@code rows}, in no order; one section without
     * any is absent: for the export, which takes them only where fewer than
     * {@code rows} come.
     */
    @Transactional
    public Map<UUID, List<String>> ofSectionsUpTo(UUID scopeId, Collection<UUID> sectionIds, int rows) {
        Map<UUID, List<String>> tokens = new HashMap<>();
        if (sectionIds.isEmpty()) {
            return tokens;
        }
        collect(entities.createQuery("SELECT t.sectionId, t.token FROM TagAttachment t WHERE t.scopeId = :scope"
                + " AND t.sectionId IN :owners", Object[].class)
            .setParameter(SCOPE, scopeId).setParameter(OWNERS, sectionIds).setMaxResults(rows), tokens);
        return tokens;
    }

    /** The attachment of {@code token} to the document {@code documentId}, where it stands. */
    @Transactional
    public Optional<TagAttachment> onDocument(UUID documentId, String token) {
        return entities.createQuery("SELECT t FROM TagAttachment t WHERE t.documentId = :owner AND t.token = :token",
                TagAttachment.class)
            .setParameter(OWNER, documentId).setParameter(TOKEN, token).getResultStream().findFirst();
    }

    /** The attachment of {@code token} to the section {@code sectionId}, where it stands. */
    @Transactional
    public Optional<TagAttachment> onSection(UUID sectionId, String token) {
        return entities.createQuery("SELECT t FROM TagAttachment t WHERE t.sectionId = :owner AND t.token = :token",
                TagAttachment.class)
            .setParameter(OWNER, sectionId).setParameter(TOKEN, token).getResultStream().findFirst();
    }

    /** Stores a new attachment. */
    @Transactional
    public void insert(TagAttachment attachment) {
        entities.persist(attachment);
        entities.flush();
    }

    /** Deletes an attachment this transaction read. */
    @Transactional
    public void delete(TagAttachment attachment) {
        if (!entities.contains(attachment)) {
            throw new IllegalStateException("an attachment is deleted only while the transaction that read it "
                + "holds it");
        }
        entities.remove(attachment);
        entities.flush();
    }

    private Map<UUID, List<String>> byOwner(String statement, Collection<UUID> owners) {
        Map<UUID, List<String>> tokens = new HashMap<>();
        if (owners.isEmpty()) {
            return tokens;
        }
        collect(entities.createQuery(statement, Object[].class).setParameter(OWNERS, owners), tokens);
        return tokens;
    }

    private Map<UUID, List<String>> byOwner(String statement, UUID scopeId, Collection<UUID> owners) {
        Map<UUID, List<String>> tokens = new HashMap<>();
        if (owners.isEmpty()) {
            return tokens;
        }
        collect(entities.createQuery(statement, Object[].class).setParameter(SCOPE, scopeId)
            .setParameter(OWNERS, owners), tokens);
        return tokens;
    }

    private static void collect(TypedQuery<Object[]> query, Map<UUID, List<String>> tokens) {
        query.getResultList().forEach(row -> tokens.computeIfAbsent((UUID) row[0], owner -> new ArrayList<>())
            .add((String) row[1]));
    }
}
