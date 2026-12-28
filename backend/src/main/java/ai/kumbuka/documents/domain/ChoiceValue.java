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
 * A value of a field of type {@code choice} as a declaration names it
 * (REA-0002 S2): its name, unique within its field, and its description,
 * stored as written and evaluated by nothing.
 *
 * @param name        the name of the value, 1 to {@link #NAME_MAXIMUM} characters
 * @param description its description, where the declaration gives one
 */
public record ChoiceValue(String name, Optional<String> description) {

    /** The most characters the name of a value holds. */
    public static final int NAME_MAXIMUM = 200;
}
