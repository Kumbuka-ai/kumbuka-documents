/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import java.util.Optional;

/**
 * An object as a query shows it (REA-0001 S8), a document or a section: an
 * object of its page, of the kind of its target, or one at the other end of
 * an edge its expansion followed, of either kind, each with what the
 * expansion found from it.
 */
public sealed interface Hit permits DocumentHit, SectionHit {

    /** The slug of the scope the object lies in. */
    String scope();

    /** Where the object stands in its scope. */
    DocumentPath path();

    /** What the expansion of the query found from the object; empty where the object carries no {@code expanded}. */
    Optional<Expanded> expanded();

    /** The same object, carrying {@code expanded}. */
    Hit with(Expanded expanded);
}
