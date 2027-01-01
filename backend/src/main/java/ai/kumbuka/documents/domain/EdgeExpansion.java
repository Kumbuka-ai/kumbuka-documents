/*
 * Copyright (c) 2026-2027 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import ai.kumbuka.documents.repository.DocumentRepository;
import ai.kumbuka.documents.repository.EdgeCondition;
import ai.kumbuka.documents.repository.EdgeRepository;
import ai.kumbuka.documents.repository.MachineFieldRepository;
import ai.kumbuka.documents.repository.SectionRepository;
import ai.kumbuka.documents.repository.TagAttachmentRepository;

import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * The expansion of a query ({@code expand}, REA-0001 S8, A4; the concept of
 * the documents, section 6): from each object of a page, the edges of every
 * relation asked for, to its depth, each edge with the object at its other
 * end, within {@link Expand#BUDGET} edges per call. It holds no state but the
 * repositories, and reads nothing for a call without {@code expand}.
 *
 * <p><strong>The walk.</strong> Level by level, and on each level
 * {@code outgoing} before {@code incoming} ({@link Relation}); within a
 * relation, the objects in the order they stand in the answer, and the edges
 * of an object in {@link EdgeLine#ORDER}. The edges of an object are those of
 * {@code include=refs}, read by the same rule, equal edges one line, each in
 * the state {@link EdgeIndex#computed} computes for it, the computation of
 * {@code include=refs}. An object shown on one level, not the last of its
 * relation, is an object of the next level of that relation and carries that
 * relation alone under {@code expanded}.
 *
 * <p><strong>The members of an object.</strong> An object at the other end of
 * an edge carries the members the selection of its relation chooses for its
 * kind ({@link Expand.Reach#documents}, {@link Expand.Reach#sections}), on
 * every level of the relation: the standard selection of its kind without the
 * option {@code select}, every member of its kind with {@code *}, and with a
 * list the members of its kind the list names, none where it names none, so
 * that {@code fields} is empty and {@code omitted} names every member of its
 * kind. {@code address}, {@code conflict_token}, {@code next},
 * {@code expanded} and the edge itself do not depend on the selection.
 *
 * <p><strong>The filter of a relation.</strong> Where a relation carries the
 * option {@code filter} ({@link Expand.Reach#filter}), an edge of it is shown
 * on every level of the relation where the object it would show as
 * {@code object} meets the filter of its kind -- of an outgoing edge the live
 * object at its target, or at its current address where it is
 * {@code moved}; of an incoming edge its live source --, in the scope of the
 * call. The filter is a condition of the statements that count and read the
 * edges ({@link EdgeCondition}), so an edge it does not let through is
 * neither counted, nor read, nor spent from the budget, nor counted in
 * {@code remaining}; an edge without such an object -- outgoing
 * {@code trashed}, {@code unresolved}, {@code cross-service-unchecked} -- is
 * not shown under a filter. Nothing is filtered after a read. An edge whose
 * object meets the filter and stands in the answer already stands as without
 * the filter, with its state and without {@code object}. The filter applies
 * to no other relation and not to the page.
 *
 * <p><strong>Each object once per relation.</strong> An object that stands on
 * the page, or that an earlier edge of the same relation showed, is not shown
 * again: its edge stands with its state and without {@code object}. So every
 * cycle ends, a ring in the stock on a field with {@code acyclic} as well --
 * two writes at the same moment can close one the check of neither sees
 * ({@link FieldReferences}) --, which the answer shows so: the edge that
 * closes it stands without {@code object}. The expansion is the one read of
 * an answer that follows edges over more than one level; {@link EdgeIndex}
 * reads one, and the cycle check of a write follows the edges of a field in
 * one statement of its own ({@code EdgeRepository.reaching}). An outgoing edge {@code resolved} or {@code moved} without
 * {@code object}, like an incoming edge without {@code object}, names an
 * object the answer holds already. The two relations are not held against
 * each other. An object that a statement of the call finds and a later one no
 * longer does keeps that rule true: an outgoing edge to a target found in the
 * trash reads {@code trashed}, to one found nowhere {@code unresolved}, and an
 * incoming edge whose source is gone or in the trash is no longer an incoming
 * edge and is left out, spent from the budget and counted neither under
 * {@code edges} nor under {@code remaining}; no call fails on it. Under a
 * filter, the same holds for an object that met the filter in the statement
 * that read its edge and is gone at the read of the objects: its outgoing edge
 * reads {@code trashed} or {@code unresolved} without an object.
 *
 * <p><strong>The budget.</strong> Spent in the order of the walk. The edges of
 * the objects of a level are counted in the store, grouped by object, and only
 * as many read as the budget still admits; every edge of a shown object that
 * carries {@code expanded} beyond the budget is counted in its
 * {@code remaining}. The objects of the page do not count. The answer is the
 * same for the same stock.
 *
 * <p><strong>The statements.</strong> A level of a relation without objects
 * reads nothing. Every other reads, at most, for its documents and for its
 * sections apart: the count of their edges and, where the budget admits any,
 * the edges, both under the filter of the relation where it carries one, in
 * the same two statements; the statements of {@link EdgeIndex#computed} for
 * its edges; the
 * documents and the sections at their other ends, by their paths; and, each
 * only where the selection of the relation chooses it for that kind, the
 * members that need a read of their own -- the tags of the documents and of
 * the sections, the states of their summaries, and the sums of the sections
 * of the documents. So the number of statements is bounded by the
 * relations, their levels and their selections alone; a filter adds none, and
 * the number of its predicates does not count. None per object or per edge,
 * and no body.
 */
