/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.surface;

import java.util.List;
import java.util.Set;

/**
 * Who calls, and in which names the answer speaks.
 *
 * @param subject   the token's subject, the acting identity (C15.1)
 * @param roles     the system roles the token carries, which {@code platform.SystemRoles} maps
 * @param assistant whether the answer names calls as the MCP adapter does: on
 *                  MCP, and on REST under {@code Kumbuka-Surface: assistant}
 *                  (C6.2, C14.4)
 */
public record Caller(String subject, Set<String> roles, boolean assistant) {

    public Caller {
        roles = Set.copyOf(roles);
    }

    /** The name of {@code verb} on this caller's surface. */
    public VerbName name(Verb verb) {
        return verb.name(assistant);
    }

    /** The names of {@code verbs} on this caller's surface, as {@code accepts} lists them. */
    public List<String> names(List<Verb> verbs) {
        return verbs.stream().map(verb -> name(verb).toString()).toList();
    }
}
