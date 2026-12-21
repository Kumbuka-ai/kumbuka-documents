/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.repository;

import ai.kumbuka.documents.domain.AttachmentReference;
import ai.kumbuka.documents.domain.Document;
import ai.kumbuka.documents.domain.DocumentPath;
import ai.kumbuka.documents.domain.Edge;
import ai.kumbuka.documents.domain.EdgeLine;
import ai.kumbuka.documents.tenancy.TenantBound;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.persistence.EntityManager;
import jakarta.persistence.TypedQuery;
import jakarta.transaction.Transactional;
import org.hibernate.Session;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * The edges and the attachment references in the store (REA-0001 S7, S8; V4).
 * The access API lives here and nowhere else (C17.1), bound to the tenant and
 * in a transaction on every public method (C19.3). The runtime role holds
 * SELECT, INSERT and DELETE on both tables and no UPDATE (V4): the references
 * of a section are replaced as a set by deleting the old rows and inserting
 * the new ones in one batch ({@link #replace}), and the state of an edge is
 * computed on read, from {@link #standing}.
 *
 * <p>The incoming edges of an object are those of its scope whose target is
 * its address, read through {@code idx_edge_scope_target} (scope, target);
 * those of a document include the ones whose target begins with its address
 * and a slash, its sections, compared as a prefix of characters by
 * {@code substring}, never by {@code LIKE}, in which an underscore of a slug
 * would match any character. That comparison can use only the leading column
 * of the index: a range over {@code target_address} is no prefix of characters
 * under a collation of the database other than C, and the index is not
 * changed in this step.
 */
@ApplicationScoped
@TenantBound
public class EdgeRepository {

    /** How many rows one statement of a batch carries. */
    private static final int BATCH = 500;

    private static final String SECTION = "section";
    private static final String SCOPE = "scope";

    /** The columns of an edge out of a section: the path of the section and the edge. */
    private static final String FROM_SECTION = "SELECT d.folder, d.slug, s.slug, e.targetAddress, e.origin, e.state"
        + " FROM Edge e JOIN Section s ON s.id = e.sectionId JOIN Document d ON d.id = s.documentId";

    /** The columns of an edge out of a document: the path of the document and the edge. */
    private static final String FROM_DOCUMENT = "SELECT d.folder, d.slug, '', e.targetAddress, e.origin, e.state"
        + " FROM Edge e JOIN Document d ON d.id = e.documentId";

    private final EntityManager entities;

    public EdgeRepository(EntityManager entities) {
        this.entities = entities;
    }

    /**
     * Replaces the edges and the attachment references of the section
     * {@code sectionId} by {@code edges} and {@code references}, in the
     * transaction of the write that changed its body: the old rows are deleted,
     * the new ones inserted as one batch of statements, not row by row with a
     * round trip each.
     */
    @Transactional
    public void replace(UUID sectionId, List<Edge> edges, List<AttachmentReference> references) {
        entities.createQuery("DELETE FROM Edge e WHERE e.sectionId = :section")
            .setParameter(SECTION, sectionId).executeUpdate();
        entities.createQuery("DELETE FROM AttachmentReference r WHERE r.sectionId = :section")
            .setParameter(SECTION, sectionId).executeUpdate();
        if (edges.isEmpty() && references.isEmpty()) {
            return;
        }
        Session session = entities.unwrap(Session.class);
        Integer before = session.getJdbcBatchSize();
        session.setJdbcBatchSize(BATCH);
        try {
            edges.forEach(entities::persist);
            references.forEach(entities::persist);
            entities.flush();
        } finally {
            session.setJdbcBatchSize(before);
        }
    }

    /** The edges that go out from the section {@code sectionId}, as the store holds them. */
    @Transactional
    public List<EdgeLine> outOfSection(UUID sectionId) {
        return lines(EdgeLine.OUTGOING, entities.createQuery(FROM_SECTION + " WHERE e.sectionId = :section",
            Object[].class).setParameter(SECTION, sectionId));
    }

    /** The edges that go out from the document {@code documentId} and from every one of its sections. */
    @Transactional
    public List<EdgeLine> outOfDocument(UUID documentId) {
        List<EdgeLine> lines = new ArrayList<>(lines(EdgeLine.OUTGOING, entities.createQuery(FROM_SECTION
            + " WHERE s.documentId = :document", Object[].class).setParameter("document", documentId)));
        lines.addAll(lines(EdgeLine.OUTGOING, entities.createQuery(FROM_DOCUMENT + " WHERE e.documentId = :document",
            Object[].class).setParameter("document", documentId)));
        return lines;
    }

    /**
     * The edges of the scope {@code scopeId} whose target is {@code address},
     * and, where {@code withSections}, whose target begins with
     * {@code address} and a slash: the edges that come in to a document and to
     * its sections, or to a section alone. Edges of another scope never come
     * in, whatever they name (the sections concept, section 5), and neither do
     * the edges whose source -- a document, or a section of one -- lies in the
     * trash: they stay stored and stay among the outgoing edges of their
     * source, and no longer count among the incoming edges of their target
     * (the sections concept, section 13, "The trash").
     */
    @Transactional
    public List<EdgeLine> into(UUID scopeId, String address, boolean withSections) {
        String target = withSections
            ? " WHERE e.scopeId = :scope AND d.existence = :live AND (e.targetAddress = :address"
                + " OR substring(e.targetAddress, 1, :length) = :prefix)"
            : " WHERE e.scopeId = :scope AND d.existence = :live AND e.targetAddress = :address";
        List<EdgeLine> lines = new ArrayList<>();
        for (String from : List.of(FROM_SECTION, FROM_DOCUMENT)) {
            TypedQuery<Object[]> query = entities.createQuery(from + target, Object[].class)
                .setParameter(SCOPE, scopeId).setParameter("live", Document.LIVE).setParameter("address", address);
            if (withSections) {
                String prefix = address + "/";
                query.setParameter("length", prefix.length()).setParameter("prefix", prefix);
            }
            lines.addAll(lines(EdgeLine.INCOMING, query));
        }
        return lines;
    }

    /**
     * Those of {@code paths} at which an object of the scope {@code scopeId}
     * stands now: a live document, or a live section of a live document. Two
     * statements whatever the number of paths, each narrowed by the slugs.
     */
    @Transactional
    public Set<DocumentPath> standing(UUID scopeId, Collection<DocumentPath> paths) {
        if (paths.isEmpty()) {
            return Set.of();
        }
        Set<String> slugs = new HashSet<>();
        paths.forEach(path -> slugs.add(path.slug()));
        Map<DocumentPath, UUID> documents = new HashMap<>();
        entities.createQuery("SELECT d.id, d.folder, d.slug FROM Document d WHERE d.scopeId = :scope"
                + " AND d.slug IN :slugs AND d.existence = :live", Object[].class)
            .setParameter(SCOPE, scopeId).setParameter("slugs", slugs).setParameter("live", Document.LIVE)
            .getResultList().forEach(row -> documents.put(new DocumentPath((String) row[1], (String) row[2],
                Optional.empty()), (UUID) row[0]));
        Set<DocumentPath> standing = new HashSet<>();
        Set<String> sectionSlugs = new HashSet<>();
        Set<UUID> holders = new HashSet<>();
        for (DocumentPath path : paths) {
            UUID document = documents.get(new DocumentPath(path.folder(), path.slug(), Optional.empty()));
            if (document != null && path.section().isEmpty()) {
                standing.add(path);
            } else if (document != null) {
                sectionSlugs.add(path.section().get());
                holders.add(document);
            }
        }
        if (holders.isEmpty()) {
            return standing;
        }
        Set<String> found = new HashSet<>();
        entities.createQuery("SELECT s.documentId, s.slug FROM Section s WHERE s.documentId IN :documents"
                + " AND s.slug IN :slugs AND s.existence = :live", Object[].class)
            .setParameter("documents", holders).setParameter("slugs", sectionSlugs)
            .setParameter("live", Document.LIVE).getResultList()
            .forEach(row -> found.add(row[0] + "/" + row[1]));
        for (DocumentPath path : paths) {
            UUID document = documents.get(new DocumentPath(path.folder(), path.slug(), Optional.empty()));
            if (document != null && path.section().isPresent() && found.contains(document + "/"
                    + path.section().get())) {
                standing.add(path);
            }
        }
        return standing;
    }

    private static List<EdgeLine> lines(String direction, TypedQuery<Object[]> query) {
        return query.getResultList().stream().map(row -> new EdgeLine(direction, new DocumentPath((String) row[0],
            (String) row[1], ((String) row[2]).isEmpty() ? Optional.empty() : Optional.of((String) row[2])),
            (String) row[3], (String) row[4], (String) row[5])).toList();
    }
}
