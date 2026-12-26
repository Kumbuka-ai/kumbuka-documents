/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.surface;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The bound of a unit counts its closing bytes too (REA-0001 S13): for both
 * forms of the end of a unit -- without a section, {@code ,"sections":[]}},
 * and after at least one section, {@code ]}} -- a unit of exactly its bound
 * in bytes is written and ends within it, and a unit one byte longer, which
 * passes the bound only with its closing bytes, ends outside it. The texts
 * and their lengths are written here from the canonical form of the unit.
 */
class CanonicalUnitTest {

    /** {@code {"n":"x","sections":[]}}: 23 bytes. */
    private static final String WITHOUT_SECTION = "{\"n\":\"x\",\"sections\":[]}";

    /** {@code {"n":"x","sections":[{"a":"1"}]}}: 32 bytes, 30 before its closing bytes. */
    private static final String WITH_SECTION = "{\"n\":\"x\",\"sections\":[{\"a\":\"1\"}]}";

    @Test
    void a_unit_without_a_section_of_exactly_its_bound_ends_within_it_and_one_byte_more_does_not() throws IOException {
        assertThat(WITHOUT_SECTION.getBytes(StandardCharsets.UTF_8)).hasSize(23);

        Ended exact = withoutSection(23);
        Ended over = withoutSection(22);

        assertThat(exact.within()).as("23 bytes, a bound of 23").isTrue();
        assertThat(exact.unit().oversize()).isFalse();
        assertThat(exact.text()).isEqualTo(WITHOUT_SECTION);
        assertThat(over.begun()).as("the head of 8 bytes is within 22").isTrue();
        assertThat(over.within()).as("the closing bytes pass the bound of 22").isFalse();
        assertThat(over.unit().oversize()).isTrue();
    }

    @Test
    void a_unit_with_a_section_of_exactly_its_bound_ends_within_it_and_one_byte_more_does_not() throws IOException {
        assertThat(WITH_SECTION.getBytes(StandardCharsets.UTF_8)).hasSize(32);

        Ended exact = withSection(32);
        Ended over = withSection(31);

        assertThat(exact.within()).as("32 bytes, a bound of 32").isTrue();
        assertThat(exact.text()).isEqualTo(WITH_SECTION);
        assertThat(over.sectioned()).as("30 bytes before the closing bytes are within 31").isTrue();
        assertThat(over.within()).as("the closing ]} pass the bound of 31").isFalse();
        assertThat(over.unit().oversize()).isTrue();
    }

    private static Ended withoutSection(long maximum) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        CanonicalUnit unit = new CanonicalUnit(entries(out), maximum, () -> false);
        boolean begun = unit.begin("documents://probe/default/x", "default/x.json", Map.of("n", "x"));
        unit.proceed();
        boolean within = unit.end();
        return new Ended(unit, begun, true, within, out.toString(StandardCharsets.UTF_8));
    }

    private static Ended withSection(long maximum) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        CanonicalUnit unit = new CanonicalUnit(entries(out), maximum, () -> false);
        boolean begun = unit.begin("documents://probe/default/x", "default/x.json", Map.of("n", "x"));
        unit.proceed();
        boolean sectioned = unit.section(Map.of("a", "1"));
        boolean within = unit.end();
        return new Ended(unit, begun, sectioned, within, out.toString(StandardCharsets.UTF_8));
    }

    private static CanonicalUnit.Entries entries(OutputStream out) {
        return new CanonicalUnit.Entries() {
            @Override
            public OutputStream open(String entry) {
                return out;
            }

            @Override
            public void close() {
                // the test reads the bytes from the stream
            }
        };
    }

    /** How a unit ended: its writer, whether it began and wrote its section within the bound, and its end. */
    private record Ended(CanonicalUnit unit, boolean begun, boolean sectioned, boolean within, String text) {
    }
}
