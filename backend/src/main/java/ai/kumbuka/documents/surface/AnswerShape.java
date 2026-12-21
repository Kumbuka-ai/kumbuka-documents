/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.surface;

import ai.kumbuka.documents.domain.DocumentView;
import ai.kumbuka.documents.domain.Outline;
import ai.kumbuka.documents.domain.SectionView;
import jakarta.enterprise.context.ApplicationScoped;

import java.util.List;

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
     * The answer about a section that stands, its body where {@code withBody}
     * asks for it: reading it is the call open from it in this step.
     */
    public Answer of(SectionView section, Caller caller, boolean withBody) {
        return new Answer(AddressParser.render(section.scope(), section.folder(), section.document()) + "/"
            + section.slug(), section.fields(withBody), section.token(),
            List.of(new Step(caller.name(Verb.READ), texts.readSection())));
    }
}
