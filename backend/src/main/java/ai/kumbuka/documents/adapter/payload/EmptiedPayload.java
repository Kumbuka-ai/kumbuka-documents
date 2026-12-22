/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.adapter.payload;

import ai.kumbuka.documents.surface.Emptied;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/**
 * The answer of an emptying of the trash (REA-0001 S12): exactly
 * {@code {addresses}}, the complete addresses of the deleted documents in the
 * order of the call. It is no answer about one object (C6.1): nothing stands
 * at the addresses any more, so it carries no fields, no conflict token and no
 * next call.
 *
 * @param addresses the addresses of the deleted documents
 */
public record EmptiedPayload(@JsonProperty("addresses") List<String> addresses) {

    /** The payload of an emptying. */
    public static EmptiedPayload of(Emptied emptied) {
        return new EmptiedPayload(emptied.addresses());
    }
}
