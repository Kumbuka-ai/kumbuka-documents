/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.surface;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The canonical form of a JSON value, which the version of the declaration is
 * a hash over (C5.3, RFC 8785), and the count a log line names (C13.2): the
 * copies of the kit's canonical sources, used as this service uses them.
 */
class CanonicalJsonTest {

    @Test
    void members_are_written_in_the_order_of_their_keys_whatever_the_order_they_came_in() {
        Map<String, Object> first = new LinkedHashMap<>();
        first.put("b", 1);
        first.put("a", List.of("x", true));
        Map<String, Object> second = new LinkedHashMap<>();
        second.put("a", List.of("x", true));
        second.put("b", 1);

        assertThat(CanonicalJson.write(first)).isEqualTo("{\"a\":[\"x\",true],\"b\":1}");
        assertThat(CanonicalJson.version(first)).isEqualTo(CanonicalJson.version(second)).startsWith("sha256:");
    }

    @Test
    void every_kind_of_a_json_member_is_written() {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("absent", null);
        value.put("long", 2L);
        value.put("short", (short) 3);
        value.put("byte", (byte) 4);
        value.put("big", BigInteger.TEN);
        value.put("decimal", new BigDecimal("1.5"));
        value.put("double", 2.5d);
        value.put("float", 0.5f);

        assertThat(CanonicalJson.write(value)).contains("\"absent\":null", "\"big\":10", "\"float\":0.5");
    }

    @Test
    void a_value_outside_json_is_refused() {
        assertThatThrownBy(() -> CanonicalJson.write(Map.of(1, "one"))).isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("key that is no text");
        assertThatThrownBy(() -> CanonicalJson.write(List.of(Double.NaN))).isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("not a finite number");
        assertThatThrownBy(() -> CanonicalJson.write(Map.of("when", new Object())))
            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("no member of a JSON document");
        assertThatThrownBy(() -> CanonicalJson.write(Arrays.asList(Float.POSITIVE_INFINITY)))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void a_count_names_how_many_members_a_collection_holds() {
        assertThat(Count.of(List.of("a", "b", "c"))).hasToString("3");
    }

    @Test
    void a_verb_name_is_its_name_on_a_surface() {
        assertThat(Verb.READ.name(true)).isEqualTo(Verb.READ.name(true)).hasToString("documents_read")
            .hasSameHashCodeAs(Verb.READ.name(true)).isNotEqualTo(Verb.READ.name(false));
    }
}
