/*
 * Copyright (c) 2026-2027 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.repository;

import ai.kumbuka.documents.domain.AttachmentObject;
import ai.kumbuka.documents.domain.AttachmentReference;
import ai.kumbuka.documents.domain.Document;
import ai.kumbuka.documents.domain.DocumentPath;
import ai.kumbuka.documents.domain.Edge;
import ai.kumbuka.documents.domain.EdgeLine;
import ai.kumbuka.documents.domain.FieldLink;
import ai.kumbuka.documents.domain.OwnedEdge;
import ai.kumbuka.documents.tenancy.TenantBound;
import ai.kumbuka.documents.tenancy.TenantContext;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.persistence.EntityManager;
import jakarta.persistence.TypedQuery;
import jakarta.transaction.Transactional;
import org.hibernate.Session;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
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
 * of the prose of a section are replaced as a set by deleting the old rows and
 * inserting the new ones in JDBC batches ({@link #replace}), the edges of the
 * fields of a document or a section the same way, field by field
 * ({@link #replaceFields}), the one never deleting a row of the other; and the
 * state of an edge is computed on read, from {@link #standing}.
 *
 * <p>Every read of the edges names, for an edge of a field, the name of its
 * field and the name of its inverse, read from the field definition the edge
 * names, joined by identity and scope ({@code FieldDefinition}); an edge of
 * the prose names none. The inverse is answered on an incoming line alone.
 *
 * <p>The attachment references are read here by the query of the
 * unreferenced objects and by the erasure ({@link #referenced},
 * {@link #naming}), each read
 * bound to one scope by its identity, the tenant bound by the ORM and the
 * tenant policy, through {@code idx_attachment_reference_object} (scope, kind,
 * digest). A reference counts whatever the state of its document: a section of
 * a document in the trash names its objects as a live one does, until an
 * emptying of the trash deletes the section and its references with it.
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
 *
 * <p>An expansion of a query reads the edges of many objects at once, the
 * objects of one level of one relation ({@link #countOut}, {@link #readOut},
 * {@link #countIn}, {@link #readIn}): first how many lines each object has,
 * counted in the store and grouped by object, then no more lines than the
 * budget of the call still admits, cut in the store in the order of the lines
 * ({@link EdgeLine#ORDER}), the order of the bytes, whatever the collation of
 * the database ({@code ucs_basic}, which orders by code point). Each statement
 * binds the edge, its section and its document to the scope read and joins
 * them by identity and scope; the tenant is bound by the ORM and the tenant
 * policy. The incoming edges of a document are those whose target is its
 * address or begins with its address and a slash, as in {@link #into}: the
 * statement takes the address of the document a target names -- the target up
 * to the slash after its slug, or the whole target where none follows -- by
 * {@code substring} and {@code locate}, never by {@code LIKE}, and compares it
 * with the addresses of the objects, bound as parameters. Where the relation
 * carries a filter, both statements carry it as the same condition over the
 * object at the other end of each edge ({@link EdgeCondition}), every
 * subquery of it bound to the scope read as well, so that the count and the
 * cut run over the edges the filter lets through alone; without a filter they
 * carry no condition and read as before.
 *
 * <p>The cycle check of the fields with {@code acyclic} reads the edges of
 * those fields that lead to the owners of a write ({@link #reaching}): one
 * native statement, a recursive search in the database, since JPQL binds a
 * set as one parameter per element and the statement binds its sets as one
 * array each, whatever their size.
 */
@ApplicationScoped
@TenantBound
public class EdgeRepository {

    /** How many rows one statement of a batch carries. */
    private static final int BATCH = 500;

    private static final String SECTION = "section";
    private static final String SCOPE = "scope";

    /** The field definition of an edge of a field, joined by identity and scope; none for an edge of the prose. */
    private static final String DEFINED = " LEFT JOIN FieldDefinition f ON f.id = e.fieldDefinitionId"
        + " AND f.scopeId = e.scopeId";

