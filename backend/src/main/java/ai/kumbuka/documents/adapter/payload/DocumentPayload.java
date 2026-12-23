/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.adapter.payload;

import ai.kumbuka.documents.surface.Answer;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The answer about one object, a document or a section (C6.1, C7.1):
 * {@code address}, {@code fields}, {@code conflict_token} and {@code next};
 * a redirect has no conflict token, so its answer carries none (C7.2). An
 * object of a page of query carries {@code omitted} beside them, the names of
 * the members its selection left out of {@code fields}, where it left out
 * any; every other answer carries none (C7.2).
 *
 * @param address       its complete address
 * @param fields        its fields, the members without a value absent
 * @param conflictToken its conflict token (C10.1); absent for a redirect
 * @param next          the calls open to the caller
 * @param omitted       the names of the members the selection of a query left out; absent where it left out
 *                      none and on every other answer
 */
public record DocumentPayload(@JsonProperty("address") String address,
                              @JsonProperty("fields") Map<String, Object> fields,
                              @JsonProperty("conflict_token") Optional<String> conflictToken,
                              @JsonProperty("next") List<StepPayload> next,
                              @JsonProperty("omitted") Optional<List<String>> omitted) {

    /** The payload of an answer. */
    public static DocumentPayload of(Answer answer) {
        return new DocumentPayload(answer.address(), answer.fields(), answer.token(),
            answer.next().stream().map(StepPayload::of).toList(),
            answer.omitted().isEmpty() ? Optional.empty() : Optional.of(answer.omitted()));
    }
}
