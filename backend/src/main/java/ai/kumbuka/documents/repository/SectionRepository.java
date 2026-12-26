/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.repository;

import ai.kumbuka.documents.domain.Document;
import ai.kumbuka.documents.domain.DocumentPath;
import ai.kumbuka.documents.domain.ListedSection;
import ai.kumbuka.documents.domain.OutlineTotals;
import ai.kumbuka.documents.domain.PageRequest;
import ai.kumbuka.documents.domain.Section;
import ai.kumbuka.documents.domain.SectionLine;
import ai.kumbuka.documents.tenancy.TenantBound;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.persistence.TypedQuery;
import jakarta.transaction.Transactional;

import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * The sections in the store. The access API lives here and nowhere else
 * (C17.1), bound to the tenant and in a transaction on every public method
 * (C19.3). The runtime role holds SELECT, INSERT, UPDATE and DELETE on the
 * table (V3): a section is laid down, read, changed, placed and removed. A
 * section is changed or removed under the lock of its row, read again under
 * it (C11.1), and only by a call that holds the lock of its document first,
 * so that two calls on one document always take their locks in one order.
 * The outline is read without the bodies: its sums by one aggregate
 * ({@link #totals(UUID)}), its rows with the size the store counts
 * ({@link #lines}). A query of the target {@code section} reads a page of the
 * sections its folder and its filter select ({@link #page}), without the
 * bodies too, and, where it asks, counts them ({@link #count}); a query of the
 * target {@code document} reads the sums of the documents of its page by the
 * rule of the outline, one aggregate for the page
 * ({@link #totals(UUID, Collection)}). An expansion of a query reads the
 * sections at the other end of its edges by their paths ({@link #at}), in
 * the form of a page of sections and without the bodies too.
 */
@ApplicationScoped
@TenantBound
public class SectionRepository {

    private static final String DOCUMENT = "document";
    private static final String AFTER = "after";
    private static final String SCOPE = "scope";
    private static final String FOLDER = "folder";
    private static final String LIVE = "live";

    /**
     * The sections of a query and their documents: each section with its
     * document, joined by the identity and the scope of the document.
     */
    private static final String JOINED = " FROM Section s JOIN Document d ON d.id = s.documentId"
        + " AND d.scopeId = s.scopeId WHERE ";

    /** The columns of a section as a query of sections lists it, its size counted by the store and no body. */
    private static final String LISTED = "SELECT s.id, d.folder, d.slug, d.title, d.purpose, d.existence, s.slug,"
        + " s.title, s.ordinal, octet_length(s.body), s.languageEffective, s.availability, s.validFrom, s.validUntil,"
        + " s.guarded, s.existence, s.version, s.createdAt, s.updatedAt, s.creator, s.contributor, s.conflictToken";

    private final EntityManager entities;

    public SectionRepository(EntityManager entities) {
        this.entities = entities;
    }

    /** The section {@code slug} of the document {@code documentId}. */
    @Transactional
    public Optional<Section> find(UUID documentId, String slug) {
        return bySlug(documentId, slug).getResultStream().findFirst();
    }

    /**
     * At most {@code limit} sections of the document {@code documentId} of
     * the scope {@code scopeId} after the ordinal {@code after}, with their
     * bodies, in the order of the outline: one page of the sections of a unit
     * of an export, read in the transaction that holds the shared lock of
     * their document. The sections are detached from the persistence context
     * once read, so that the pages of a long document do not gather in it.
     */
    @Transactional
    public List<Section> pageOfDocument(UUID scopeId, UUID documentId, long after, int limit) {
        List<Section> page = entities.createQuery("SELECT s FROM Section s WHERE s.scopeId = :scope"
                + " AND s.documentId = :document AND s.ordinal > :after ORDER BY s.ordinal", Section.class)
            .setParameter(SCOPE, scopeId).setParameter(DOCUMENT, documentId).setParameter(AFTER, after)
            .setMaxResults(limit).getResultList();
        page.forEach(entities::detach);
        return page;
    }

    /** The section {@code id}. */
    @Transactional
    public Optional<Section> find(UUID id) {
        return entities.createQuery("SELECT s FROM Section s WHERE s.id = :id", Section.class)
            .setParameter("id", id).getResultStream().findFirst();
    }

    /**
     * The section {@code slug} of the document {@code documentId}, its row
     * locked for the transaction ({@code PESSIMISTIC_WRITE}) and read again
     * under the lock (C11.1). A row another transaction removes while this one
     * waits for its lock is not found.
     */
    @Transactional
    public Optional<Section> lock(UUID documentId, String slug) {
        return bySlug(documentId, slug).setLockMode(LockModeType.PESSIMISTIC_WRITE).getResultStream().findFirst()
            .map(this::underLock);
    }

    /**
     * Every section of the document {@code documentId} in the order of the
     * outline, each row locked for the transaction and read again under the
     * lock (C11.1), for a call that places them anew.
     */
    @Transactional
    public List<Section> lockOutline(UUID documentId) {
        return entities.createQuery("SELECT s FROM Section s WHERE s.documentId = :document ORDER BY s.ordinal",
                Section.class)
            .setParameter(DOCUMENT, documentId).setLockMode(LockModeType.PESSIMISTIC_WRITE).getResultList()
            .stream().map(this::underLock).toList();
    }

    /** The highest ordinal of the document {@code documentId}; 0 where it has no section. */
    @Transactional
    public long lastOrdinal(UUID documentId) {
        Long last = entities.createQuery("SELECT max(s.ordinal) FROM Section s WHERE s.documentId = :document",
                Long.class)
            .setParameter(DOCUMENT, documentId).getSingleResult();
        return last == null ? 0 : last;
    }

    /**
     * The sums over every section of the document {@code documentId}: how
     * many there are and the sum of the sizes of their bodies in bytes of
     * UTF-8, one aggregate of the store; no body is loaded.
     */
    @Transactional
    public OutlineTotals totals(UUID documentId) {
        Object[] sums = entities.createQuery("SELECT count(s), sum(octet_length(s.body)) FROM Section s"
                + " WHERE s.documentId = :document", Object[].class)
            .setParameter(DOCUMENT, documentId).getSingleResult();
        long size = sums[1] == null ? 0 : ((Number) sums[1]).longValue();
        return new OutlineTotals(((Number) sums[0]).longValue(), size);
    }

    /**
     * The sums over every section of each of the documents
     * {@code documentIds} of the scope {@code scopeId}, by document, by the
     * rule of {@link #totals(UUID)} -- how many sections there are and the
     * sum of the sizes of their bodies in bytes of UTF-8, counted by the store
     * --, one aggregate for all of them, grouped by document; no body is
     * loaded. The statement binds the section and its document to the scope
     * and joins them by the identity and the scope of the document; the
     * tenant is bound by the ORM and the tenant policy. A document without a
     * section is absent from the answer; without a document, nothing is read.
     */
    @Transactional
    public Map<UUID, OutlineTotals> totals(UUID scopeId, Collection<UUID> documentIds) {
        Map<UUID, OutlineTotals> totals = new HashMap<>();
        if (documentIds.isEmpty()) {
            return totals;
        }
        entities.createQuery("SELECT d.id, count(s), sum(octet_length(s.body))" + JOINED
                + "s.scopeId = :scope AND d.scopeId = :scope AND d.id IN :documents GROUP BY d.id", Object[].class)
            .setParameter(SCOPE, scopeId).setParameter("documents", documentIds).getResultList()
            .forEach(row -> totals.put((UUID) row[0], new OutlineTotals(((Number) row[1]).longValue(),
                row[2] == null ? 0 : ((Number) row[2]).longValue())));
        return totals;
    }

    /**
     * At most {@code limit} rows of the outline of the document
     * {@code documentId} after the ordinal {@code after}, in the order of the
     * outline, each with the size of its body as the store counts it in bytes
     * of UTF-8, its stored availability and the end of its validity window,
     * and its identity, which its tags are read by; no body is loaded.
     */
    @Transactional
    public List<SectionLine> lines(UUID documentId, long after, int limit) {
        return entities.createQuery("SELECT s.id, s.slug, s.title, s.ordinal, octet_length(s.body), s.availability,"
                + " s.validUntil, s.version FROM Section s WHERE s.documentId = :document AND s.ordinal > :after"
                + " ORDER BY s.ordinal", Object[].class)
            .setParameter(DOCUMENT, documentId).setParameter(AFTER, after).setMaxResults(limit).getResultList()
            .stream().map(row -> new SectionLine((UUID) row[0], (String) row[1], (String) row[2],
                ((Number) row[3]).longValue(), ((Number) row[4]).longValue(), (String) row[5],
                Optional.ofNullable((Instant) row[6]), ((Number) row[7]).longValue())).toList();
    }

    /**
     * At most {@code request.size() + 1} sections of the documents of
     * {@code folder} of the scope {@code scopeId} -- of every folder of the
     * scope where {@code folder} is empty, the folder {@code *} -- that
     * {@code filter} takes, after the cursor, in the order asked for, cut by
     * keyset in the store ({@link KeysetClause#ofSections}, C9.3), each with
     * the folder, the slug, the title, the purpose and the existence of its
     * document and the size of its body as the store counts it in bytes of
     * UTF-8; no body is loaded. Where the filter names neither the existence
     * of a section nor that of its document, the statement itself leaves out
     * every section that is not live and every section of a document in the
     * trash, so that the pages, their cursors and their order run over the
     * live sections of live documents alone; where it names one, the filter
     * alone decides (the concept of the documents, section 6). The filter is
     * part of the statement, never a filtering after the read; the statement
     * binds the section and its document to the scope, and joins them by the
     * identity and the scope of the document, and the tenant is bound by the
     * ORM and the tenant policy, the relations of the tags and of the machine
     * fields in the filter included.
     */
    @Transactional
    public List<ListedSection> page(UUID scopeId, Optional<String> folder, PageRequest request, FilterClause filter) {
        KeysetClause keyset = KeysetClause.ofSections(request, folder.isEmpty());
        TypedQuery<Object[]> query = entities.createQuery(LISTED + JOINED + selected(folder, filter)
                + keyset.where(FilterClause.DOCUMENT) + keyset.order(FilterClause.DOCUMENT), Object[].class)
            .setMaxResults(keyset.fetch());
        bindSelected(query, scopeId, folder, filter);
        keyset.bind(query);
        return listed(query);
    }

    /**
     * The sections of the scope {@code scopeId} that stand at {@code paths},
     * each path naming a section, whatever their existence and that of their
     * documents, in the form of {@link #page}: the objects an expansion of a
     * query shows at the other end of its edges (REA-0001 S8). No body is
     * loaded. One statement that binds the section and its document to the
     * scope and joins them by the identity and the scope of the document,
     * narrowed by the slugs of the sections and compared by the path as a
     * whole, {@code <folder>/<document>/<section>}, bound as parameters; the
     * tenant is bound by the ORM and the tenant policy. A path at which no
     * section stands has none; without a path, nothing is read.
     */
    @Transactional
    public List<ListedSection> at(UUID scopeId, Collection<DocumentPath> paths) {
        if (paths.isEmpty()) {
            return List.of();
        }
        return listed(entities.createQuery(LISTED + JOINED + "s.scopeId = :scope AND d.scopeId = :scope"
                + " AND s.slug IN :slugs AND concat(d.folder, '/', d.slug, '/', s.slug) IN :paths", Object[].class)
            .setParameter(SCOPE, scopeId)
            .setParameter("slugs", paths.stream().map(path -> path.section().orElseThrow()).collect(Collectors.toSet()))
            .setParameter("paths", paths.stream().map(DocumentPath::text).collect(Collectors.toSet())));
    }

    private static List<ListedSection> listed(TypedQuery<Object[]> query) {
        return query.getResultList().stream().map(row -> new ListedSection((UUID) row[0], (String) row[1],
            (String) row[2], (String) row[3], (String) row[4], (String) row[5], (String) row[6], (String) row[7],
            ((Number) row[8]).longValue(), ((Number) row[9]).longValue(), (String) row[10], (String) row[11],
            Optional.ofNullable((Instant) row[12]), Optional.ofNullable((Instant) row[13]), (Boolean) row[14],
            (String) row[15], ((Number) row[16]).longValue(), (Instant) row[17], (Instant) row[18],
            Optional.ofNullable((String) row[19]), Optional.ofNullable((String) row[20]), (Instant) row[21])).toList();
    }

    /**
     * How many sections {@link #page} selects over all its pages: those of the
     * documents of the folder, or of every folder, of the scope
     * {@code scopeId} that {@code filter} takes, counted in the store under the
     * same condition without the cursor, one statement.
     */
    @Transactional
    public long count(UUID scopeId, Optional<String> folder, FilterClause filter) {
        TypedQuery<Long> query = entities.createQuery("SELECT COUNT(s)" + JOINED + selected(folder, filter),
            Long.class);
        bindSelected(query, scopeId, folder, filter);
        return query.getSingleResult();
    }

    /**
     * The condition of a listing of sections: the section and its document in
     * the scope, the folder of the document where one is named, the live
     * sections of live documents unless the filter names an existence, and the
     * filter.
     */
    private static String selected(Optional<String> folder, FilterClause filter) {
        return "s.scopeId = :scope AND d.scopeId = :scope" + (folder.isPresent() ? " AND d.folder = :folder" : "")
            + (filter.namesExistence() ? "" : " AND s.existence = :live AND d.existence = :live") + filter.where();
    }

    private static void bindSelected(TypedQuery<?> query, UUID scopeId, Optional<String> folder, FilterClause filter) {
        query.setParameter(SCOPE, scopeId);
        folder.ifPresent(named -> query.setParameter(FOLDER, named));
        if (!filter.namesExistence()) {
            query.setParameter(LIVE, Document.LIVE);
        }
        filter.bind(query);
    }

    /**
     * The bodies of the sections of the document {@code documentId} from the
     * ordinal {@code first} to {@code last}, by their ordinals.
     */
    @Transactional
    public Map<Long, String> bodies(UUID documentId, long first, long last) {
        Map<Long, String> bodies = new HashMap<>();
        entities.createQuery("SELECT s.ordinal, s.body FROM Section s WHERE s.documentId = :document"
                + " AND s.ordinal BETWEEN :first AND :last", Object[].class)
            .setParameter(DOCUMENT, documentId).setParameter("first", first).setParameter("last", last)
            .getResultList().forEach(row -> bodies.put(((Number) row[0]).longValue(), (String) row[1]));
        return bodies;
    }

    /** How many sections of the document {@code documentId} stand after the ordinal {@code after}. */
    @Transactional
    public long countAfter(UUID documentId, long after) {
        return entities.createQuery("SELECT count(s) FROM Section s WHERE s.documentId = :document"
                + " AND s.ordinal > :after", Long.class)
            .setParameter(DOCUMENT, documentId).setParameter(AFTER, after).getSingleResult();
    }

    /** Stores a new section. */
    @Transactional
    public Section insert(Section section) {
        entities.persist(section);
        entities.flush();
        return section;
    }

    /** Writes the changes of sections this transaction holds. */
    @Transactional
    public void save(Section section) {
        if (!entities.contains(section)) {
            throw new IllegalStateException("a section is saved only while the transaction that changed it holds it");
        }
        entities.flush();
    }

    /**
     * Deletes a section this transaction holds, at once: in the community
     * edition a removed section is gone (REA-0001 S12). The database takes its
     * tag attachments, edges and attachment references with it by the
     * cascades of V3 and V4.
     */
    @Transactional
    public void delete(Section section) {
        if (!entities.contains(section)) {
            throw new IllegalStateException("a section is deleted only while the transaction that locked it holds it");
        }
        entities.remove(section);
        entities.flush();
    }

    private TypedQuery<Section> bySlug(UUID documentId, String slug) {
        return entities.createQuery("SELECT s FROM Section s WHERE s.documentId = :document AND s.slug = :slug",
                Section.class)
            .setParameter(DOCUMENT, documentId).setParameter("slug", slug);
    }

    private Section underLock(Section section) {
        entities.refresh(section);
        return section;
    }
}