    /**
     * The columns of an edge out of a section: the path of the section, the
     * edge, and the name of its field and of its inverse.
     */
    private static final String FROM_SECTION = "SELECT d.folder, d.slug, s.slug, e.targetAddress, e.origin, e.state,"
        + " f.name, f.inverse FROM Edge e JOIN Section s ON s.id = e.sectionId JOIN Document d ON d.id = s.documentId"
        + DEFINED;

    /**
     * The columns of an edge out of a document: the path of the document, the
     * edge, and the name of its field and of its inverse.
     */
    private static final String FROM_DOCUMENT = "SELECT d.folder, d.slug, '', e.targetAddress, e.origin, e.state,"
        + " f.name, f.inverse FROM Edge e JOIN Document d ON d.id = e.documentId" + DEFINED;

    /**
     * The edges of an expansion with their source and its document, each in
     * the scope of the edge and joined by identity and scope: the source a
     * section, or a document where the edge has no section.
     */
    private static final String HELD = " FROM Edge e"
        + " LEFT JOIN Section s ON s.id = e.sectionId AND s.scopeId = e.scopeId"
        + " JOIN Document d ON d.id = coalesce(s.documentId, e.documentId) AND d.scopeId = e.scopeId"
        + DEFINED + " WHERE e.scopeId = :scope AND ";

    /** The path of the source of an edge in the scope, {@code <folder>/<document>[/<section>]}. */
    private static final String SOURCE = "concat(d.folder, '/', d.slug, CASE WHEN s.slug IS NULL THEN ''"
        + " ELSE concat('/', s.slug) END)";

    /** The name of the field of an edge, the empty text for an edge of the prose. */
    private static final String FIELD = "coalesce(f.name, '')";

    /**
     * One line of the edges, the key {@code include=refs} merges equal edges
     * by: source, origin, target, field. No part holds a space but the target,
     * which is last but one; the field is a name without one.
     */
    private static final String LINE = "concat(" + SOURCE + ", ' ', e.origin, ' ', e.targetAddress, ' ', " + FIELD
        + ")";

    /** The columns of a line read, after its owner, and how equal edges are merged into one line. */
    private static final String COLUMNS = ", d.folder, d.slug, coalesce(s.slug, ''), e.targetAddress, e.origin,"
        + " min(e.state), f.name, f.inverse";
    private static final String GROUPED = " GROUP BY d.folder, d.slug, s.slug, e.targetAddress, e.origin, f.name,"
        + " f.inverse";

    /** The order of the lines of one object in a relation, {@link EdgeLine#ORDER}, by code point. */
    private static final String IN_BYTES = "collate(" + SOURCE + " as ucs_basic), collate(e.targetAddress as"
        + " ucs_basic), collate(e.origin as ucs_basic), collate(" + FIELD + " as ucs_basic)";

    private static final String SELECT = "SELECT ";
    private static final String CASE = "CASE WHEN ";

    /** Where the scope of a target address ends: the first slash after its scheme. */
    private static final String SCOPE_END = "locate('/', e.targetAddress, locate('://', e.targetAddress) + 3)";

    /** Where the folder of a target address ends. */
    private static final String FOLDER_END = "locate('/', e.targetAddress, " + SCOPE_END + " + 1)";

    /** Where the slug of the document of a target address ends, where a slash follows it. */
    private static final String SLUG_END = "locate('/', e.targetAddress, " + FOLDER_END + " + 1)";

    /**
     * The address of the document the target of an edge names: the target up
     * to the slash after the slug of the document, or the whole target where
     * no slash follows the slug. It equals the address {@code A} of a document
     * exactly where the target is {@code A} or begins with {@code A} and a
     * slash, the rule of {@link #into}, since neither a scope, a folder nor a
     * slug holds a slash. A text of the statement alone, with no parameter,
     * so that it reads the same where the statement groups by it.
     */
    private static final String NAMED = CASE + SCOPE_END + " = 0 OR " + FOLDER_END + " = 0 OR " + SLUG_END
        + " = 0 THEN e.targetAddress ELSE substring(e.targetAddress, 1, " + SLUG_END + " - 1) END";

