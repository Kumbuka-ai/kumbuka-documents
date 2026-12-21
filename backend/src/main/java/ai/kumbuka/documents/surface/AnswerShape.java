/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.surface;

import ai.kumbuka.documents.domain.DocumentView;
import ai.kumbuka.documents.domain.EdgeLine;
import ai.kumbuka.documents.domain.EdgePage;
import ai.kumbuka.documents.domain.Outline;
import ai.kumbuka.documents.domain.SectionView;
import jakarta.enterprise.context.ApplicationScoped;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The shape of an answer about one document or one section (C6.1): its address
 * and the calls named under {@code next}, in the names of the caller's surface
 * (C6.2). The verb surface answers with it, and the adapters build the read
 * named by the refusal of an occupied address, and the object a stale token
 * is answered with, with it (C8.7, DEC-0041).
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
     * complete address, its target as written, its origin and its state --,
     * how many follow, and the cursor of the next page where any follow
     * (C7.2). Reading it is the call open from it.
     */
    public Answer of(EdgePage page, Caller caller) {
        DocumentView document = page.document();
        String documentAddress = AddressParser.render(document.scope(), document.folder(), document.slug());
        List<Map<String, Object>> edges = new ArrayList<>();
        for (EdgeLine line : page.edges()) {
            Map<String, Object> edge = new LinkedHashMap<>();
            edge.put("direction", line.direction());
            edge.put("source", AddressParser.render(document.scope(), line.source().folder(), line.source().slug())
                + line.source().section().map(section -> "/" + section).orElse(""));
            edge.put("target", line.target());
            edge.put("origin", line.origin());
            edge.put("state", line.state());
            edges.add(edge);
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
     * The answer about a section that stands, its body where {@code withBody}
     * asks for it: reading it is the call open from it in this step.
     */
    public Answer of(SectionView section, Caller caller, boolean withBody) {
        return new Answer(AddressParser.render(section.scope(), section.folder(), section.document()) + "/"
            + section.slug(), section.fields(withBody), section.token(),
            List.of(new Step(caller.name(Verb.READ), texts.readSection())));
    }
}
