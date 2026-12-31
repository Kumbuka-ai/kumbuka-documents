/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import ai.kumbuka.documents.repository.DocumentRepository;
import ai.kumbuka.documents.repository.EdgeRepository;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

/**
 * The edges and the attachment references of the sections, for the domain
 * service, which decides the permission, the object and the transaction of
 * every call before it reaches here (REA-0001 S7, S8): what a body names is
 * laid down for its section ({@link #derive}), the edges of the fields being
 * laid down by {@link FieldReferences}, and the edges of a document or
 * a section are read a page at a time ({@link #page}), each line in the state
 * its target has now; the expansion of a query computes the states of the
 * edges it reads by the same computation ({@link #computed}). It holds no
 * state but the repositories.
 */
final class EdgeIndex {

    private final EdgeRepository edges;
    private final DocumentRepository documents;

    EdgeIndex(EdgeRepository edges, DocumentRepository documents) {
        this.edges = edges;
        this.documents = documents;
    }

    /**
     * Replaces the edges of the prose and the attachment references of
     * {@code section}, whose body this transaction laid down or changed, by
     * those its body names (REA-0001 S7); the edges of its fields stay. An
     * address of this service in {@code scope}, the section's own, is
     * resolved against what stands now; every other address is stored
     * {@code cross-service-unchecked} and never resolved.
     */
    void derive(String scope, Section section, BodyReferences references, Instant now) {
        Set<DocumentPath> standing = edges.standing(section.scopeId(), references.addresses().stream()
            .flatMap(reference -> reference.within(scope).stream()).toList());
        List<Edge> derived = references.addresses().stream().map(reference -> new Edge(section, reference,
            reference.within(scope).map(path -> resolved(standing, path)).orElse(Edge.CROSS_SERVICE_UNCHECKED), now))
            .toList();
        edges.replace(section.id(), derived, references.attachments().stream()
            .map(object -> new AttachmentReference(section, object, now)).toList());
    }

    /**
     * One page of the edges of {@code document}, or of its section
     * {@code section}, as {@link DocumentService#refs} describes it: every edge
     * read, equal lines merged and ordered, the page cut after the key of the
     * cursor, and the state of each of its lines computed now.
     *
     * @param scope    the slug of the scope
     * @param scopeId  its technical identity
     * @param document the document read, or the document of the section read, as it is read
     * @param section  the section read, as it is read; empty where the document is
     * @param request  the address of the object and the cursor of the page before
     * @param tenant   the tenant, which the cursor of the next page binds
     */
    EdgePage page(String scope, UUID scopeId, DocumentView document, Optional<SectionView> section,
                  EdgeRequest request, UUID tenant) {
        TreeSet<EdgeLine> lines = new TreeSet<>(EdgeLine.ORDER);
        lines.addAll(section.map(found -> edges.outOfSection(found.id()))
            .orElseGet(() -> edges.outOfDocument(document.id())));
        lines.addAll(edges.into(scopeId, request.address(), section.isEmpty()));
        List<EdgeLine> rest = request.after().map(cursor -> lines.stream()
                .filter(line -> line.key().compareTo(cursor.last()) > 0).toList())
            .orElseGet(() -> List.copyOf(lines));
        List<EdgeLine> page = rest.subList(0, Math.min(rest.size(), EdgePage.MAXIMUM_EDGES));
        long remaining = (long) rest.size() - page.size();
        Optional<String> next = Optional.empty();
        if (remaining > 0) {
            next = Optional.of(new EdgeCursor(tenant, scope, request.folder(), request.slug(), document.id(),
                request.section(), page.get(page.size() - 1).key()).write());
        }
        return new EdgePage(document, section, computed(scopeId, page), remaining, next);
    }

    /**
     * The lines of {@code page}, each in the state it has now: as stored where
     * it crosses into another service or scope, else resolved against what
     * stands in the scope {@code scopeId} (REA-0001 S8), for the whole page at
     * once, never with a statement per line. A target where a live object
     * stands is {@code resolved}; one where a document in the trash stands, or
     * a live section of one, is {@code trashed}, the trash marker; a former
     * address by the rule of resolution ({@link Moved}) is {@code moved} where
     * a live object stands at its current address and {@code trashed} where
     * one in the trash does, both with that address as {@code current}, the
     * redirect marker; every other target is {@code unresolved}, a redirect to
     * an address where nothing stands among them. One hop: the current address
     * is not looked up as a former address again.
     */
    List<EdgeLine> computed(UUID scopeId, List<EdgeLine> page) {
        List<DocumentPath> resolvable = page.stream().filter(EdgeIndex::resolvable)
            .map(line -> DocumentPath.of(line.target())).distinct().toList();
        Set<DocumentPath> standing = edges.standing(scopeId, resolvable);
        List<DocumentPath> rest = resolvable.stream().filter(path -> !standing.contains(path)).toList();
        Map<DocumentPath, Occupancy> held = documents.occupancy(scopeId, rest);
        Set<String> candidates = new LinkedHashSet<>();
        rest.forEach(path -> candidates.addAll(Moved.candidates(path, Optional.ofNullable(held.get(path)))));
        Map<String, String> redirects = documents.redirects(scopeId, candidates);
        Map<DocumentPath, DocumentPath> moved = new HashMap<>();
        for (DocumentPath path : rest) {
            Moved.current(path, Optional.ofNullable(held.get(path)), redirects)
                .ifPresent(current -> moved.put(path, current));
        }
        Map<DocumentPath, Occupancy> there = documents.occupancy(scopeId, new ArrayList<>(moved.values()));
        return page.stream().map(line -> {
            if (!resolvable(line)) {
                return line;
            }
            EdgeLine.Mark mark = mark(DocumentPath.of(line.target()), standing, held, moved, there);
            return line.in(mark.state(), mark.current());
        }).toList();
    }

    /** The state of an edge to {@code path} as {@link #computed} decides it, and its current address where it has one. */
    private static EdgeLine.Mark mark(DocumentPath path, Set<DocumentPath> standing, Map<DocumentPath, Occupancy> held,
                                      Map<DocumentPath, DocumentPath> moved, Map<DocumentPath, Occupancy> there) {
        if (standing.contains(path) || held.get(path) == Occupancy.LIVE) {
            return new EdgeLine.Mark(Edge.RESOLVED, Optional.empty());
        }
        if (held.get(path) == Occupancy.TRASHED) {
            return new EdgeLine.Mark(Edge.TRASHED, Optional.empty());
        }
        DocumentPath current = moved.get(path);
        if (current != null && there.get(current) == Occupancy.LIVE) {
            return new EdgeLine.Mark(Edge.MOVED, Optional.of(current));
        }
        if (current != null && there.get(current) == Occupancy.TRASHED) {
            return new EdgeLine.Mark(Edge.TRASHED, Optional.of(current));
        }
        return new EdgeLine.Mark(Edge.UNRESOLVED, Optional.empty());
    }

    /** Whether the state of {@code line} is computed on the read: every state but one across services. */
    private static boolean resolvable(EdgeLine line) {
        return !Edge.CROSS_SERVICE_UNCHECKED.equals(line.state());
    }

    /** The state of an edge to {@code path}: resolved where an object stands there now, else unresolved. */
    private static String resolved(Set<DocumentPath> standing, DocumentPath path) {
        return standing.contains(path) ? Edge.RESOLVED : Edge.UNRESOLVED;
    }
}
