/*
 * Copyright (c) 2026-2027 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import ai.kumbuka.documents.repository.DocumentRepository;
import ai.kumbuka.documents.repository.EdgeRepository;
import ai.kumbuka.documents.repository.FolderRepository;
import ai.kumbuka.documents.repository.SchemaRepository;
import jakarta.enterprise.context.ApplicationScoped;
import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * The edges of the declared fields of type {@code ref} (the concept of
 * sections, declarations and edges, section 5): every element of a value of
 * such a field is an edge of origin {@code field} that names the field
 * definition of its field, laid down by the write that lays the value down
 * ({@link #replace}), and checked before anything is written
 * ({@link #checked}). {@link FieldValues} calls it from {@code create},
 * {@code edit}, {@code write} and {@code raise}, within their transactions,
 * after the type check; it checks no permission and is no gate.
 *
 * <p><strong>The check</strong> of each element, in this order, the first
 * breach in the order of the elements deciding the call, refused with the
 * path of that element under {@code offenders} and never its value:
 * <ol>
 *   <li>(a) an address of this service in another scope than the owner's is
 *       {@code REFERENCE_UNRESOLVED}, decided from the address alone: the
 *       other scope is never read, so the answer says nothing about what
 *       stands there or whether the caller sees it;</li>
 *   <li>(b) an address of another service is admitted only where the field
 *       binds no target to this service -- no target folder and no resolution
 *       obligation in the schema version of the owner, neither a pairing nor
 *       {@code acyclic} in the field definition, {@code acyclic} counting
 *       from the version the definition records it for --, else
 *       {@code REFERENCE_UNRESOLVED}; admitted, it is stored
 *       {@code cross-service-unchecked} and never resolved, and (c) to (e) do
 *       not concern it;</li>
 *   <li>(c) where the schema version of the owner names target folders for
 *       the field, the folder of the target must be one of them, compared by
 *       the identity of the folder rows with the selectors they carry at the
 *       read; the folder of the current address where a redirect at the
 *       address leads to an object; else {@code REFERENCE_UNRESOLVED};</li>
 *   <li>(d) an address that names the owner itself, directly or through one
 *       redirect, is {@code RELATION_CYCLE}, at every field of type
 *       {@code ref}, {@code acyclic} or not: a document is not its section,
 *       a section neither its document nor another section of it; for a
 *       document a create lays down, its own new address is the owner;</li>
 *   <li>(e) where the schema version of the owner carries the resolution
 *       obligation for the field, a live object -- a live document, or a live
 *       section of a live document -- must stand at the address, or at the
 *       current address of its redirect, one hop; else
 *       {@code REFERENCE_UNRESOLVED}. Without it, a target where none stands
 *       is admitted;</li>
 *   <li>(f) where {@code acyclic} binds the owner, of an element whose
 *       target is an address of the scope at which an object stands, directly
 *       or at the current address of its redirect, one hop, live or in the
 *       trash: where that object reaches the owner over the forward edges of
 *       the same field in the scope, the element closes a ring and is
 *       {@code RELATION_CYCLE}, which names under {@code addresses} the
 *       complete addresses of the objects of the ring
 *       ({@link DocumentsException#cycle}).</li>
 * </ol>
 * The state an edge is stored in is computed as for an edge of the prose:
 * {@code resolved} where a live object stands at the address now,
 * {@code unresolved} where none does.
 *
 * <p><strong>The cycle check</strong> (f) follows a graph of one field in one
 * scope ({@link EdgeRepository#reaching}): the edges of origin {@code field}
 * of its field definition, forward only -- the inverse is a query, not an
 * edge --, of every source, whatever the schema version it stands under and
 * whether it lies in the trash, since a restore from the trash writes no value
 * and is not checked; edges of the prose, of other fields and of other scopes
 * never belong to it. The edges the call lays down for an owner take the
 * place of the edges of that field that stand on it, for each owner the call
 * writes -- the document and its sections on a raise --, so that a ring
 * between two owners of one call is found. The target of an edge is resolved
 * at the check, not from its stored state: the object that stands at its
 * address now, or at the current address of its redirect, one hop, live or
 * in the trash; an owner stands where the call lays it down, so that for a
 * document a create lays down every edge to its new address reaches it; an
 * edge at whose address nothing stands leads nowhere. A document and its
 * section are two objects, and a ring of two between them is a ring. The
 * ring named runs from the owner, through the target of the element and each
 * object the next edge leads to, up to the last, whose edge leads to the
 * owner, each object once with its address now ({@link #ring}): of the rings
 * with the fewest steps the one a search in breadth meets first, which takes
 * the edges of each object in the order of the paths they lead to. The
 * search marks every object it meets once, so that it ends on every stock,
 * a ring that does not touch the owner included -- two writes on the same
 * field at the same moment can close a ring neither sees, since the check
 * takes no lock and serialises nothing, and the read path then shows it
 * ({@link EdgeExpansion}) --; such a ring refuses no write. {@code raise}
 * checks the values that stand on the document and on its sections against
 * the version it raises to: where that version adds {@code acyclic}, a ring
 * among the values of this one document is refused, and no other value of
 * the stock is read as a starting point. Whether an element closes a ring
 * is decided for every element from the strongly connected components of
 * the graph of its field, computed once per field in time and memory linear
 * in the objects and edges read ({@link Components}): the edge closes a ring
 * exactly where its start and its owner lie in one component. Objects are
 * found by the hash of their path: the work is linear where a lookup costs a
 * constant, and at most a factor logarithmic in the number of objects higher
 * where the hashes of many paths collide. The elements are taken in the order of their positions, (a) to (e) before (f) for each,
 * and the first breach ends the check; the shortest ring and its addresses
 * are searched for that one element alone. The check holds the graph it
 * read, its input, at most one entry per element, and at most one ring.
 *
 * <p><strong>The reads.</strong> The check reads only objects of the scope of
 * the owner, every statement bound to that scope and to the tenant, by the
 * ORM or by a parameter of the bound tenant, and by the tenant policy, never
 * one statement per element, and none where there is no element: what
 * stands at the addresses ({@link DocumentRepository#occupancy}, at most
 * two), the redirects of those where none does
 * ({@link DocumentRepository#redirects}, at most one), what stands at their
 * current addresses (at most two), the folders of the targets by their
 * selectors ({@link FolderRepository#keys}, at most one), and the edges of
 * the search of (f) ({@link EdgeRepository#reaching}, at most one), each
 * only where an element needs it; the target folders of the version are read
 * once ({@link SchemaRepository#targetsOf}), and its number once where a
 * field records the version from which {@code acyclic} holds
 * ({@link SchemaRepository#version}). Which of these run depends on what the
 * elements name, not on how many they are, how many owners the call writes
 * or how long a way of the search is; each binds its sets as array
 * parameters, so that the number of its parameters is the same for every
 * number of elements, targets and redirects.
 */
