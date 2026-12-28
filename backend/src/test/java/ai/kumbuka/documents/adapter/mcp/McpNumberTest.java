/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.adapter.mcp;

import ai.kumbuka.documents.adapter.payload.SerialisationCustomizer;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The reader of a JSON-RPC request takes a JSON number from its literal as an
 * exact decimal (DEC-0060 C12), with the mapper of the service as its one
 * customizer configures it; and the answer writes the decimal back as the
 * JSON number it was, in plain notation with its scale. Beside it, as an
 * observation on every build, the same mapper of the service reading the same
 * request without the one setting {@link McpAdapter#parsed} adds: there the
 * decimal of thirty significant digits comes out changed.
 */
class McpNumberTest {

    private static final String REQUEST = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":"
        + "{\"name\":\"documents_edit\",\"arguments\":{\"values\":{\"d\":0.123456789012345678901234567890,"
        + "\"e\":1.50,\"z\":1E-7}}}}";

    @Test
    void a_request_carries_a_number_as_the_exact_decimal_and_an_answer_writes_it_back_unchanged()
            throws JsonProcessingException {
        ObjectMapper json = new ObjectMapper();
        new SerialisationCustomizer().customize(json);

        Map<?, ?> values = values(McpAdapter.parsed(json, REQUEST));
        assertThat(values.get("d")).isEqualTo(new BigDecimal("0.123456789012345678901234567890"));
        assertThat(values.get("e")).isEqualTo(new BigDecimal("1.50"));
        assertThat(json.writeValueAsString(values)).isEqualTo("{\"d\":0.123456789012345678901234567890,"
            + "\"e\":1.50,\"z\":0.0000001}");

        assertThat(values(json.readValue(REQUEST, Object.class)).get("d"))
            .as("RED STATE, observed: the mapper of the service without the reader's setting reads the decimal "
                + "through a binary floating point value and loses its digits")
            .isEqualTo(0.12345678901234568d);
    }

    private static Map<?, ?> values(Object request) {
        Map<?, ?> params = (Map<?, ?>) ((Map<?, ?>) request).get("params");
        return (Map<?, ?>) ((Map<?, ?>) params.get("arguments")).get("values");
    }
}