    private static final String OWNERS = "owners";
    private static final String IN_OWNERS = " IN :" + OWNERS;
    private static final String CUT = "cut";

    /** Whether an object stands at the path {@code %1$s} of the scope, for the search of {@link #reaching}. */
    private static final String STANDS = "(%1$s IN (SELECT o.path FROM owners o) OR EXISTS (SELECT 1 FROM document sd"
        + " WHERE sd.tenant_id = :tenant AND sd.scope_id = :scope AND sd.folder = split_part(%1$s, '/', 1)"
        + " AND sd.slug = split_part(%1$s, '/', 2) AND split_part(%1$s, '/', 4) = ''"
        + " AND sd.existence IN ('live', 'trashed') AND (split_part(%1$s, '/', 3) = '' OR EXISTS (SELECT 1"
        + " FROM section ss WHERE ss.tenant_id = :tenant AND ss.scope_id = :scope AND ss.document_id = sd.id"
        + " AND ss.slug = split_part(%1$s, '/', 3) AND ss.existence = 'live'))))";

    /**
     * The search of {@link #reaching}, backwards from the owners over the
     * edges of the fields, each object once per field ({@code UNION}).
     */
    private static final String REACHING = "WITH RECURSIVE"
        + " owners(path) AS (SELECT DISTINCT o FROM unnest(CAST(:owners AS text[])) AS o),"
        + " stored(field, source, target) AS (SELECT e.field_definition_id, d.folder || '/' || d.slug"
        + " || CASE WHEN s.slug IS NULL THEN '' ELSE '/' || s.slug END, substr(e.target_address, length(:prefix) + 1)"
        + " FROM edge e LEFT JOIN section s ON s.id = e.section_id AND s.scope_id = :scope"
        + " AND s.tenant_id = :tenant JOIN document d ON d.id = coalesce(s.document_id, e.document_id)"
        + " AND d.scope_id = :scope AND d.tenant_id = :tenant WHERE e.tenant_id = :tenant"
        + " AND e.scope_id = :scope AND e.origin = 'field' AND e.field_definition_id = ANY(CAST(:fields AS uuid[]))"
        + " AND starts_with(e.target_address, :prefix)),"
        + " edges(field, source, target) AS (SELECT t.field, t.source, t.target FROM stored t"
        + " WHERE t.source NOT IN (SELECT o.path FROM owners o) UNION ALL SELECT l.field, l.source, l.target"
        + " FROM unnest(CAST(:laidFields AS uuid[]), CAST(:laidSources AS text[]), CAST(:laidTargets AS text[]))"
        + " AS l(field, source, target)),"
        + " named(target, document, section) AS (SELECT DISTINCT e.target, split_part(e.target, '/', 1) || '/'"
        + " || split_part(e.target, '/', 2), split_part(e.target, '/', 3) FROM edges e),"
        + " resolved(target, node) AS (SELECT n.target, CASE WHEN " + STANDS.formatted("n.target") + " THEN n.target"
        + " WHEN r.current_address IS NOT NULL THEN CASE WHEN " + STANDS.formatted("r.current_address")
        + " THEN r.current_address END"
        + " WHEN n.section <> '' AND NOT " + STANDS.formatted("n.document") + " AND rd.current_address IS NOT NULL"
        + " THEN CASE WHEN " + STANDS.formatted("(rd.current_address || '/' || n.section)")
        + " THEN rd.current_address || '/' || n.section END END FROM named n"
        + " LEFT JOIN redirect r ON r.tenant_id = :tenant AND r.scope_id = :scope AND r.former_address = n.target"
        + " LEFT JOIN redirect rd ON rd.tenant_id = :tenant AND rd.scope_id = :scope"
        + " AND rd.former_address = n.document),"
        + " graph(field, source, target) AS (SELECT e.field, e.source, r.node FROM edges e"
        + " JOIN resolved r ON r.target = e.target WHERE r.node IS NOT NULL),"
        + " reach(field, node) AS (SELECT f.field, o.path FROM unnest(CAST(:fields AS uuid[])) AS f(field)"
        + " CROSS JOIN owners o UNION SELECT g.field, g.source FROM graph g"
        + " JOIN reach r ON r.field = g.field AND r.node = g.target)"
        + " SELECT DISTINCT g.field, g.source, g.target FROM graph g"
        + " JOIN reach r ON r.field = g.field AND r.node = g.target";

