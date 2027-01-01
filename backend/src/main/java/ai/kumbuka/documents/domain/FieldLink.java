/*
 * Copyright (c) 2027 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import java.util.UUID;

/**
 * One forward edge of a field of type {@code ref} between two objects of one
 * scope, as the cycle check of a field with {@code acyclic} follows it
 * ({@link FieldReferences}): the field definition it names, the path of its
 * source and the path of the object its target leads to, each in the scope,
 * {@code <folder>/<document>[/<section>]}. An edge laid down by the call that
 * is checked names the path as sent, which the read resolves; an edge the
 * read answers names the object at the target at the time of the read.
 *
 * @param field  the field definition of the edge
 * @param source the path of the document or the section the edge goes out from
 * @param target the path its target names, or the path of the object it leads to
 */
public record FieldLink(UUID field, String source, String target) {
}
