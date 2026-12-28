/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The length of the plain notation of a decimal, computed from its precision
 * and scale, against the length of the plain notation written out; the
 * expected lengths are counted by hand and written here as literals, for the
 * short literals of unbounded notation as well.
 */
class DecimalFormTest {

    @ParameterizedTest(name = "{0} has {1} characters in plain notation")
    @CsvSource({"0, 1", "-0.00, 4", "1.50, 4", "-12.3400, 8", "1E+3, 4", "1E-7, 9", "123456, 6", "-0.5, 4",
        "0.0000001, 9"})
    void the_length_computed_is_the_length_written(String literal, long length) {
        BigDecimal number = new BigDecimal(literal);
        assertThat(DecimalForm.plainLength(number)).isEqualTo(length);
        assertThat(number.toPlainString()).hasSize((int) length);
    }

    @ParameterizedTest(name = "{0} has {1} characters in plain notation and does not fit")
    @CsvSource({"1e999999999, 1000000000", "1e-999999999, 1000000001", "-1e999999999, 1000000001"})
    void a_short_literal_names_a_notation_of_a_billion_characters_which_is_never_written(String literal,
                                                                                       long length) {
        BigDecimal number = new BigDecimal(literal);
        assertThat(DecimalForm.plainLength(number)).isEqualTo(length);
        assertThat(DecimalForm.fits(number)).isFalse();
    }
}
