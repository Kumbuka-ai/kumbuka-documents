/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import java.util.Set;

/**
 * The catalogue of the types the build carries (REA-0002 D1, DEC-0060 C1,
 * C11): the one place an edition names the types a folder declaration may
 * give a field. A part replaceable at build time: the community edition's
 * implementation, {@link CommunityTypeCatalogue}, is the default bean, and
 * another edition replaces it with its own; the check that reads it stays the
 * same code in both editions. A type name the catalogue does not carry is
 * refused at the declaration with {@code ARGUMENT_INVALID}, naming
 * {@code fields.<name>.type}.
 */
public interface TypeCatalogue {

    /** The names of the types the build carries. */
    Set<String> types();
}