@ApplicationScoped
public class FieldReferences {

    /** The name of the type whose values are edges. */
    static final String REF = "ref";

    private final SchemaRepository schemas;
    private final DocumentRepository documents;
    private final FolderRepository folders;
    private final EdgeRepository edges;
    private final AddressForm addresses;

    public FieldReferences(SchemaRepository schemas, DocumentRepository documents, FolderRepository folders,
                           EdgeRepository edges, AddressForm addresses) {
        this.schemas = schemas;
        this.documents = documents;
        this.folders = folders;
        this.edges = edges;
        this.addresses = addresses;
    }

    /**
     * The owner of the values a call checks: the slug and the identity of its
     * scope, and its path in the scope, which a document a create lays down
     * holds before it stands.
     *
     * @param scope   the slug of the scope
     * @param scopeId its technical identity
     * @param path    the path of the document or the section in the scope
     */
    public record Owner(String scope, UUID scopeId, DocumentPath path) {

        /** The section {@code slug} of this owner, a document. */
        Owner section(String slug) {
            return new Owner(scope, scopeId, new DocumentPath(path.folder(), path.slug(), Optional.of(slug)));
        }
    }

    /**
     * What a schema version declares of a field of type {@code ref} and its
     * definition fixes, which its elements are checked against.
     *
     * @param paired      whether the definition pairs the field with an inverse
     * @param acyclic     whether {@code acyclic} binds the owner: the definition records the schema version from
     *                    which it holds, and the version the owner is checked against is that one or a later one;
     *                    under an earlier version the field is not acyclic
     * @param obligation  whether the version carries the resolution obligation for the field
     * @param targets     the folder rows the version names as target folders of the field
     * @param intoDefault whether the version names {@code default} as a target folder of the field
     */
    record Rule(boolean paired, boolean acyclic, boolean obligation, Set<UUID> targets, boolean intoDefault) {

