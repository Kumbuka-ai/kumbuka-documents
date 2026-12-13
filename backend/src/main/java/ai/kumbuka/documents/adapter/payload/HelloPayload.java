/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.adapter.payload;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * The fixed answer of {@code GET /api/hello}: which service answers and from
 * which edition. It carries no state and reads nothing; the scaffold uses it
 * to show that a started image serves its REST surface.
 */
public record HelloPayload(
        @JsonProperty("service") String service,
        @JsonProperty("edition") String edition) {

    /** The one answer the community edition gives. */
    public static final HelloPayload COMMUNITY = new HelloPayload("documents", "community");
}
