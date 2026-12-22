/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.platform;

import ai.kumbuka.documents.domain.CallFacts;

import java.util.Optional;

/**
 * Where the facts of the call in hand come from, which the reserved path of the
 * administration surface reads (ADR-0053 C5, C10): the one place an edition
 * establishes them. The community edition's implementation,
 * {@link CommunityCallFacts}, is the default bean; another edition replaces it
 * at build time with its own, and the rule that reads the facts stays the
 * domain service's, the same code in both editions.
 */
public interface CallFactsSource {

    /**
     * The facts of the call in hand; empty where they cannot be established,
     * which the rule refuses as it refuses a delegated identity.
     */
    Optional<CallFacts> facts();
}