        /** Whether the version restricts the targets of the field to folders. */
        boolean restricted() {
            return !targets.isEmpty() || intoDefault;
        }

        /** Whether a target of the field must lie in this service: (b). */
        boolean withinService() {
            return paired || acyclic || obligation || restricted();
        }
    }

    /**
     * One element the check reads: the path a refusal names, the owner that
     * carries it, its field definition, and the address as stored.
     */
    record Element(String path, DocumentPath owner, UUID definition, String address) {
    }

    /**
     * An element the check admitted: its address in parts and the state its
     * edge is stored in.
     */
    record Target(ProseReference reference, String state) {
    }

    /**
     * The rules of the fields of type {@code ref} of the schema version
     * {@code versionId}, by field definition, from its memberships and their
     * definitions, read before; its target folders with one statement, none
     * where the version declares no field of type {@code ref}; and the number
     * of the version with one statement more, only where a definition of a
     * field of type {@code ref} records the version from which
     * {@code acyclic} holds: {@code acyclic} binds where the number of the
     * version is that one or greater ({@link FieldDefinition#acyclicFrom()}).
     */
    Map<UUID, Rule> rules(UUID scopeId, UUID versionId, List<SchemaVersionField> memberships,
                          Map<UUID, FieldDefinition> definitions) {
        List<SchemaVersionField> referencing = memberships.stream()
            .filter(member -> REF.equals(defined(definitions, member).type())).toList();
        if (referencing.isEmpty()) {
            return Map.of();
        }
        Map<UUID, Set<UUID>> targets = new HashMap<>();
        Set<UUID> intoDefault = new HashSet<>();
        for (SchemaTargetFolder target : schemas.targetsOf(scopeId, versionId)) {
            target.folderId().ifPresentOrElse(folder -> targets.computeIfAbsent(target.schemaVersionFieldId(),
                key -> new HashSet<>()).add(folder), () -> intoDefault.add(target.schemaVersionFieldId()));
        }
        boolean versioned = referencing.stream().anyMatch(member -> defined(definitions, member).acyclicFrom()
            .isPresent());
        long number = versioned ? schemas.version(scopeId, versionId).map(SchemaVersion::number)
            .orElseThrow(() -> new IllegalStateException("the schema version an owner carries stands")) : 0L;
        Map<UUID, Rule> rules = new HashMap<>();
        for (SchemaVersionField member : referencing) {
            FieldDefinition definition = defined(definitions, member);
            boolean acyclic = definition.acyclicFrom().filter(from -> number >= from).isPresent();
            rules.put(definition.id(), new Rule(definition.inverse().isPresent(), acyclic,
                member.resolutionObligation(), Set.copyOf(targets.getOrDefault(member.id(), Set.of())),
                intoDefault.contains(member.id())));
        }
        return rules;
    }

    /** The definition of {@code member} among {@code definitions}, which hold it. */
    private static FieldDefinition defined(Map<UUID, FieldDefinition> definitions, SchemaVersionField member) {
        return Objects.requireNonNull(definitions.get(member.fieldDefinitionId()),
            "the field definition a membership names");
    }

