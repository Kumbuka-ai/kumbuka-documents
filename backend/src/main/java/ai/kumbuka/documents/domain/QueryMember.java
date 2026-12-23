/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

/**
 * A member of the object a query shows (REA-0001 S8; the concept of the
 * documents, section 6, "The query surface", and section 7, "The hit and the
 * answer"): of a document ({@link DocumentMember}) or of a section
 * ({@link SectionMember}). Each target has one table of its members, in the
 * fixed order of its complete object ({@link QueryModel.Target#members}); the
 * selection of a query, what it omits and what it refuses are read from that
 * table and from no other list.
 */
public sealed interface QueryMember permits DocumentMember, SectionMember {

    /** The name of the member, as the object carries it under {@code fields} and {@code select} names it (C7.6). */
    String member();

    /**
     * Whether the object carries the member where the call sends no
     * {@code select}: one of the cheap members, provisional until measured.
     */
    boolean standard();
}
