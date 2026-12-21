/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import ai.kumbuka.documents.repository.EdgeRepository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

/**
 * The edges and the attachment references of the sections, for the domain
 * service, which decides the permission, the object and the transaction of
 * every call before it reaches here (REA-0001 S7, S8): what a body names is
 * laid down for its section ({@link #derive}), and the edges of a document or
 * a section are read a page at a time ({@link #page}). It holds no state but
 * the repository.
 */
final class EdgeIndex {

    private final EdgeRepository edges;

    EdgeIndex(EdgeRepository edges) {
        this.edges = edges;
    }

    /**
     * Replaces the edges and the attachment references of {@code section}, whose
     * body this transaction laid down or changed, by those its body names
     * (REA-0001 S7). An address of this service in {@code scope}, the
     * section's own, is resolved against what stands now; every other address
     * is stored {@code cross-service-unchecked} and never resolved.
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
     * @param document the document read, or the document of the section read
     * @param section  the section read; empty where the document is
     * @param request  the address of the object and the cursor of the page before
     * @param tenant   the tenant, which the cursor of the next page binds
     */
    EdgePage page(String scope, UUID scopeId, Document document, Optional<Section> section, EdgeRequest request,
                  UUID tenant) {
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
        return new EdgePage(DocumentView.of(scope, document), section.map(found -> SectionView.of(scope, document,
            found)), computed(scopeId, page), remaining, next);
    }

    /**
     * The lines of {@code page}, each in the state it has now: as stored where
     * it crosses into another service or scope, else resolved against what
     * stands in the scope {@code scopeId} (REA-0001 S8).
     */
    private List<EdgeLine> computed(UUID scopeId, List<EdgeLine> page) {
        List<DocumentPath> resolvable = page.stream().filter(EdgeIndex::resolvable)
            .map(line -> DocumentPath.of(line.target())).toList();
        Set<DocumentPath> standing = edges.standing(scopeId, resolvable);
        return page.stream().map(line -> resolvable(line)
            ? line.in(resolved(standing, DocumentPath.of(line.target()))) : line).toList();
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
