/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.surface;

import ai.kumbuka.documents.domain.Digest;
import ai.kumbuka.documents.domain.DocumentHit;
import ai.kumbuka.documents.domain.DocumentPath;
import ai.kumbuka.documents.domain.DocumentView;
import ai.kumbuka.documents.domain.EdgeLine;
import ai.kumbuka.documents.domain.EdgePage;
import ai.kumbuka.documents.domain.Expanded;
import ai.kumbuka.documents.domain.Hit;
import ai.kumbuka.documents.domain.Moved;
import ai.kumbuka.documents.domain.Outline;
import ai.kumbuka.documents.domain.RunningExport;
import ai.kumbuka.documents.domain.SectionHit;
import ai.kumbuka.documents.domain.SectionView;
import jakarta.enterprise.context.ApplicationScoped;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The shape of an answer about one document or one section (C6.1): its address
 * and the calls named under {@code next}, in the names of the caller's surface
 * (C6.2), and of the entries of the catalogue of a scope in the same form. The
 * verb surface answers with it, and the adapters build the read named by the
 * refusal of an occupied address and of a former address, and the object a
 * stale token is answered with, with it (C8.7, DEC-0041).
 */
@ApplicationScoped
public class AnswerShape {

    private final NextStepTexts texts;

    public AnswerShape(NextStepTexts texts) {
        this.texts = texts;
    }

    /** The answer about a document that stands: reading it is the call open from it in this step. */
    public Answer of(DocumentView document, Caller caller) {
        return new Answer(AddressParser.render(document.scope(), document.folder(), document.slug()),
            document.fields(), document.token(), List.of(new Step(caller.name(Verb.READ), texts.read())));
    }

    /**
     * A page of the catalogue of a scope (REA-0001 S8): each document in the
     * form of a listing entry (C6.1), its fields its title, its purpose and its
     * tags alone; reading it is the call open from it, and the read shows the
     * rest of the document.
     */
    public Catalogue of(Digest digest, Caller caller) {
        List<Answer> documents = digest.documents().stream()
            .map(document -> new Answer(AddressParser.render(document.scope(), document.folder(), document.slug()),
                document.catalogued(), document.token(), List.of(new Step(caller.name(Verb.READ), texts.read()))))
            .toList();
        return new Catalogue(digest.scope(), digest.folders(), documents, digest.remaining(), digest.nextCursor());
    }

    /**
     * The answer about a document read as its outline or as its full
     * document: the answer about the document, its fields those of the page
     * (REA-0001 S8). Reading it is the call open from it, the next page among
     * them, with the cursor under {@code fields}.
     */
    public Answer of(Outline outline, Caller caller) {
        DocumentView document = outline.document();
        return new Answer(AddressParser.render(document.scope(), document.folder(), document.slug()),
            outline.fields(), document.token(), List.of(new Step(caller.name(Verb.READ), texts.read())));
    }

    /**
     * The answer about a document or a section read with its edges
     * ({@code include=refs}, REA-0001 S8): the answer about the object, its
     * fields the edges of the page -- each with its direction, its source as a
     * complete address, its target as written, its origin, the name of its
     * field and of the inverse of that field where it has them, its state, and
     * the complete current address of its target where the read followed a
     * redirect --, how many follow, and the cursor of the next page where any
     * follow (C7.2). Reading it is the call open from it.
     */
    public Answer of(EdgePage page, Caller caller) {
        DocumentView document = page.document();
        String documentAddress = AddressParser.render(document.scope(), document.folder(), document.slug());
        List<Map<String, Object>> edges = new ArrayList<>();
        for (EdgeLine line : page.edges()) {
            edges.add(edge(document.scope(), line));
        }
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("edges", edges);
        fields.put("remaining", page.remaining());
        page.nextCursor().ifPresent(cursor -> fields.put("next_cursor", cursor));
        return page.section().map(section -> new Answer(documentAddress + "/" + section.slug(), fields,
                section.token(), List.of(new Step(caller.name(Verb.READ), texts.readSection()))))
            .orElseGet(() -> new Answer(documentAddress, fields, document.token(),
                List.of(new Step(caller.name(Verb.READ), texts.read()))));
    }