final class EdgeExpansion {

    private final EdgeRepository edges;
    private final DocumentRepository documents;
    private final SectionRepository sections;
    private final TagAttachmentRepository tags;
    private final MachineFieldRepository machineFields;
    private final EdgeIndex index;

    EdgeExpansion(EdgeRepository edges, DocumentRepository documents, SectionRepository sections,
                  TagAttachmentRepository tags, MachineFieldRepository machineFields, EdgeIndex index) {
        this.edges = edges;
        this.documents = documents;
        this.sections = sections;
        this.tags = tags;
        this.machineFields = machineFields;
        this.index = index;
    }

    /**
     * An object of the page, by its path and its identity.
     *
     * @param path where it stands; a section where the path names one
     * @param id   its identity
     */
    record Node(DocumentPath path, UUID id) {
    }

    /**
     * What the expansion {@code reaches} finds from each of {@code page}, by
     * the path of the object; empty without a relation.
     *
     * @param scope   the slug of the scope
     * @param scopeId its technical identity
     * @param prefix  the address of the scope, {@code <scheme>://<scope>/}, which the address of each of its
     *                objects begins with
     * @param page    the objects of the page, in their order
     * @param reaches the relations, in the order of {@link Relation}, each with its depth, its selection and its
     *                filter
     * @param now     the time of the call, at which a section shows its availability
     */
    Map<DocumentPath, Expanded> expand(String scope, UUID scopeId, String prefix, List<Node> page,
                                      List<Expand.Reach> reaches, Instant now) {
        if (reaches.isEmpty() || page.isEmpty()) {
            return Map.of();
        }
        Walk walk = new Walk(scope, scopeId, prefix, now);
        Map<Relation, List<Holder>> level = new LinkedHashMap<>();
        Map<DocumentPath, List<Holder>> roots = new LinkedHashMap<>();
        int deepest = 0;
        for (Expand.Reach reach : reaches) {
            List<Holder> holders = new ArrayList<>();
            Set<DocumentPath> shown = new HashSet<>();
            for (Node node : page) {
                Holder holder = new Holder(node.path(), node.id(), reach.relation());
                holders.add(holder);
                shown.add(node.path());
                roots.computeIfAbsent(node.path(), any -> new ArrayList<>()).add(holder);
            }
            level.put(reach.relation(), holders);
            walk.shown.put(reach.relation(), shown);
            deepest = Math.max(deepest, reach.levels());
        }
        for (int depth = 1; depth <= deepest; depth++) {
            for (Expand.Reach reach : reaches) {
                if (depth <= reach.levels()) {
                    List<Holder> holders = level.getOrDefault(reach.relation(), List.of());
                    level.put(reach.relation(), walk.stage(reach, holders, depth < reach.levels()));
                }
            }
        }
        Map<DocumentPath, Expanded> found = new HashMap<>();
        roots.forEach((path, holders) -> found.put(path, new Expanded(holders.stream().map(Holder::branch)
            .toList())));
        return found;
    }

    /** The state of one call's expansion: the objects shown per relation and the budget left. */
    private final class Walk {

