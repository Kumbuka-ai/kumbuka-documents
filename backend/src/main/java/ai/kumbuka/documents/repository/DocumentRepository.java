/*
 * Copyright (c) 2026-2027 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.repository;

import ai.kumbuka.documents.domain.Document;
import ai.kumbuka.documents.domain.DocumentPath;
import ai.kumbuka.documents.domain.Occupancy;
import ai.kumbuka.documents.domain.PageRequest;
import ai.kumbuka.documents.tenancy.TenantBound;
import ai.kumbuka.documents.tenancy.TenantContext;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.persistence.TypedQuery;
import jakarta.transaction.Transactional;

import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * The documents in the store, and what stands at their addresses. The access
 * API lives here and nowhere else (C17.1), bound to the tenant and in a
 * transaction on every public method (C19.3). The runtime role holds SELECT,
 * INSERT, UPDATE and DELETE on the table (V1, V2, V5): a document is laid
 * down, read, listed, changed, moved into the trash and back, and deleted by
 * the emptying of the trash alone ({@link #delete}), which takes its
 * sections, tag attachments, edges and attachment references with it by the
 * cascades of V3 and V4, and which the policy document_scope_visible_delete
 * of V5 binds to the scopes the bound subject sees. The
 * redirects a move leaves are read here ({@link #redirects}) and written
 * nowhere in this step. An address is laid down under a lock of its own
 * ({@link #lockAddress}); a document is changed under the lock of its row
 * ({@link #lock}), read again under it (C11.1); the outline and the full
 * document read it under a shared lock ({@link #share}). A query reads a page
 * of the documents its folder and its filter select ({@link #page}) and, where
 * it asks, counts them ({@link #count}). The catalogue of a
 * scope reads a page of its live documents ({@link #catalogue}) and counts
 * those that follow it ({@link #following}). An expansion of a query reads
 * the documents at the other end of its edges by their paths ({@link #at}).
 */
@ApplicationScoped
@TenantBound
public class DocumentRepository {

    private static final String SCOPE = "scope";
    private static final String FOLDER = "folder";
    private static final String SLUGS = "slugs";
    private static final String TENANT = "tenant";

    /** The condition that leaves a document in the trash out of a statement on documents named {@code d}. */
    private static final String LIVE_ONLY = " AND d.existence = :live";

    private final EntityManager entities;
    private final TenantContext tenants;

    public DocumentRepository(EntityManager entities, TenantContext tenants) {
        this.entities = entities;
        this.tenants = tenants;
    }

    /**
     * Takes the lock of one address, held until the transaction ends, and
     * waits while another transaction holds it: a transaction-bound advisory
     * lock of PostgreSQL over the scope, the folder and the slug, the parts
     * of {@code uq_document_address} (the scope's identity names its tenant).
     * No row lock can serialise two creates on a free address, since neither
     * finds a row; under this lock the second looks for the occupant only once
     * the first has committed, and finds it.
     */
    @Transactional
    public void lockAddress(UUID scopeId, String folder, String slug) {
        entities.createNativeQuery("SELECT 1 FROM (SELECT pg_advisory_xact_lock(hashtextextended("
                + "CAST(:lock AS text), 0))) AS held")
            .setParameter("lock", LockText.of("address", scopeId.toString(), folder, slug))
            .getSingleResult();
    }

    /** The document at {@code folder}/{@code slug} of the scope {@code scopeId}. */
    @Transactional
    public Optional<Document> find(UUID scopeId, String folder, String slug) {
        return byAddress(scopeId, folder, slug).getResultStream().findFirst();
    }

    /**
     * The document at {@code folder}/{@code slug} of the scope {@code scopeId},
     * its row locked for the transaction ({@code PESSIMISTIC_WRITE}) and read
     * again under the lock: where the transaction already holds the document,
     * the refresh replaces what it read before the lock with the row as it
     * stands (C11.1).
     */
    @Transactional
    public Optional<Document> lock(UUID scopeId, String folder, String slug) {
        return byAddress(scopeId, folder, slug).setLockMode(LockModeType.PESSIMISTIC_WRITE).getResultStream()
            .findFirst().map(this::underLock);
    }

