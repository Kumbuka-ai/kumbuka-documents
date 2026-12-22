/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import java.util.List;

/**
 * An object a tag is attached to, as a caller reads it: a document or a
 * section, each with its own tokens (ADR-0054 C9), the answer of
 * {@code tag_attach} and {@code tag_detach}.
 */
public sealed interface Tagged permits DocumentView, SectionView {

    /** The tokens attached to the object itself, by {@link TagAttachment#BYTE_ORDER}; empty where it carries none. */
    List<String> tags();
}
