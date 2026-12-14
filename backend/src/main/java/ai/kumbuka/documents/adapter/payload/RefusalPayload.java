/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.adapter.payload;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.Optional;

/**
 * The envelope of a refusal, {@code {reason, message, data}} (C8.4).
 *
 * @param reason  the code
 * @param message what went wrong
 * @param data    the members of data; absent where the refusal carries none, as {@code NOT_FOUND} never does
 */
public record RefusalPayload(@JsonProperty("reason") String reason,
                             @JsonProperty("message") String message,
                             @JsonProperty("data") Optional<RefusalDataPayload> data) {
}
