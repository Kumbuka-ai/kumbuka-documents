/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.adapter.payload;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;
import java.util.Optional;

/**
 * The members of {@code data} of a refusal, each with its one meaning (C8.7);
 * a member without a value is absent, and a refusal carries no member outside
 * the shared list. The members about a call and an object -- {@code attempted},
 * and the projection of a stale conflict token -- arrive with the calls of the
 * first object.
 *
 * @param offenders the declared names of the arguments the refusal concerns; absent where it names none
 * @param accepts   what the call or the address accepts; absent where it names nothing
 * @param reference the reference of an unexpected failure; absent otherwise
 */
public record RefusalDataPayload(@JsonProperty("offenders") Optional<List<String>> offenders,
                                 @JsonProperty("accepts") Optional<List<String>> accepts,
                                 @JsonProperty("reference") Optional<String> reference) {

    /** Whether no member carries a value. */
    boolean empty() {
        return offenders.isEmpty() && accepts.isEmpty() && reference.isEmpty();
    }
}
