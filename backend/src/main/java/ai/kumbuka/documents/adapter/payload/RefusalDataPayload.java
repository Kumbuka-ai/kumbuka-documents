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
 * the shared list. The projection of a stale conflict token arrives with the
 * first call that changes a document.
 *
 * @param attempted the call, as the caller's surface names it; absent before the route stands
 * @param offenders the declared names of the arguments the refusal concerns; absent where it names none
 * @param accepts   what the call or the address accepts; absent where it names nothing
 * @param next      the calls open on the document at an occupied address; absent otherwise
 * @param reference the reference of an unexpected failure; absent otherwise
 */
public record RefusalDataPayload(@JsonProperty("attempted") Optional<String> attempted,
                                 @JsonProperty("offenders") Optional<List<String>> offenders,
                                 @JsonProperty("accepts") Optional<List<String>> accepts,
                                 @JsonProperty("next") Optional<List<StepPayload>> next,
                                 @JsonProperty("reference") Optional<String> reference) {

    /** Whether no member carries a value. */
    boolean empty() {
        return attempted.isEmpty() && offenders.isEmpty() && accepts.isEmpty() && next.isEmpty()
            && reference.isEmpty();
    }
}
