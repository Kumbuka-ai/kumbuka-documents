/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import java.util.List;
import java.util.Set;

/**
 * What a section body names (REA-0001 S7): every address of a known scheme in
 * the order of the text, each occurrence once, and every object of the
 * attachment store of the section's scope, each once.
 *
 * @param addresses   the addresses, an occurrence each
 * @param attachments the objects of the attachment store, each once
 */
public record BodyReferences(List<ProseReference> addresses, Set<AttachmentObject> attachments) {

    /** What a body that names nothing names. */
    public static final BodyReferences NONE = new BodyReferences(List.of(), Set.of());

    public BodyReferences {
        addresses = List.copyOf(addresses);
        attachments = Set.copyOf(attachments);
    }
}
