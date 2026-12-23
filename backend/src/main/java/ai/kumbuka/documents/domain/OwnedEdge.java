/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

/**
 * One edge an expansion read, and the object it belongs to in the relation
 * read (REA-0001 S8): for an outgoing edge the identity of the document or
 * the section it goes out from, for an incoming edge the complete address of
 * the document or the section it comes in to.
 *
 * @param owner the key of the object the edge belongs to: its identity, or its complete address
 * @param line  the edge as the store holds it, before its state is computed
 */
public record OwnedEdge(String owner, EdgeLine line) {
}