    /**
     * The document at {@code folder}/{@code slug} of the scope {@code scopeId},
     * its row under a shared lock for the transaction
     * ({@code PESSIMISTIC_READ}) and read again under it (C11.1): a call that
     * locks the row to change it waits until this transaction ends, and other
     * readers do not.
     */
    @Transactional
    public Optional<Document> share(UUID scopeId, String folder, String slug) {
        return byAddress(scopeId, folder, slug).setLockMode(LockModeType.PESSIMISTIC_READ).getResultStream()
            .findFirst().map(this::underLock);
    }

    /**
     * The document {@code id} of the scope {@code scopeId}, live or in the
     * trash, its row under a shared lock for the transaction
     * ({@code PESSIMISTIC_READ}) and read again under it (C11.1), as
     * {@link #share} reads it by its address: a unit of an export reads the
     * document, its sections, its tags and its machine fields under it, so
     * that a call that changes them waits until the unit is read.
     */
    @Transactional
    public Optional<Document> shareById(UUID scopeId, UUID id) {
        return entities.createQuery("SELECT d FROM Document d WHERE d.scopeId = :scope AND d.id = :id",
                Document.class)
            .setParameter(SCOPE, scopeId).setParameter("id", id).setLockMode(LockModeType.PESSIMISTIC_READ)
            .getResultStream().findFirst().map(this::underLock);
    }

    /** Writes the changes of a document this transaction holds. */
    @Transactional
    public void save(Document document) {
        if (!entities.contains(document)) {
            throw new IllegalStateException("a document is saved only while the transaction that changed it holds it");
        }
        entities.flush();
    }

    /**
     * Writes the raise of a document this transaction holds under its lock
     * (REA-0002 S4): first its changes as {@link #save} writes them -- the
     * version, the time, the token and {@code contributor} --, then its
     * schema version by an UPDATE of that column alone, scoped to the scope
     * and the identity of the document, which the column grant of V10 carries
     * and the trigger {@code document_schema_version_held} of V10 holds: every
     * value of the document and of its sections must then be one of a field of
     * that version. The mapping of the column is not updatable, so that no
     * other change of a document ever writes it.
     *
     * @throws IllegalStateException where the statement updates other than one row
     */
    @Transactional
    public void raise(Document document) {
        save(document);
        UUID version = document.schemaVersionId()
            .orElseThrow(() -> new IllegalStateException("a raised document carries a schema version"));
        int updated = entities.createQuery("UPDATE Document d SET d.schemaVersionId = :version "
                + "WHERE d.scopeId = :scope AND d.id = :id")
            .setParameter("version", version).setParameter(SCOPE, document.scopeId())
            .setParameter("id", document.id()).executeUpdate();
        if (updated != 1) {
            throw new IllegalStateException("the raise of a document updated " + updated + " rows");
        }
    }

    /**
     * Deletes a document this transaction has locked: the emptying of the
     * trash, the one call that deletes a document (REA-0001 S12). The database
     * takes its sections, its tag attachments, its edges and its attachment
     * references with it by the cascades of V3 and V4; a redirect references
     * no document and stays.
     */
    @Transactional
    public void delete(Document document) {
        if (!entities.contains(document)) {
            throw new IllegalStateException("a document is deleted only while the transaction that locked it holds it");
        }
        entities.remove(document);
        entities.flush();
    }