    /**
     * The check of {@code elements}, values of fields of type {@code ref} of
     * the owners a call writes in the scope of {@code owner}, the owner the
     * call addresses, against {@code rules}, as the class describes it: the
     * target of each element in the order of {@code elements}, or the
     * refusal of the first breach, (a) to (f) of each element in their order.
     * Reads nothing where there is no element.
     *
     * @throws DocumentsException {@code REFERENCE_UNRESOLVED} or {@code RELATION_CYCLE} naming the path of the
     *                            first element in breach, and for a ring the addresses of its objects
     */
    List<Target> checked(Owner owner, Map<UUID, Rule> rules, List<Element> elements) {
        if (elements.isEmpty()) {
            return List.of();
        }
        String scope = owner.scope();
        UUID scopeId = owner.scopeId();
        List<ProseReference> read = elements.stream().map(element -> addresses.read(element.address())
            .orElseThrow(() -> new IllegalStateException("a value of a field of type ref the type check admitted "
                + "is an address in its form"))).toList();
        Set<DocumentPath> own = new LinkedHashSet<>();
        read.forEach(reference -> reference.within(scope).ifPresent(own::add));
        Map<DocumentPath, Occupancy> held = documents.occupancy(scopeId, own);
        Set<String> candidates = new LinkedHashSet<>();
        own.forEach(path -> candidates.addAll(Moved.candidates(path, Optional.ofNullable(held.get(path)))));
        Map<String, String> redirects = documents.redirects(scopeId, candidates);
        Map<DocumentPath, DocumentPath> moved = new HashMap<>();
        own.forEach(path -> Moved.current(path, Optional.ofNullable(held.get(path)), redirects)
            .ifPresent(current -> moved.put(path, current)));
        Map<DocumentPath, Occupancy> there = documents.occupancy(scopeId, new LinkedHashSet<>(moved.values()));
        Set<String> selectors = new HashSet<>();
        for (int at = 0; at < elements.size(); at++) {
            Rule rule = rule(rules, elements.get(at));
            read.get(at).within(scope).filter(path -> rule.restricted())
                .map(path -> located(path, held, moved, there).folder())
                .filter(folder -> !Folders.DEFAULT.equals(folder)).ifPresent(selectors::add);
        }
        Map<String, UUID> folderIds = new HashMap<>();
        folders.keys(scopeId, selectors).forEach(key -> folderIds.put(key.selector(), key.id()));
        Stood stood = new Stood(held, moved, there, folderIds);
        List<Verdict> verdicts = new ArrayList<>();
        for (int at = 0; at < elements.size(); at++) {
            verdicts.add(target(scope, rule(rules, elements.get(at)), elements.get(at), read.get(at), stood));
        }
        Search search = search(owner, rules, elements, read, verdicts, stood);
        Map<UUID, Components> components = new HashMap<>();
        List<Target> targets = new ArrayList<>();
        for (int at = 0; at < elements.size(); at++) {
            Verdict verdict = verdicts.get(at);
            if (verdict.refusal() != null) {
                throw verdict.refusal();
            }
            DocumentPath start = search.starts().get(at);
            if (start != null) {
                Element element = elements.get(at);
                Map<String, List<String>> out = search.graph().getOrDefault(element.definition(), Map.of());
                Components parts = components.computeIfAbsent(element.definition(), any -> components(out));
                if (parts.together(element.owner().text(), start.text())) {
                    List<String> ring = ringFrom(out, element.owner().text(), start.text())
                        .orElseThrow(() -> new IllegalStateException("a start in the component of its owner "
                            + "leads back to it"));
                    throw DocumentsException.cycle(element.path(), ring.stream().map(path -> search.prefix() + path)
                        .toList());
                }
            }
            targets.add(Objects.requireNonNull(verdict.target(), "an element without a refusal has its target"));
        }
        return targets;
    }

    /**
     * What the check (f) read, with one read for the whole call: the object
     * at the target of each element it concerns, by position; the edges of
     * each field searched by the path of their source, each list in the order
     * of its paths; and the address of the scope.
     */
    private record Search(Map<Integer, DocumentPath> starts, Map<UUID, Map<String, List<String>>> graph,
                          String prefix) {

        static final Search NONE = new Search(Map.of(), Map.of(), "");
    }

