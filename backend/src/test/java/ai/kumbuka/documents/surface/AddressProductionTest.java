/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.surface;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The one production of an address of ADR-0009, for the schemes of the other
 * services a body names: a scope, a selector and at least one id segment, each
 * in its grammar, and nothing after the last segment.
 */
class AddressProductionTest {

    @Test
    void the_known_schemes_are_this_service_and_the_three_that_hold_content() {
        assertThat(AddressProduction.KNOWN_SCHEMES).containsExactly("documents", "memory", "worklist", "dispatch");
    }

    @Test
    void a_scope_a_selector_and_one_or_more_id_segments_are_accepted() {
        assertThat(AddressProduction.accepts("example/thing/1")).isTrue();
        assertThat(AddressProduction.accepts("example/thing/1/2.b_C~d-E")).isTrue();
        assertThat(AddressProduction.accepts("ex-ample/th_ing-2/A")).isTrue();
    }

    @Test
    void two_parts_an_empty_segment_a_slash_at_the_end_and_upper_case_in_scope_or_selector_are_refused() {
        assertThat(AddressProduction.accepts("example/thing")).as("two parts").isFalse();
        assertThat(AddressProduction.accepts("example/thing/")).as("a slash at the end").isFalse();
        assertThat(AddressProduction.accepts("example/thing//1")).as("an empty id segment").isFalse();
        assertThat(AddressProduction.accepts("Example/thing/1")).as("a scope in upper case").isFalse();
        assertThat(AddressProduction.accepts("example/Thing/1")).as("a selector in upper case").isFalse();
        assertThat(AddressProduction.accepts("example/1thing/1")).as("a selector after a digit").isFalse();
        assertThat(AddressProduction.accepts("-example/thing/1")).as("a scope that is no domain label").isFalse();
        assertThat(AddressProduction.accepts("e".repeat(64) + "/thing/1")).as("a scope of 64").isFalse();
        assertThat(AddressProduction.accepts("example/" + "t".repeat(64) + "/1")).as("a selector of 64").isFalse();
        assertThat(AddressProduction.accepts("example/" + "t".repeat(63) + "/1")).as("a selector of 63").isTrue();
        assertThat(AddressProduction.accepts("example/thing/1%20")).as("a character outside an id").isFalse();
    }
}