    private final EntityManager entities;
    private final TenantContext tenants;

    public EdgeRepository(EntityManager entities, TenantContext tenants) {
        this.entities = entities;
        this.tenants = tenants;
    }

    /**
     * Replaces the edges of the prose and the attachment references of the
     * section {@code sectionId} by {@code edges} and {@code references}, in
     * the transaction of the write that changed its body: the old rows are
     * deleted -- of the edges those of origin {@code prose} alone, so that the
     * edges of the fields of the section stay as they stand --, the new ones
     * inserted in JDBC batches of at most {@value #BATCH} rows each, not row
     * by row with a round trip each, and no insert where there are none.
     */
    @Transactional
    public void replace(UUID sectionId, List<Edge> edges, List<AttachmentReference> references) {
        entities.createQuery("DELETE FROM Edge e WHERE e.sectionId = :section AND e.origin = :prose")
            .setParameter(SECTION, sectionId).setParameter("prose", Edge.PROSE).executeUpdate();
        entities.createQuery("DELETE FROM AttachmentReference r WHERE r.sectionId = :section")
            .setParameter(SECTION, sectionId).executeUpdate();
        inserted(edges, references);
    }

    /**
     * Replaces the edges of the fields {@code definitions} of one owner of the
     * scope {@code scopeId} -- the document {@code documentId} or the section
     * {@code sectionId}, exactly one given -- by {@code edges}, in the
     * transaction of the write that changed the values of those fields: one
     * {@code DELETE} takes the edges of those fields of that owner and no
     * other row, bound to the scope, the owner and the field definitions, an
     * edge of the prose having none, whatever the number of fields; the new
     * edges are then inserted in JDBC batches of at most {@value #BATCH} rows
     * each, none where {@code edges} is empty (every field written as
     * {@code null} or as the empty list). Nothing is read or written where
     * {@code definitions} is empty.
     */
    @Transactional
    public void replaceFields(UUID scopeId, Optional<UUID> documentId, Optional<UUID> sectionId,
                              Collection<UUID> definitions, List<Edge> edges) {
        if (documentId.isPresent() == sectionId.isPresent()) {
            throw new IllegalArgumentException("the edges of a field belong to a document or a section");
        }
        if (definitions.isEmpty()) {
            return;
        }
        String owner = documentId.isPresent() ? "e.documentId" : "e.sectionId";
        entities.createQuery("DELETE FROM Edge e WHERE e.scopeId = :scope AND " + owner + " = :owner"
                + " AND e.fieldDefinitionId IN :definitions")
            .setParameter(SCOPE, scopeId).setParameter("owner", documentId.or(() -> sectionId).orElseThrow())
            .setParameter("definitions", Set.copyOf(definitions)).executeUpdate();
        inserted(edges, List.of());
    }

