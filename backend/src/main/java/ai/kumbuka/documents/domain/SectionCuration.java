/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import java.time.Instant;
import java.util.Optional;

/**
 * What a curate sets on a section (REA-0001 S10): its availability, the start
 * and the end of its validity window, each where the call sends it. A limit of
 * the window the call sends with no time clears it.
 *
 * @param availability the availability the call stores, one of {@link Availability#STORED}; empty where it sends none
 * @param validFrom    the start of the window the call sets; empty where it sends none
 * @param validUntil   the end of the window the call sets; empty where it sends none
 */
public record SectionCuration(Optional<String> availability, Optional<Limit> validFrom, Optional<Limit> validUntil) {

    /**
     * A limit of the validity window as a curate sends it: a time, or none,
     * which clears the limit.
     *
     * @param at the time, in UTC at the microsecond; empty to clear the limit
     */
    public record Limit(Optional<Instant> at) {
    }

    /**
     * The fingerprint of the call, which a repeated idempotency key is held
     * against (C10.4), written as the fingerprints of the other calls are: a
     * member left out as {@code -}, a limit sent without a time as {@code 0},
     * and every other member sent as {@code =} and its value.
     */
    String fingerprint(String scope, String folder, String document, String section, String token) {
        StringBuilder text = new StringBuilder();
        for (String part : new String[] {"curate", scope, folder, document, section, token,
                availability.map(value -> "=" + value).orElse("-"), sent(validFrom), sent(validUntil)}) {
            text.append(part.length()).append(':').append(part);
        }
        return text.toString();
    }

    private static String sent(Optional<Limit> limit) {
        return limit.map(sent -> sent.at().map(at -> "=" + at).orElse("0")).orElse("-");
    }
}
