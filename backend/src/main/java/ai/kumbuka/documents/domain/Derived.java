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
 * An object a model derives fields of, as a caller reads it: a document or a
 * section, each with its own machine-maintained fields (the concept of the
 * documents, section 4), the answer of {@code derive}.
 */
public sealed interface Derived permits DocumentView, SectionView {

    /** The machine-maintained fields of the object itself; empty where it carries none or the answer reads none. */
    List<DerivedField> derived();
}