    /**
     * Inserts {@code edges} and {@code references} in JDBC batches of at most
     * {@value #BATCH} rows each; nothing where both are empty.
     */
    private void inserted(List<Edge> edges, List<AttachmentReference> references) {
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

    /**
     * Those of {@code objects} that a section of the scope {@code scopeId}
     * names: one statement whatever their number, bound to the scope, the
     * kinds and the digests of {@code objects}, and none where there are no
     * objects.
     */
    @Transactional
    public Set<AttachmentObject> referenced(UUID scopeId, Collection<AttachmentObject> objects) {
        if (objects.isEmpty()) {
            return Set.of();
        }
        Set<String> kinds = new HashSet<>();
        Set<String> digests = new HashSet<>();
        objects.forEach(object -> {
            kinds.add(object.kind());
            digests.add(object.sha256());
        });
        Set<AttachmentObject> named = new HashSet<>();
        entities.createQuery("SELECT DISTINCT r.kind, r.sha256 FROM AttachmentReference r WHERE r.scopeId = :scope"
                + " AND r.kind IN :kinds AND r.sha256 IN :digests", Object[].class)
            .setParameter(SCOPE, scopeId).setParameter("kinds", kinds).setParameter("digests", digests)
            .getResultList().forEach(row -> named.add(new AttachmentObject((String) row[0], (String) row[1])));
        named.retainAll(new HashSet<>(objects));
        return named;
    }

    /**
     * The paths of the sections of the scope {@code scopeId} that name
     * {@code object}, {@code <folder>/<document>/<section>}, each once, in no
     * order: one statement, the section and its document joined by identity
     * and scope, whatever the state of the document.
     */
    @Transactional
    public List<String> naming(UUID scopeId, AttachmentObject object) {
        return entities.createQuery("SELECT DISTINCT d.folder, d.slug, s.slug FROM AttachmentReference r"
                + " JOIN Section s ON s.id = r.sectionId AND s.scopeId = r.scopeId"
                + " JOIN Document d ON d.id = s.documentId AND d.scopeId = r.scopeId"
                + " WHERE r.scopeId = :scope AND r.kind = :kind AND r.sha256 = :digest", Object[].class)
            .setParameter(SCOPE, scopeId).setParameter("kind", object.kind()).setParameter("digest", object.sha256())
            .getResultList().stream().map(row -> row[0] + "/" + row[1] + "/" + row[2]).toList();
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
     * stands now: a live document, or a live section of a live document. At
     * most two statements whatever the number of paths, each bound to the
     * scope and narrowed by the slugs: none where {@code paths} is empty, the
     * second only where a section path names a document that stands.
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
        entities.createQuery("SELECT s.documentId, s.slug FROM Section s WHERE s.scopeId = :scope"
                + " AND s.documentId IN :documents AND s.slug IN :slugs AND s.existence = :live", Object[].class)
            .setParameter(SCOPE, scopeId).setParameter("documents", holders).setParameter("slugs", sectionSlugs)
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

    /**
     * How many lines go out from each of the objects {@code ids} of the scope
     * {@code scopeId} -- documents where {@code documents}, else sections --,
     * by the rule of {@link #outOfDocument} and {@link #outOfSection}, equal
     * edges one line, of those {@code condition} lets through: one aggregate
     * grouped by object, keyed by the identity as text; an object without an
     * edge is absent. Without an object, nothing is read.
     */
    @Transactional
    public Map<String, Long> countOut(UUID scopeId, boolean documents, Collection<UUID> ids,
                                      EdgeCondition condition) {
        if (ids.isEmpty()) {
            return Map.of();
        }
        String owner = documents ? "d.id" : "s.id";
        EdgeCondition.Part part = condition.outgoing();
        TypedQuery<Object[]> query = entities.createQuery(SELECT + owner + ", count(DISTINCT " + LINE + ")" + HELD
            + owner + IN_OWNERS + part.where() + " GROUP BY " + owner, Object[].class).setParameter(SCOPE, scopeId)
            .setParameter(OWNERS, ids);
        part.bind(query);
        return counted(query);
    }

    /**
     * At most {@code limit} lines that go out from the objects {@code ids} of
     * the scope {@code scopeId} -- documents where {@code documents}, else
     * sections --, equal edges one line, each with the identity of its object
     * as text, of those {@code condition} lets through: every line of every
     * object but {@code cut}, and of {@code cut} the first in
     * {@link EdgeLine#ORDER}, cut in the store. The caller chooses
     * {@code limit} so that it takes every line of the others, counted before
     * by {@link #countOut} under the same condition.
     */
    @Transactional
    public List<OwnedEdge> readOut(UUID scopeId, boolean documents, Collection<UUID> ids, Optional<UUID> cut,
                                   int limit, EdgeCondition condition) {
        String owner = documents ? "d.id" : "s.id";
        EdgeCondition.Part part = condition.outgoing();
        TypedQuery<Object[]> query = entities.createQuery(SELECT + owner + COLUMNS + HELD + owner
                + IN_OWNERS + part.where() + GROUPED + ", " + owner + " ORDER BY " + cut.map(any -> CASE + owner
                + " = :cut THEN 1 ELSE 0 END, ").orElse("") + IN_BYTES, Object[].class)
            .setParameter(SCOPE, scopeId).setParameter(OWNERS, ids).setMaxResults(limit);
        cut.ifPresent(one -> query.setParameter(CUT, one));
        part.bind(query);
        return owned(EdgeLine.OUTGOING, query);
    }

    /**
     * How many lines come in to each of the objects of the scope
     * {@code scopeId} whose complete addresses are {@code addresses} --
     * documents where {@code documents}, else sections --, by the rule of
     * {@link #into}: from the scope alone and from a live source, to a
     * document also through the addresses of its sections; equal edges one
     * line, of those {@code condition} lets through. One aggregate grouped by
     * object, keyed by its address; an object without an edge is absent.
     * Without an object, nothing is read.
     */
    @Transactional
    public Map<String, Long> countIn(UUID scopeId, boolean documents, Collection<String> addresses,
                                     EdgeCondition condition) {
        if (addresses.isEmpty()) {
            return Map.of();
        }
        String owner = documents ? NAMED : "e.targetAddress";
        EdgeCondition.Part part = condition.incoming();
        TypedQuery<Object[]> query = entities.createQuery(SELECT + owner + ", count(DISTINCT " + LINE + ")" + HELD
                + "d.existence = :live AND " + owner + IN_OWNERS + part.where() + " GROUP BY " + owner,
                Object[].class)
            .setParameter(SCOPE, scopeId).setParameter("live", Document.LIVE).setParameter(OWNERS, addresses);
        part.bind(query);
        return counted(query);
    }

    /**
     * At most {@code limit} lines that come in to the objects of the scope
     * {@code scopeId} whose complete addresses are {@code addresses}, by the
     * rule of {@link #countIn}, each with the address of its object, of those
     * {@code condition} lets through: every line of every object but the one
     * at {@code cut}, and of that one the first in {@link EdgeLine#ORDER}, cut
     * in the store.
     */
    @Transactional
    public List<OwnedEdge> readIn(UUID scopeId, boolean documents, Collection<String> addresses,
                                  Optional<String> cut, int limit, EdgeCondition condition) {
        String owner = documents ? NAMED : "e.targetAddress";
        EdgeCondition.Part part = condition.incoming();
        TypedQuery<Object[]> query = entities.createQuery(SELECT + owner + COLUMNS + HELD
                + "d.existence = :live AND " + owner + IN_OWNERS + part.where() + GROUPED + " ORDER BY " + cut.map(any
                -> CASE + owner + " = :cut THEN 1 ELSE 0 END, ").orElse("") + IN_BYTES, Object[].class)
            .setParameter(SCOPE, scopeId).setParameter("live", Document.LIVE).setParameter(OWNERS, addresses)
            .setMaxResults(limit);
        cut.ifPresent(one -> query.setParameter(CUT, one));
        part.bind(query);
        return owned(EdgeLine.INCOMING, query);
    }

    /**
     * The edges of the fields {@code fields} of the scope {@code scopeId} that
     * lead to one of {@code owners}, directly or over further edges of the
     * same field: the graph the cycle check of a field with {@code acyclic}
     * searches (the concept of sections, declarations and edges, section 5).
     * One statement, whatever the number of fields, owners, edges and steps.
     *
     * <p>The graph of a field is its edges of origin {@code field} in the
     * scope, forward only, of every source, whatever the schema version of its
     * document and whether it lies in the trash, with a target in the scope,
     * {@code prefix} its address; the edges of the owners, which the write
     * replaces, give way to {@code laid}, the edges the write lays down. The
     * target of an edge leads to the object that stands at its path now, live
     * or in the trash, an owner counting as standing; else, by the rule of
     * resolution ({@code domain.Moved}), one hop, to the object at the current
     * address of its redirect; else nowhere. The search runs backwards from
     * every owner over the edges that lead to an object found, and marks each
     * object once per field, so that it ends on every stock, a ring that does
     * not lead to an owner included.
     *
     * <p>Every table the statement reads is bound to the scope and, by a
     * parameter, to the tenant the ORM binds, beside the tenant policy; each
     * set is one array parameter, so that the number of parameters is the
     * same for every input. Without a field or an owner, nothing is read.
     *
     * @param scopeId the scope
     * @param prefix  the address of the scope, {@code <scheme>://<scope>/}
     * @param fields  the field definitions searched
     * @param owners  the paths of the owners the write writes
     * @param laid    the edges the write lays down, each with the path its target names in the scope
     * @return the edges of the graph whose target leads to an object that reaches an owner, or to an owner, each
     *         with the path of that object, each once
     */
    @Transactional
    public List<FieldLink> reaching(UUID scopeId, String prefix, Collection<UUID> fields, Collection<String> owners,
                                    List<FieldLink> laid) {
        if (fields.isEmpty() || owners.isEmpty()) {
            return List.of();
        }
        List<?> rows = entities.createNativeQuery(REACHING)
            .setParameter("tenant", tenants.current()).setParameter(SCOPE, scopeId).setParameter("prefix", prefix)
            .setParameter("fields", fields.toArray(UUID[]::new)).setParameter(OWNERS, owners.toArray(String[]::new))
            .setParameter("laidFields", laid.stream().map(FieldLink::field).toArray(UUID[]::new))
            .setParameter("laidSources", laid.stream().map(FieldLink::source).toArray(String[]::new))
            .setParameter("laidTargets", laid.stream().map(FieldLink::target).toArray(String[]::new))
            .getResultList();
        return rows.stream().map(row -> (Object[]) row).map(row -> new FieldLink((UUID) row[0], (String) row[1],
            (String) row[2])).toList();
    }

    private static Map<String, Long> counted(TypedQuery<Object[]> query) {
        Map<String, Long> counted = new LinkedHashMap<>();
        query.getResultList().forEach(row -> counted.put(row[0].toString(), ((Number) row[1]).longValue()));
        return counted;
    }

    private static List<OwnedEdge> owned(String direction, TypedQuery<Object[]> query) {
        return query.getResultList().stream().map(row -> new OwnedEdge(row[0].toString(), line(direction, row, 1)))
            .toList();
    }

    private static List<EdgeLine> lines(String direction, TypedQuery<Object[]> query) {
        return query.getResultList().stream().map(row -> line(direction, row, 0)).toList();
    }

    /**
     * The line of the columns of {@code row} from {@code at} on: folder, slug,
     * section slug or the empty text, target, origin, state, the name of the
     * field and of its inverse, each of the last two null where the edge has
     * none; the inverse kept on an incoming line alone.
     */
    private static EdgeLine line(String direction, Object[] row, int at) {
        String section = (String) row[at + 2];
        Optional<String> inverse = EdgeLine.INCOMING.equals(direction) ? Optional.ofNullable((String) row[at + 7])
            : Optional.empty();
        return new EdgeLine(direction, new DocumentPath((String) row[at], (String) row[at + 1], section.isEmpty()
            ? Optional.empty() : Optional.of(section)), (String) row[at + 3], (String) row[at + 4],
            (String) row[at + 5], Optional.ofNullable((String) row[at + 6]), inverse);
    }
}