        private final String scope;
        private final UUID scopeId;
        private final String prefix;
        private final Instant now;
        private final Map<Relation, Set<DocumentPath>> shown = new EnumMap<>(Relation.class);
        private int budget = Expand.BUDGET;

        private Walk(String scope, UUID scopeId, String prefix, Instant now) {
            this.scope = scope;
            this.scopeId = scopeId;
            this.prefix = prefix;
            this.now = now;
        }

        /**
         * One level of the relation of {@code reach} from {@code holders}:
         * their edges that the filter of the relation lets through, within the
         * budget, each with its object where one is shown, in the members the
         * selection of the relation chooses for its kind; answers the objects
         * of the next level, which are none where {@code further} is false.
         */
        private List<Holder> stage(Expand.Reach reach, List<Holder> holders, boolean further) {
            if (holders.isEmpty()) {
                return List.of();
            }
            Relation relation = reach.relation();
            EdgeCondition condition = reach.filter().map(filter -> EdgeCondition.of(prefix, filter.documents(),
                filter.sections(), now)).orElse(EdgeCondition.none());
            Map<String, Long> counted = new HashMap<>();
            counted.putAll(count(relation, holders, true, condition));
            counted.putAll(count(relation, holders, false, condition));
            Optional<Holder> cut = Optional.empty();
            for (Holder holder : holders) {
                holder.counted = counted.getOrDefault(key(relation, holder), 0L);
                holder.planned = (int) Math.min(holder.counted, budget);
                budget -= holder.planned;
                if (holder.planned > 0 && holder.planned < holder.counted) {
                    cut = Optional.of(holder);
                }
            }
            Map<String, List<EdgeLine>> read = new HashMap<>();
            read(relation, holders, true, cut, condition, read);
            read(relation, holders, false, cut, condition, read);
            List<EdgeLine> lines = new ArrayList<>();
            for (Holder holder : holders) {
                List<EdgeLine> own = new ArrayList<>(read.getOrDefault(key(relation, holder), List.of()));
                own.sort(EdgeLine.ORDER);
                holder.lines = own.subList(0, Math.min(own.size(), holder.planned));
                holder.taken = holder.lines.size();
                lines.addAll(holder.lines);
            }
            List<EdgeLine> states = index.computed(scopeId, lines);
            Set<DocumentPath> wanted = new HashSet<>();
            int at = 0;
            for (Holder holder : holders) {
                List<EdgeLine> computed = states.subList(at, at + holder.lines.size());
                at += holder.lines.size();
                holder.lines = computed;
                computed.forEach(line -> other(relation, line).filter(path -> !shownIn(relation).contains(path))
                    .ifPresent(wanted::add));
            }
            Shown objects = objectsAt(wanted, reach);
            List<Holder> next = new ArrayList<>();
            for (Holder holder : holders) {
                for (EdgeLine line : holder.lines) {
                    link(relation, holder, line, objects, further, next);
                }
            }
            return next;
        }

        /**
         * The counts of the lines of the documents of {@code holders} where
         * {@code documents}, else of the sections, that {@code condition}, the
         * filter of the relation, passes.
         */
        private Map<String, Long> count(Relation relation, List<Holder> holders, boolean documents,
                                        EdgeCondition condition) {
            List<Holder> kind = holders.stream().filter(holder -> holder.document() == documents).toList();
            if (relation == Relation.OUTGOING) {
                return edges.countOut(scopeId, documents, kind.stream().map(Holder::id).toList(), condition);
            }
            return edges.countIn(scopeId, documents, kind.stream().map(this::address).toList(), condition);
        }

        /**
         * Reads the lines the budget admits for the documents of
         * {@code holders} where {@code documents}, else for the sections, of
         * those {@code condition}, the filter of the relation, passes, into
         * {@code read} by the key of their object; nothing where it admits none.
         */
        private void read(Relation relation, List<Holder> holders, boolean documents, Optional<Holder> cut,
                          EdgeCondition condition, Map<String, List<EdgeLine>> read) {
            List<Holder> kind = holders.stream().filter(holder -> holder.document() == documents && holder.planned > 0)
                .toList();
            int limit = kind.stream().mapToInt(holder -> holder.planned).sum();
            if (limit == 0) {
                return;
            }
            Optional<Holder> cutHere = cut.filter(kind::contains);
            List<OwnedEdge> owned = relation == Relation.OUTGOING
                ? edges.readOut(scopeId, documents, kind.stream().map(Holder::id).toList(), cutHere.map(Holder::id),
                    limit, condition)
                : edges.readIn(scopeId, documents, kind.stream().map(this::address).toList(),
                    cutHere.map(this::address), limit, condition);
            owned.forEach(edge -> read.computeIfAbsent(edge.owner(), any -> new ArrayList<>()).add(edge.line()));
        }

