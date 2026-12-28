/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import java.math.BigDecimal;

/**
 * The bound of an exact decimal in plain notation (DEC-0060 C12), decided
 * from its precision and its scale alone, without writing it: a short literal
 * such as {@code 1e999999999} names a decimal whose plain notation no store,
 * no answer and no memory could hold, so every path that writes a decimal in
 * plain notation asks here first -- the type check before it stores one, the
 * serialiser of the answers before it writes one.
 */
public final class DecimalForm {

    /** The most characters the plain notation of a decimal holds, the sign and the point included. */
    public static final int PLAIN_MAXIMUM = 4096;

    private DecimalForm() {
    }

    /** The characters of the plain notation of {@code number}, computed from its precision and scale. */
    public static long plainLength(BigDecimal number) {
        long digits = Math.max((long) number.precision() - number.scale(), 1L);
        long fraction = Math.max(number.scale(), 0);
        return digits + fraction + (fraction > 0 ? 1 : 0) + (number.signum() < 0 ? 1 : 0);
    }

    /** Whether the plain notation of {@code number} holds at most {@value #PLAIN_MAXIMUM} characters. */
    public static boolean fits(BigDecimal number) {
        return plainLength(number) <= PLAIN_MAXIMUM;
    }
}
