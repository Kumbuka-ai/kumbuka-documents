/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import java.util.UUID;

/**
 * A declared field of a folder as the filter of {@code query} reads it under
 * {@code values/<name>} and {@code document/values/<name>}: the field
 * definition, which the folder keeps for ever under its name and with its
 * type, whether the schema version in force declares it or withdrew it, and
 * whether it is {@code many} in the latest schema version of the folder that
 * declares it ({@code repository.SchemaRepository#queryFields}).
 *
 * @param definition the identity of the field definition, which every value of the field references
 * @param name       its name, unique in its folder
 * @param type       the name of its type, as the declaration gave it; it never changes between versions
 * @param many       whether the latest schema version of the folder that declares it takes a list
 */
public record QueryField(UUID definition, String name, String type, boolean many) {
}