    /**
     * At most {@code request.size() + 1} documents of {@code folder} of the
     * scope {@code scopeId} -- of every folder of the scope where
     * {@code folder} is empty, the folder {@code *} -- that {@code filter}
     * takes, after the cursor, in the order asked for, cut by keyset in the
     * store (ADR-0049 C11, C9.3). Where the filter does not name
     * {@code existence}, a document in the trash is left out by the statement
     * itself, so that the pages, their cursors and their order run over the
     * live documents alone (the sections concept, section 13, "The trash");
     * where it names it, the filter alone decides (the concept of the
     * documents, section 6). The filter is part of the statement, never a
     * filtering after the read; the statement binds the scope, and the tenant
     * is bound by the ORM and the tenant policy, the relation of the tags in
     * a lambda of the filter included.
     */
    @Transactional
    public List<Document> page(UUID scopeId, Optional<String> folder, PageRequest request, FilterClause filter) {
        KeysetClause keyset = KeysetClause.of(request, folder.isEmpty());
        TypedQuery<Document> query = entities.createQuery("SELECT d FROM Document d WHERE " + selected(folder, filter)
                + keyset.where(FilterClause.DOCUMENT) + keyset.order(FilterClause.DOCUMENT), Document.class)
            .setMaxResults(keyset.fetch());
        bindSelected(query, scopeId, folder, filter);
        keyset.bind(query);
        return query.getResultList();
    }

    /**
     * How many documents {@link #page} selects over all its pages: those of
     * the folder, or of every folder, of the scope {@code scopeId} that
     * {@code filter} takes, counted in the store under the same condition
     * without the cursor, one statement.
     */
    @Transactional
    public long count(UUID scopeId, Optional<String> folder, FilterClause filter) {
        TypedQuery<Long> query = entities.createQuery("SELECT COUNT(d) FROM Document d WHERE "
            + selected(folder, filter), Long.class);
        bindSelected(query, scopeId, folder, filter);
        return query.getSingleResult();
    }

    /**
     * The condition of a listing: the scope, the folder where one is named,
     * the live documents unless the filter names {@code existence}, and the
     * filter.
     */
    private static String selected(Optional<String> folder, FilterClause filter) {
        return "d.scopeId = :scope" + (folder.isPresent() ? " AND d.folder = :folder" : "")
            + (filter.namesExistence() ? "" : LIVE_ONLY) + filter.where();
    }

    private static void bindSelected(TypedQuery<?> query, UUID scopeId, Optional<String> folder, FilterClause filter) {
        query.setParameter(SCOPE, scopeId);
        folder.ifPresent(named -> query.setParameter(FOLDER, named));
        if (!filter.namesExistence()) {
            query.setParameter("live", Document.LIVE);
        }
        filter.bind(query);
    }

    /**
     * At most {@code clause.fetch()} live documents of the scope
     * {@code scopeId} after the cursor, of every folder of it, by folder and
     * slug ascending, cut by keyset in the store (ADR-0049 C11, C9.3): a page
     * of the catalogue of the scope ({@code digest}, REA-0001 S8). The
     * statement binds the scope; the tenant is bound by the ORM and the tenant
     * policy. A document in the trash is left out by the
     * statement itself, as in {@link #page}.
     */
    @Transactional
    public List<Document> catalogue(UUID scopeId, KeysetClause.Catalogue clause) {
        TypedQuery<Document> query = entities.createQuery("SELECT d FROM Document d WHERE d.scopeId = :scope"
                + LIVE_ONLY + clause.where("d") + clause.order("d"), Document.class)
            .setParameter(SCOPE, scopeId).setParameter("live", Document.LIVE)
            .setMaxResults(clause.fetch());
        clause.bind(query);
        return query.getResultList();
    }

    /**
     * How many live documents of the scope {@code scopeId} follow the cursor
     * of {@code clause}: the rest of the catalogue after a page, counted in the store under the condition the
     * page is read with ({@link #catalogue}), one statement.
     */
    @Transactional
    public long following(UUID scopeId, KeysetClause.Catalogue clause) {
        TypedQuery<Long> query = entities.createQuery("SELECT COUNT(d) FROM Document d WHERE d.scopeId = :scope"
                + LIVE_ONLY + clause.where("d"), Long.class)
            .setParameter(SCOPE, scopeId).setParameter("live", Document.LIVE);
        clause.bind(query);
        return query.getSingleResult();
    }

