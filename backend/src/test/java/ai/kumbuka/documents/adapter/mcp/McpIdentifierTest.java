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
import com.fasterxml.jackson.databind.JsonMappingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

/**
 * The identifier of a JSON-RPC request is echoed only where it is a string of
 * at most 255 characters or an integer within the range of a {@code long},
 * each read by the reader of the adapter from the literal it was sent as; and
 * the serialiser of the service refuses a decimal of more than 4096
 * characters in plain notation instead of writing it. The bounds are the
 * service's own, written here as literals.
 */
class McpIdentifierTest {

    private final ObjectMapper json = mapper();

    private static ObjectMapper mapper() {
        ObjectMapper json = new ObjectMapper();
        new SerialisationCustomizer().customize(json);
        return json;
    }

    private Optional<Object> identifierOf(String literal) throws JsonProcessingException {
        Map<?, ?> request = (Map<?, ?>) McpAdapter.parsed(json, "{\"id\":" + literal + "}");
        return McpAdapter.identifier(request.get("id"));
    }

    @Test
    void a_string_of_at_most_255_characters_and_an_integer_of_a_long_are_echoed() throws JsonProcessingException {
        assertThat(identifierOf("\"" + "a".repeat(255) + "\"")).contains("a".repeat(255));
        assertThat(identifierOf("7")).contains(7);
        assertThat(identifierOf("9223372036854775807")).contains(9_223_372_036_854_775_807L);
        assertThat(identifierOf("-9223372036854775808")).contains(Long.MIN_VALUE);
    }

    @Test
    void anything_else_is_no_identifier_this_adapter_echoes() throws JsonProcessingException {
        assertThat(identifierOf("\"" + "a".repeat(256) + "\"")).isEmpty();
        assertThat(identifierOf("9223372036854775808")).as("beyond a long").isEmpty();
        assertThat(identifierOf("1e999999999")).isEmpty();
        assertThat(identifierOf("1.0")).isEmpty();
        assertThat(identifierOf("null")).isEmpty();
        assertThat(identifierOf("{}")).isEmpty();
        assertThat(identifierOf("[1]")).isEmpty();
    }

    @Test
    void a_decimal_beyond_4096_characters_in_plain_notation_is_refused_by_the_serialiser_never_expanded()
            throws JsonProcessingException {
        assertTimeoutPreemptively(Duration.ofSeconds(1), () -> {
            assertThatThrownBy(() -> json.writeValueAsString(List.of(new BigDecimal("1e999999999"))))
                .isInstanceOf(JsonMappingException.class).hasMessageContaining("1000000000 characters");
            assertThatThrownBy(() -> json.writeValueAsString(List.of(new BigDecimal("1E+4096"))))
                .isInstanceOf(JsonMappingException.class);
        }, "a plain notation of a billion characters, which toPlainString would write");
        assertThat(json.writeValueAsString(List.of(new BigDecimal("1E+4095")))).hasSize(4096 + 2);
    }
}
