/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import java.util.List;
import java.util.UUID;

/**
 * The value of one declared field of an owner as the store holds it (V10),
 * read as a value: the identity of its row, the field definition it is a value
 * of, and its elements as stored, in the order of their positions; the empty
 * list where it holds none.
 *
 * @param id         the identity of its row of {@code field_value}
 * @param definition the field definition it is a value of
 * @param elements   its elements as stored, by position
 */
public record StoredValue(UUID id, UUID definition, List<String> elements) {

    public StoredValue {
        elements = List.copyOf(elements);
    }
}