    /**
     * The documents of the scope {@code scopeId} that stand at
     * {@code paths}, live or in the trash, each path naming a document: the
     * objects an expansion of a query shows at the other end of its edges
     * (REA-0001 S8). One statement, bound to the scope, narrowed by the slugs
     * and compared by the path as a whole, {@code <folder>/<slug>}, bound as
     * parameters; the tenant is bound by the ORM and the tenant policy. A path
     * at which no document stands has none; without a path, nothing is read.
     */
    @Transactional
    public List<Document> at(UUID scopeId, Collection<DocumentPath> paths) {
        if (paths.isEmpty()) {
            return List.of();
        }
        return entities.createQuery("SELECT d FROM Document d WHERE d.scopeId = :scope AND d.slug IN :slugs"
                + " AND concat(d.folder, '/', d.slug) IN :paths", Document.class)
            .setParameter(SCOPE, scopeId).setParameter(SLUGS, paths.stream().map(DocumentPath::slug)
                .collect(Collectors.toSet()))
            .setParameter("paths", paths.stream().map(DocumentPath::text).collect(Collectors.toSet()))
            .getResultList();
    }

    /** The document {@code id} of the scope {@code scopeId}. */
    @Transactional
    public Optional<Document> find(UUID scopeId, UUID id) {
        return entities.createQuery("SELECT d FROM Document d WHERE d.scopeId = :scope AND d.id = :id",
                Document.class)
            .setParameter(SCOPE, scopeId).setParameter("id", id).getResultStream().findFirst();
    }

    /** Stores a new document. */
    @Transactional
    public Document insert(Document document) {
        entities.persist(document);
        entities.flush();
        return document;
    }