    /**
     * What (a) to (e) decide for one element: its target, or the refusal of
     * its breach, exactly one of the two.
     */
    private record Verdict(@Nullable Target target, @Nullable DocumentsException refusal) {
    }

    /**
     * The read of the check (f) of the class: of each element that (a) to (e)
     * admit, of a field {@code acyclic} binds, whose target is a path of the
     * scope at which an object stands, directly or through one redirect, the
     * object its search starts at, and the edges of those fields that lead
     * back to an owner of the call, with the edge of each such element from
     * its owner to that object, whether or not the read answers it, so that
     * the components of the graph hold every edge a ring of an element runs
     * over. One read for the whole call
     * ({@link EdgeRepository#reaching}), whatever the number of elements, and
     * none where no element is of that kind. The owners of the call are the
     * owner it addresses and the owner of every element, whose edges of the
     * fields searched the edges the call lays down replace. No ring is
     * searched here: {@link #checked} decides (f) for every element from the
     * components of the graph of its field, computed once per field in time
     * linear in the nodes and edges read ({@link #components}), and searches
     * the shortest ring ({@link #ringFrom}) of the first element in breach
     * alone; the check holds the graph read, its input, one element per
     * position at most, and one ring at most. Objects are found by the hash
     * of their path: the work is linear where a lookup costs a constant, and
     * at most a factor logarithmic in the number of objects higher where the
     * hashes of many paths collide.
     */
    private Search search(Owner owner, Map<UUID, Rule> rules, List<Element> elements, List<ProseReference> read,
                          List<Verdict> verdicts, Stood stood) {
        Map<Integer, DocumentPath> starts = new HashMap<>();
        Set<UUID> fields = new LinkedHashSet<>();
        Set<String> owners = new LinkedHashSet<>();
        owners.add(owner.path().text());
        int first = -1;
        for (int at = 0; at < elements.size(); at++) {
            Element element = elements.get(at);
            owners.add(element.owner().text());
            Optional<DocumentPath> path = read.get(at).within(owner.scope());
            if (verdicts.get(at).refusal() == null && rule(rules, element).acyclic() && path.isPresent()
                    && stands(path.get(), stood)) {
                starts.put(at, located(path.get(), stood.held(), stood.moved(), stood.there()));
                fields.add(element.definition());
                first = first < 0 ? at : first;
            }
        }
        if (starts.isEmpty()) {
            return Search.NONE;
        }
        List<FieldLink> laid = new ArrayList<>();
        for (int at = 0; at < elements.size(); at++) {
            Element element = elements.get(at);
            Optional<DocumentPath> path = read.get(at).within(owner.scope());
            if (verdicts.get(at).refusal() == null && fields.contains(element.definition()) && path.isPresent()) {
                laid.add(new FieldLink(element.definition(), element.owner().text(), path.get().text()));
            }
        }
        String prefix = prefix(read.get(first));
        Map<UUID, Map<String, List<String>>> graph = new HashMap<>();
        for (FieldLink link : edges.reaching(owner.scopeId(), prefix, fields, owners, laid)) {
            graph.computeIfAbsent(link.field(), any -> new HashMap<>())
                .computeIfAbsent(link.source(), any -> new ArrayList<>()).add(link.target());
        }
        starts.forEach((at, start) -> graph.computeIfAbsent(elements.get(at).definition(), any -> new HashMap<>())
            .computeIfAbsent(elements.get(at).owner().text(), any -> new ArrayList<>()).add(start.text()));
        graph.values().forEach(out -> out.values().forEach(targets -> targets.sort(Comparator.naturalOrder())));
        return new Search(starts, graph, prefix);
    }

    /**
     * The ring of one element, as {@link #ring} searches it: the seam at which
     * {@link #checked} searches, once per call at most, for the first element
     * whose edge closes a ring.
     */
    Optional<List<String>> ringFrom(Map<String, List<String>> out, String goal, String start) {
        return ring(out, goal, start);
    }

