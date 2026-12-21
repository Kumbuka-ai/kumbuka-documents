/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

/**
 * What stands at an address of the scope, before any redirect is looked up
 * (the rule of resolution, {@link Moved}): a document or a section with its
 * state, or a document whose section of that slug does not stand. An address
 * at which no document stands has no occupancy.
 */
public enum Occupancy {

    /** A live document, or a live section of a live document. */
    LIVE,

    /**
     * A document in the trash, or a live section of a document in the trash,
     * which reports the state of its document (REA-0001 A5).
     */
    TRASHED,

    /** The document of a section address stands, live or in the trash, and no live section of that slug. */
    DOCUMENT_ONLY
}
