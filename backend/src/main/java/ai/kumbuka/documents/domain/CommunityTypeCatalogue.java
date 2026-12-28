/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import io.quarkus.arc.DefaultBean;
import jakarta.enterprise.context.ApplicationScoped;

import java.util.Set;

/**
 * The types the community edition carries (REA-0002 D1, DEC-0060 C1):
 * {@code boolean}, {@code number}, {@code date}, {@code datetime},
 * {@code time}, {@code duration}, {@code text}, {@code choice}, {@code ref}
 * and {@code secret_ref}, each markable as {@code many}, and nothing else.
 * Every other name -- {@code integer} as much as a type of another edition --
 * is refused at the declaration.
 *
 * <p>A default bean: an edition that carries more types brings its own
 * {@link TypeCatalogue} and this one stands down.
 */
@DefaultBean
@ApplicationScoped
public class CommunityTypeCatalogue implements TypeCatalogue {

    private static final Set<String> TYPES = Set.of("boolean", "number", "date", "datetime", "time", "duration",
        "text", "choice", "ref", "secret_ref");

    @Override
    public Set<String> types() {
        return TYPES;
    }
}