        /**
         * Lays down {@code line} under {@code holder}, with the object at its
         * other end where it is shown here, and adds that object to the next
         * level where {@code further}.
         */
        private void link(Relation relation, Holder holder, EdgeLine line, Shown objects, boolean further,
                          List<Holder> next) {
            Optional<DocumentPath> other = other(relation, line);
            if (other.isEmpty() || shownIn(relation).contains(other.get())) {
                holder.links.add(new Pending(line, Optional.empty(), Optional.empty()));
                return;
            }
            Optional<Shown.Found> found = objects.at(other.get());
            if (found.isPresent() && found.get().hit().isPresent()) {
                shownIn(relation).add(other.get());
                Optional<Holder> child = further ? Optional.of(new Holder(other.get(), found.get().id(), relation))
                    : Optional.empty();
                child.ifPresent(next::add);
                holder.links.add(new Pending(line, found.get().hit(), child));
            } else if (relation == Relation.OUTGOING) {
                boolean trashed = found.isPresent();
                holder.links.add(new Pending(trashed ? line.in(Edge.TRASHED, line.current())
                    : line.in(Edge.UNRESOLVED, Optional.empty()), Optional.empty(), Optional.empty()));
            }
        }

        /**
         * The object at the other end of {@code line} in {@code relation},
         * where the edge has one to show: the target of an outgoing edge
         * {@code resolved}, or its current address where it is {@code moved};
         * the source of an incoming edge.
         */
        private Optional<DocumentPath> other(Relation relation, EdgeLine line) {
            if (relation == Relation.INCOMING) {
                return Optional.of(line.source());
            }
            if (Edge.RESOLVED.equals(line.state())) {
                return Optional.of(DocumentPath.of(line.target()));
            }
            return Edge.MOVED.equals(line.state()) ? line.current() : Optional.empty();
        }

        /**
         * The objects at {@code paths} as a query shows them with the
         * selection {@code reach} formed for their kind, at the time of the
         * call: the documents and the sections, and the members of that
         * selection that need a read of their own -- the tags, the states of
         * the summaries and the sums of the sections of the documents --, each
         * one statement for all of them and none where the selection of the
         * kind does not choose it ({@link Choice.Chosen#has}).
         */
        private Shown objectsAt(Set<DocumentPath> paths, Expand.Reach reach) {
            Map<DocumentPath, Shown.Found> found = new HashMap<>();
            List<Document> placed = documents.at(scopeId, paths.stream().filter(path -> path.section().isEmpty())
                .toList());
            List<Document> live = placed.stream().filter(document -> Document.LIVE.equals(document.existence()))
                .toList();
            placed.stream().filter(document -> !live.contains(document)).forEach(document -> held(found,
                new DocumentPath(document.folder(), document.slug(), Optional.empty()),
                new Shown.Found(document.id(), Optional.empty())));
            Choice.Chosen documentChoice = reach.documents();
            List<UUID> documentIds = live.stream().map(Document::id).toList();
            Map<UUID, List<String>> documentTags = documentChoice.has(DocumentMember.TAGS)
                ? tags.ofDocuments(scopeId, documentIds) : Map.of();
            Optional<Map<UUID, Long>> documentSummaries = documentChoice.has(DocumentMember.DERIVED_SUMMARY_STATE)
                ? Optional.of(machineFields.summariesOfDocuments(scopeId, documentIds)) : Optional.empty();
            Optional<Map<UUID, OutlineTotals>> sums = documentChoice.has(DocumentMember.TOTALS)
                ? Optional.of(sections.totals(scopeId, documentIds)) : Optional.empty();
            for (Document document : live) {
                held(found, new DocumentPath(document.folder(), document.slug(), Optional.empty()),
                    new Shown.Found(document.id(), Optional.of(DocumentService.hit(scope, document, documentTags,
                        documentSummaries, sums, documentChoice))));
            }
            List<ListedSection> rows = sections.at(scopeId, paths.stream().filter(path -> path.section().isPresent())
                .toList());
            List<ListedSection> standing = rows.stream().filter(row -> Document.LIVE.equals(row.existence())
                && Document.LIVE.equals(row.documentExistence())).toList();
            rows.stream().filter(row -> !standing.contains(row) && Document.LIVE.equals(row.existence()))
                .forEach(row -> held(found, path(row), new Shown.Found(row.id(), Optional.empty())));
            Choice.Chosen sectionChoice = reach.sections();
            List<UUID> sectionIds = standing.stream().map(ListedSection::id).toList();
            Map<UUID, List<String>> sectionTags = sectionChoice.has(SectionMember.TAGS)
                ? tags.ofSections(scopeId, sectionIds) : Map.of();
            Optional<Map<UUID, Long>> sectionSummaries = sectionChoice.has(SectionMember.DERIVED_SUMMARY_STATE)
                ? Optional.of(machineFields.summariesOfSections(scopeId, sectionIds)) : Optional.empty();
            for (ListedSection row : standing) {
                held(found, path(row), new Shown.Found(row.id(), Optional.of(SectionHit.of(scope, row,
                    sectionTags.getOrDefault(row.id(), List.of()), sectionSummaries.map(versions -> SummaryState.of(
                        Optional.ofNullable(versions.get(row.id())), row.version())), now, sectionChoice))));
            }
            return new Shown(found);
        }