    /**
     * The strongly connected components of {@code out}, the edges of one
     * field by the path of their source ({@link Components#of}): the seam at
     * which {@link #checked} computes them, once per field and call.
     */
    Components components(Map<String, List<String>> out) {
        return Components.of(out);
    }

    /**
     * The strongly connected components of the graph of one field: two
     * objects lie in one where each reaches the other. An element, the edge
     * from its owner to its start, closes a ring exactly where the start
     * reaches the owner, so exactly where both lie in one component, since
     * the graph searched holds the edge of every element it concerns. Computed by the algorithm of Tarjan without recursion, with
     * an explicit stack, so that a way of any length takes no frame of the
     * call stack: every object is entered once and every edge followed once,
     * time and memory linear in the objects and the edges. Objects are found
     * by the hash of their path: the work is linear where a lookup costs a
     * constant, and at most a factor logarithmic in the number of objects
     * higher where the hashes of many paths collide.
     */
    static final class Components {

        private final Map<String, Integer> component;
        private final long steps;

        private Components(Map<String, Integer> component, long steps) {
            this.component = component;
            this.steps = steps;
        }

        /** Whether {@code one} and {@code other} lie in one component; an object without an edge lies in none. */
        boolean together(String one, String other) {
            Integer first = component.get(one);
            return first != null && first.equals(component.get(other));
        }

        /**
         * How many objects the walk entered and edges it followed, at most the objects and edges together; the
         * lookups of paths are not counted.
         */
        long steps() {
            return steps;
        }

        /** The components of {@code out}, an object a source or a target of its edges. */
        static Components of(Map<String, List<String>> out) {
            Map<String, Integer> ids = new HashMap<>();
            List<String> names = new ArrayList<>();
            out.forEach((source, targets) -> {
                numbered(ids, names, source);
                targets.forEach(target -> numbered(ids, names, target));
            });
            int[][] next = new int[names.size()][];
            for (int node = 0; node < names.size(); node++) {
                next[node] = out.getOrDefault(names.get(node), List.of()).stream().mapToInt(ids::get).toArray();
            }
            Tarjan walk = new Tarjan(next);
            for (int root = 0; root < next.length; root++) {
                walk.from(root);
            }
            Map<String, Integer> component = new HashMap<>();
            for (int node = 0; node < names.size(); node++) {
                component.put(names.get(node), walk.part[node]);
            }
            return new Components(component, walk.steps);
        }

        /** Gives {@code name} the next number where it has none. */
        private static void numbered(Map<String, Integer> ids, List<String> names, String name) {
            ids.computeIfAbsent(name, any -> {
                names.add(name);
                return names.size() - 1;
            });
        }

        /**
         * The walk of the algorithm of Tarjan over the numbered objects
         * {@code next}, the targets of each by number, with an explicit stack
         * of the objects entered and not yet closed in place of recursion.
         */
        private static final class Tarjan {

            private final int[][] next;
            private final int[] index;
            private final int[] low;
            private final int[] edge;
            private final int[] part;
            private final boolean[] held;
            private final int[] stack;
            private final int[] call;
            private int top;
            private int depth;
            private int counter;
            private int parts;
            private long steps;

            private Tarjan(int[][] next) {
                int size = next.length;
                this.next = next;
                this.index = new int[size];
                this.low = new int[size];
                this.edge = new int[size];
                this.part = new int[size];
                this.held = new boolean[size];
                this.stack = new int[size];
                this.call = new int[size];
                Arrays.fill(index, -1);
            }

            /** Walks from {@code root} where it is not entered yet, every object it reaches entered once. */
            private void from(int root) {
                if (index[root] >= 0) {
                    return;
                }
                enter(root);
                while (depth > 0) {
                    int node = call[depth - 1];
                    if (edge[node] < next[node].length) {
                        follow(node, next[node][edge[node]++]);
                    } else {
                        close(node);
                    }
                }
            }