    /**
     * The answer about a redirect, the answer of a read on a former address
     * (REA-0001 A1): the former address as the call named it, the current
     * address as the one member of its fields, no conflict token, since a
     * redirect has none, and the read of the current address as the call open
     * from it.
     */
    public Answer of(Moved moved, Caller caller) {
        String current = render(moved.scope(), moved.current());
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("current_address", current);
        return new Answer(render(moved.scope(), moved.former()), fields, Optional.empty(),
            List.of(new Step(caller.name(Verb.READ), Optional.of(current), texts.readCurrent())),
            Optional.of(current));
    }

    /**
     * The one call a refusal {@code EXPORT_RUNNING} names under {@code next}:
     * the read of the job that waits or runs, its path as the address, the
     * same name on every surface, since no assistant reaches it (REA-0001 S13,
     * A3).
     */
    public Step exportRead(RunningExport running) {
        return new Step(ExportCall.READ.callName(), Optional.of(ExportCall.path(running.scope(), running.job())),
            texts.readExport());
    }

    /**
     * The call open on a redirect that occupies an address a create named: its
     * read, which answers the redirect and names the current address (REA-0001
     * S4, A1).
     */
    public List<Step> occupiedBy(Caller caller) {
        return List.of(new Step(caller.name(Verb.READ), texts.readRedirect()));
    }

    /** The complete address of {@code path} in {@code scope}. */
    private static String render(String scope, DocumentPath path) {
        return AddressParser.render(scope, path.folder(), path.slug()) + path.section().map(name -> "/" + name)
            .orElse("");
    }

    /**
     * The answer about an object a query shows (REA-0001 S8), on its page or
     * at the other end of an edge its expansion followed: its address, the
     * members its selection chose, its conflict token, the names of the
     * members its selection left out, and what its expansion found from it
     * under {@code expanded}, each edge in the members of
     * {@code include=refs} ({@link #edge}) with the answer about the object at
     * its other end where it shows one; reading it is the call open from it,
     * as from the answer about a document or a section that stands.
     */
    public Answer of(Hit hit, Caller caller) {
        List<Answer.Branch> expanded = hit.expanded().map(found -> found.branches().stream()
            .map(branch -> branch(hit, branch, caller)).toList()).orElse(List.of());
        return switch (hit) {
            case DocumentHit document -> Answer.listed(AddressParser.render(document.scope(), document.folder(),
                    document.slug()), document.fields(), document.token(),
                List.of(new Step(caller.name(Verb.READ), texts.read())), document.omitted(), expanded);
            case SectionHit section -> Answer.listed(AddressParser.render(section.scope(), section.folder(),
                    section.document()) + "/" + section.slug(), section.fields(), section.token(),
                List.of(new Step(caller.name(Verb.READ), texts.readSection())), section.omitted(), expanded);
        };
    }

    private Answer.Branch branch(Hit hit, Expanded.Branch branch, Caller caller) {
        return new Answer.Branch(branch.relation().member(), branch.edges().stream()
            .map(link -> new Answer.Linked(edge(hit.scope(), link.line()),
                link.object().map(object -> of(object, caller))))
            .toList(), branch.remaining());
    }

    /**
     * One edge as {@code include=refs} and {@code expanded} show it: its
     * direction, its source as a complete address, its target as written, its
     * origin, its state, the complete current address of its target where
     * the read followed a redirect (C7.2), the name of its field where its
     * origin is {@code field}, and the name of the inverse of that field where
     * the edge comes in and its field is paired.
     */
    private static Map<String, Object> edge(String scope, EdgeLine line) {
        Map<String, Object> edge = new LinkedHashMap<>();
        edge.put("direction", line.direction());
        edge.put("source", render(scope, line.source()));
        edge.put("target", line.target());
        edge.put("origin", line.origin());
        line.field().ifPresent(field -> edge.put("field", field));
        line.inverse().ifPresent(inverse -> edge.put("inverse", inverse));
        edge.put("state", line.state());
        line.current().ifPresent(current -> edge.put("current", render(scope, current)));
        return edge;
    }

    /**
     * The answer about a section that stands, its body where {@code withBody}
     * asks for it: reading it is the call open from it in this step.
     */
    public Answer of(SectionView section, Caller caller, boolean withBody) {
        return new Answer(AddressParser.render(section.scope(), section.folder(), section.document()) + "/"
            + section.slug(), section.fields(withBody), section.token(),
            List.of(new Step(caller.name(Verb.READ), texts.readSection())));
    }
}
