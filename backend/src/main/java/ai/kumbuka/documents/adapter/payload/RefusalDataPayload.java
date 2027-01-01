/*
 * Copyright (c) 2026-2027 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.adapter.payload;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The members of {@code data} of a refusal, each with its one meaning (C8.7);
 * a member without a value is absent, and a refusal carries no member outside
 * the shared list.
 *
 * @param attempted     the call, as the caller's surface names it; absent before the route stands
 * @param offenders     the declared names of the arguments the refusal concerns; absent where it names none
 * @param accepts       what the call or the address accepts; absent where it names nothing
 * @param address       the address of the document a stale conflict token was presented for; absent otherwise
 * @param conflictToken the current conflict token of that document; absent otherwise
 * @param fields        the current fields of that document, as the caller's read answers them; absent otherwise
 * @param service       the service of that document; absent otherwise
 * @param next          the calls open on the document at an occupied address, or on the document of a stale
 *                      conflict token; absent otherwise
 * @param addresses     the complete addresses of the sections that name an object of the attachment store whose
 *                      erasure was refused ({@code ATTACHMENT_REFERENCED}), or of the objects of the ring an
 *                      element of a field with {@code acyclic} closes, the owner first
 *                      ({@code RELATION_CYCLE}); absent otherwise
 * @param reference     the reference of an unexpected failure; absent otherwise
 */
public record RefusalDataPayload(@JsonProperty("attempted") Optional<String> attempted,
                                 @JsonProperty("offenders") Optional<List<String>> offenders,
                                 @JsonProperty("accepts") Optional<List<String>> accepts,
                                 @JsonProperty("address") Optional<String> address,
                                 @JsonProperty("conflict_token") Optional<String> conflictToken,
                                 @JsonProperty("fields") Optional<Map<String, Object>> fields,
                                 @JsonProperty("service") Optional<String> service,
                                 @JsonProperty("next") Optional<List<StepPayload>> next,
                                 @JsonProperty("addresses") Optional<List<String>> addresses,
                                 @JsonProperty("reference") Optional<String> reference) {

    /** Whether no member carries a value. */
    boolean empty() {
        return attempted.isEmpty() && offenders.isEmpty() && accepts.isEmpty() && address.isEmpty()
            && conflictToken.isEmpty() && fields.isEmpty() && service.isEmpty() && next.isEmpty()
            && addresses.isEmpty() && reference.isEmpty();
    }
}