            /** Follows the edge from {@code node} to {@code target}: enters it, or lowers the link of the node. */
            private void follow(int node, int target) {
                steps++;
                if (index[target] < 0) {
                    enter(target);
                } else if (held[target]) {
                    low[node] = Math.min(low[node], index[target]);
                }
            }

            private void enter(int node) {
                call[depth++] = node;
                index[node] = counter;
                low[node] = counter++;
                stack[top++] = node;
                held[node] = true;
                steps++;
            }

            /** Leaves {@code node}, all its edges followed, and closes its component where it is the root of one. */
            private void close(int node) {
                depth--;
                if (depth > 0) {
                    int parent = call[depth - 1];
                    low[parent] = Math.min(low[parent], low[node]);
                }
                if (low[node] != index[node]) {
                    return;
                }
                int member;
                do {
                    member = stack[--top];
                    held[member] = false;
                    part[member] = parts;
                } while (member != node);
                parts++;
            }
        }
    }

    /**
     * The shortest ring the edge from {@code goal} to {@code start} closes
     * over {@code out}, the edges of one field by the path of their source,
     * each list in the order of its paths: the paths of its objects, the
     * owner {@code goal} first, then {@code start}, then each object the next
     * edge leads to, up to the last, whose edge leads to {@code goal}; each
     * object once. A search in breadth from {@code start}, which marks every
     * object it meets and takes the edges of an object in the order of the
     * paths they lead to, so that of several rings of the fewest steps the
     * one it meets first is the answer, the same for the same stock; the way
     * is laid out in time linear in its length. Objects are found by the hash
     * of their path: the work is linear where a lookup costs a constant, and
     * at most a factor logarithmic in the number of objects higher where the
     * hashes of many paths collide. Empty where no edge leads
     * back to {@code goal}.
     */
    static Optional<List<String>> ring(Map<String, List<String>> out, String goal, String start) {
        Map<String, String> before = new HashMap<>();
        Set<String> met = new HashSet<>(List.of(start));
        ArrayDeque<String> next = new ArrayDeque<>(List.of(start));
        while (!next.isEmpty()) {
            String at = next.poll();
            for (String target : out.getOrDefault(at, List.of())) {
                if (target.equals(goal)) {
                    ArrayDeque<String> way = new ArrayDeque<>();
                    for (String step = at; step != null; step = before.get(step)) {
                        way.addFirst(step);
                    }
                    way.addFirst(goal);
                    return Optional.of(List.copyOf(way));
                }
                if (met.add(target)) {
                    before.put(target, at);
                    next.add(target);
                }
            }
        }
        return Optional.empty();
    }

    /**
     * The address of the scope an address of this service in it begins with,
     * {@code <scheme>://<scope>/}: {@code reference} without the path it
     * names, whose complete address it is in the form the type check admits.
     */
    private static String prefix(ProseReference reference) {
        DocumentPath path = reference.path().orElseThrow(() -> new IllegalStateException("an address of this "
            + "service names a path"));
        return reference.target().substring(0, reference.target().length() - path.text().length());
    }

    /** Whether an object stands at {@code path}, live or in the trash, or at the current address of its redirect. */
    private static boolean stands(DocumentPath path, Stood stood) {
        DocumentPath current = stood.moved().get(path);
        return standing(stood.held().get(path)) || (current != null && standing(stood.there().get(current)));
    }

    /**
     * What the check read of the scope, once for every element: what stands
     * at the addresses, the current address of each redirect found, what
     * stands there, and the identities of the folders by their selectors.
     */
    private record Stood(Map<DocumentPath, Occupancy> held, Map<DocumentPath, DocumentPath> moved,
                         Map<DocumentPath, Occupancy> there, Map<String, UUID> folderIds) {
    }