    /**
     * What stands at each of {@code paths} of the scope {@code scopeId} (the
     * rule of resolution, {@code domain.Moved}): a live document or a live
     * section of one, a document in the trash or a live section of one, or
     * the document of a section address without a live section of that slug;
     * a path at which no document stands, live or in the trash, has no entry.
     * At most two statements whatever the number of paths, each bound to the
     * scope and, by a parameter, to the tenant the ORM binds, beside the
     * tenant policy, none where {@code paths} is empty: the documents at the
     * pairs of folder and slug the paths name, and, only where a section path
     * names a document that stands, the live sections at the pairs of that
     * document and the slug of the section. Each compares the pairs as a
     * whole in the database, so that it reads no row a path does not name,
     * and binds them as two array parameters, so that the number of its
     * parameters is the same for every number of paths.
     */
    @Transactional
    public Map<DocumentPath, Occupancy> occupancy(UUID scopeId, Collection<DocumentPath> paths) {
        if (paths.isEmpty()) {
            return Map.of();
        }
        Set<DocumentPath> named = new LinkedHashSet<>();
        paths.forEach(path -> named.add(path.document()));
        Map<DocumentPath, UUID> ids = new HashMap<>();
        Map<UUID, Occupancy> states = new HashMap<>();
        List<?> documentRows = entities.createNativeQuery("SELECT d.id, d.folder, d.slug, d.existence FROM document d"
                + " JOIN unnest(CAST(:folders AS text[]), CAST(:slugs AS text[])) AS p(folder, slug)"
                + " ON d.folder = p.folder AND d.slug = p.slug WHERE d.tenant_id = :tenant AND d.scope_id = :scope"
                + " AND d.existence IN ('" + Document.LIVE + "', '" + Document.TRASHED + "')")
            .setParameter(TENANT, tenants.current()).setParameter(SCOPE, scopeId)
            .setParameter("folders", named.stream().map(DocumentPath::folder).toArray(String[]::new))
            .setParameter(SLUGS, named.stream().map(DocumentPath::slug).toArray(String[]::new)).getResultList();
        documentRows.stream().map(Object[].class::cast).forEach(row -> {
            ids.put(new DocumentPath((String) row[1], (String) row[2], Optional.empty()), (UUID) row[0]);
            states.put((UUID) row[0], Document.TRASHED.equals(row[3]) ? Occupancy.TRASHED : Occupancy.LIVE);
        });
        Set<List<Object>> pairs = new LinkedHashSet<>();
        for (DocumentPath path : paths) {
            UUID document = ids.get(path.document());
            if (document != null && path.section().isPresent()) {
                pairs.add(List.of(document, path.section().get()));
            }
        }
        Set<String> live = new HashSet<>();
        if (!pairs.isEmpty()) {
            List<?> sectionRows = entities.createNativeQuery("SELECT s.document_id, s.slug FROM section s"
                    + " JOIN unnest(CAST(:documents AS uuid[]), CAST(:slugs AS text[])) AS p(document_id, slug)"
                    + " ON s.document_id = p.document_id AND s.slug = p.slug WHERE s.tenant_id = :tenant"
                    + " AND s.scope_id = :scope AND s.existence = '" + Document.LIVE + "'")
                .setParameter(TENANT, tenants.current()).setParameter(SCOPE, scopeId)
                .setParameter("documents", pairs.stream().map(pair -> (UUID) pair.get(0)).toArray(UUID[]::new))
                .setParameter(SLUGS, pairs.stream().map(pair -> (String) pair.get(1)).toArray(String[]::new))
                .getResultList();
            sectionRows.stream().map(Object[].class::cast).forEach(row -> live.add(row[0] + "/" + row[1]));
        }
        Map<DocumentPath, Occupancy> held = new HashMap<>();
        for (DocumentPath path : paths) {
            UUID document = ids.get(path.document());
            if (document == null) {
                continue;
            }
            held.put(path, path.section().isEmpty() || live.contains(document + "/" + path.section().get())
                ? states.get(document) : Occupancy.DOCUMENT_ONLY);
        }
        return held;
    }

    /**
     * The current address of every one of {@code formers} that is the former
     * address of a redirect of the scope {@code scopeId}, both within the scope
     * (V4). One statement, bound to the scope and, by a parameter, to the
     * tenant the ORM binds, beside the tenant policy -- the columns of
     * {@code uq_redirect_former_address} (tenant, scope, former address),
     * which can serve it --, so that a redirect of another scope or tenant is
     * never read; the former addresses are one array parameter, so that the
     * number of its parameters is the same for every number of addresses.
     * Nothing here writes a redirect.
     */
    @Transactional
    public Map<String, String> redirects(UUID scopeId, Collection<String> formers) {
        if (formers.isEmpty()) {
            return Map.of();
        }
        Map<String, String> found = new HashMap<>();
        List<?> rows = entities.createNativeQuery("SELECT r.former_address, r.current_address FROM redirect r"
                + " WHERE r.tenant_id = :tenant AND r.scope_id = :scope"
                + " AND r.former_address = ANY(CAST(:formers AS text[]))")
            .setParameter(TENANT, tenants.current()).setParameter(SCOPE, scopeId)
            .setParameter("formers", Set.copyOf(formers).toArray(String[]::new)).getResultList();
        rows.stream().map(Object[].class::cast).forEach(row -> found.put((String) row[0], (String) row[1]));
        return found;
    }

    private TypedQuery<Document> byAddress(UUID scopeId, String folder, String slug) {
        return entities.createQuery("SELECT d FROM Document d WHERE d.scopeId = :scope AND d.folder = :folder"
                + " AND d.slug = :slug", Document.class)
            .setParameter(SCOPE, scopeId).setParameter(FOLDER, folder).setParameter("slug", slug);
    }

    private Document underLock(Document document) {
        entities.refresh(document);
        return document;
    }
}