        /**
         * Lays down {@code object} at {@code path}. A path of the scope holds
         * one object, by the uniqueness of an address; a second one is a
         * defect of the store or of the statement that read it, never shown.
         */
        private void held(Map<DocumentPath, Shown.Found> found, DocumentPath path, Shown.Found object) {
            if (found.putIfAbsent(path, object) != null) {
                throw new IllegalStateException("two objects stand at one path of the scope read");
            }
        }

        /** The objects shown in {@code relation} so far, the objects of the page among them. */
        private Set<DocumentPath> shownIn(Relation relation) {
            return shown.computeIfAbsent(relation, any -> new HashSet<>());
        }

        /** The key of the object of {@code holder} in the lines read: its identity outgoing, its address incoming. */
        private String key(Relation relation, Holder holder) {
            return relation == Relation.OUTGOING ? holder.id().toString() : address(holder);
        }

        private String address(Holder holder) {
            return prefix + holder.path().text();
        }
    }

    private static DocumentPath path(ListedSection row) {
        return new DocumentPath(row.folder(), row.document(), Optional.of(row.slug()));
    }

    /**
     * The objects a level shows, by path: a live one with its hit, one in
     * the trash without.
     *
     * @param found the objects found, by path
     */
    private record Shown(Map<DocumentPath, Found> found) {

        /**
         * An object found at a path.
         *
         * @param id  its identity
         * @param hit the object as a query shows it; empty where it lies in the trash
         */
        private record Found(UUID id, Optional<Hit> hit) {
        }

        private Optional<Found> at(DocumentPath path) {
            return Optional.ofNullable(found.get(path));
        }
    }

    /**
     * An edge laid down, and the object at its other end where it shows one,
     * with the holder of that object's own branch where it carries one.
     */
    private record Pending(EdgeLine line, Optional<Hit> hit, Optional<Holder> child) {

        private Expanded.Link link() {
            return new Expanded.Link(line, hit.map(object -> child.<Hit>map(holder -> object.with(new Expanded(
                List.of(holder.branch())))).orElse(object)));
        }
    }

    /**
     * An object shown in one relation that carries {@code expanded}, and what
     * the walk found from it: its edges the filter of the relation lets
     * through, as counted, planned within the budget and taken.
     */
    private static final class Holder {

        private final DocumentPath path;
        private final UUID id;
        private final Relation relation;
        private final List<Pending> links = new ArrayList<>();
        private List<EdgeLine> lines = List.of();
        private long counted;
        private int planned;
        private long taken;

        private Holder(DocumentPath path, UUID id, Relation relation) {
            this.path = path;
            this.id = id;
            this.relation = relation;
        }

        private DocumentPath path() {
            return path;
        }

        private UUID id() {
            return id;
        }

        private boolean document() {
            return path.section().isEmpty();
        }

        /** Its branch: the edges laid down, and how many of its edges the budget left out. */
        private Expanded.Branch branch() {
            return new Expanded.Branch(relation, links.stream().map(Pending::link).toList(),
                Math.max(0, counted - taken));
        }
    }
}
