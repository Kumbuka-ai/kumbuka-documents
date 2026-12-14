/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.adapter.payload;

import ai.kumbuka.documents.surface.Step;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * A call under {@code next}: {@code {call, does}} (C6.1).
 *
 * @param call the call, as the caller's surface names it
 * @param does what it does
 */
public record StepPayload(@JsonProperty("call") String call, @JsonProperty("does") String does) {

    static StepPayload of(Step step) {
        return new StepPayload(step.call().toString(), step.does());
    }
}
