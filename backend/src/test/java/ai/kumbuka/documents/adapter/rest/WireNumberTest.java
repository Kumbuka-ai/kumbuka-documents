/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.adapter.rest;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The reader of a REST body takes a JSON number from its literal as an exact
 * decimal (DEC-0060 C12): 0.1, 0.2, a number of twenty digits of fraction and
 * one of thirty significant digits arrive as the decimals sent, their scale
 * kept, and a whole number keeps its own type. Beside it, as an observation
 * on every build, the same body read by the same reader with its one setting
 * switched off, the way through a binary floating point value: there the long
 * decimals come out changed.
 */
class WireNumberTest {

    private static final String BODY = "{\"values\":{\"a\":0.1,\"b\":0.2,\"c\":0.12345678901234567890,"
        + "\"d\":0.123456789012345678901234567890,\"e\":1.50,\"f\":7}}";

    @Test
    void a_body_carries_every_number_with_a_fraction_as_the_exact_decimal_sent() throws JsonProcessingException {
        Map<?, ?> values = (Map<?, ?>) RestCall.members(BODY).get("values");
        assertThat(values.get("a")).isEqualTo(new BigDecimal("0.1"));
        assertThat(values.get("b")).isEqualTo(new BigDecimal("0.2"));
        assertThat(values.get("c")).isEqualTo(new BigDecimal("0.12345678901234567890"));
        assertThat(values.get("d")).isEqualTo(new BigDecimal("0.123456789012345678901234567890"));
        assertThat(values.get("e")).isEqualTo(new BigDecimal("1.50"));
        assertThat(values.get("f")).isEqualTo(7);

        Map<?, ?> throughDouble = (Map<?, ?>) RestCall.JSON.copy()
            .disable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).readValue(BODY, Map.class).get("values");
        assertThat(List.of(throughDouble.get("c"), throughDouble.get("d"), throughDouble.get("e")))
            .as("RED STATE, observed: the reader of a body with its setting switched off reads through a binary "
                + "floating point value, and the twenty digits of fraction, the thirty significant digits and the "
                + "scale of 1.50 are lost")
            .doesNotContain(new BigDecimal("0.12345678901234567890"),
                new BigDecimal("0.123456789012345678901234567890"), new BigDecimal("1.50"))
            .containsExactly(0.12345678901234568d, 0.12345678901234568d, 1.5d);
    }
}