    /** The target of one element, or the refusal of its breach, by (a) to (e) of the class. */
    private static Verdict target(String scope, Rule rule, Element element, ProseReference reference, Stood stood) {
        Map<DocumentPath, Occupancy> held = stood.held();
        Map<DocumentPath, DocumentPath> moved = stood.moved();
        Map<DocumentPath, Occupancy> there = stood.there();
        if (reference.path().isEmpty()) {
            return rule.withinService() ? refused(unresolved(element))
                : new Verdict(new Target(reference, Edge.CROSS_SERVICE_UNCHECKED), null);
        }
        Optional<DocumentPath> within = reference.within(scope);
        if (within.isEmpty()) {
            return refused(unresolved(element));
        }
        DocumentPath path = within.get();
        DocumentPath located = located(path, held, moved, there);
        if (rule.restricted() && !admitted(rule, located.folder(), stood.folderIds())) {
            return refused(unresolved(element));
        }
        Optional<DocumentPath> current = Optional.ofNullable(moved.get(path));
        if (path.equals(element.owner()) || current.filter(element.owner()::equals).isPresent()) {
            return refused(DocumentsException.offenders(DocumentsException.Reason.RELATION_CYCLE,
                List.of(element.path())));
        }
        Occupancy at = held.get(path);
        boolean live = at == Occupancy.LIVE || (!standing(at) && current.map(there::get).orElse(null)
            == Occupancy.LIVE);
        if (rule.obligation() && !live) {
            return refused(unresolved(element));
        }
        return new Verdict(new Target(reference, at == Occupancy.LIVE ? Edge.RESOLVED : Edge.UNRESOLVED), null);
    }

    private static Verdict refused(DocumentsException refusal) {
        return new Verdict(null, refusal);
    }


    /**
     * Where {@code path} leads: the current address of its redirect where no
     * object stands at it and the redirect leads to one, live or in the
     * trash; else the path itself.
     */
    private static DocumentPath located(DocumentPath path, Map<DocumentPath, Occupancy> held,
                                        Map<DocumentPath, DocumentPath> moved, Map<DocumentPath, Occupancy> there) {
        DocumentPath current = moved.get(path);
        if (standing(held.get(path)) || current == null || !standing(there.get(current))) {
            return path;
        }
        return current;
    }

    /** Whether an object stands where {@code held} was read: a document or a section, live or in the trash. */
    private static boolean standing(@Nullable Occupancy held) {
        return held == Occupancy.LIVE || held == Occupancy.TRASHED;
    }

    /** Whether {@code folder}, by the identity of its row now, is a target folder of {@code rule}. */
    private static boolean admitted(Rule rule, String folder, Map<String, UUID> folderIds) {
        if (Folders.DEFAULT.equals(folder)) {
            return rule.intoDefault();
        }
        UUID id = folderIds.get(folder);
        return id != null && rule.targets().contains(id);
    }

    private static Rule rule(Map<UUID, Rule> rules, Element element) {
        Rule rule = rules.get(element.definition());
        if (rule == null) {
            throw new IllegalStateException("an element of a field of type ref has the rule of its field");
        }
        return rule;
    }

    private static DocumentsException unresolved(Element element) {
        return DocumentsException.offenders(DocumentsException.Reason.REFERENCE_UNRESOLVED, List.of(element.path()));
    }

    /**
     * Replaces the edges of the fields {@code definitions} of {@code document},
     * or of its section {@code section}, by one edge per target of
     * {@code targets}, its field definition named, stored at {@code now}: the
     * edges of each field the write laid down anew or removed, a field
     * removed or written as the empty list keeping none. The edges of the
     * prose and of every other field stay. Nothing is read or written where
     * {@code definitions} is empty.
     */
    void replace(Document document, Optional<Section> section, Collection<UUID> definitions,
                 Map<UUID, List<Target>> targets, Instant now) {
        if (definitions.isEmpty()) {
            return;
        }
        List<Edge> laid = new ArrayList<>();
        for (UUID definition : definitions) {
            for (Target target : targets.getOrDefault(definition, List.of())) {
                laid.add(section.map(owner -> new Edge(owner, definition, target.reference(), target.state(), now))
                    .orElseGet(() -> new Edge(document, definition, target.reference(), target.state(), now)));
            }
        }
        edges.replaceFields(document.scopeId(), section.isPresent() ? Optional.empty() : Optional.of(document.id()),
            section.map(Section::id), definitions, laid);
    }
}
