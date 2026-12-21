/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The computation of the availability on the read (REA-0001 S10, A5; the
 * sections concept, section 13), at fixed times: an active or inactive section
 * expires at its {@code valid_until} and not a microsecond before, the window
 * being half open; an archived section stays archived; a section without a
 * {@code valid_until} never expires.
 */
class AvailabilityTest {

    private static final Instant UNTIL = Instant.parse("2026-12-21T12:00:00.000001Z");
    private static final Instant BEFORE = UNTIL.minus(1, ChronoUnit.MICROS);

    @Test
    void an_active_or_inactive_section_expires_at_its_valid_until_and_not_a_microsecond_before() {
        for (String stored : new String[] {Availability.ACTIVE, Availability.INACTIVE}) {
            assertThat(Availability.at(stored, Optional.of(UNTIL), UNTIL)).as(stored + " at valid_until")
                .isEqualTo(Availability.EXPIRED);
            assertThat(Availability.at(stored, Optional.of(UNTIL), UNTIL.plusSeconds(3600))).as(stored + " after it")
                .isEqualTo(Availability.EXPIRED);
            assertThat(Availability.at(stored, Optional.of(UNTIL), BEFORE)).as(stored + " a microsecond before")
                .isEqualTo(stored);
        }
    }

    @Test
    void an_archived_section_stays_archived_and_a_section_without_an_end_never_expires() {
        assertThat(Availability.at(Availability.ARCHIVED, Optional.of(UNTIL), UNTIL.plusSeconds(1)))
            .isEqualTo(Availability.ARCHIVED);
        assertThat(Availability.at(Availability.ACTIVE, Optional.empty(), Instant.MAX))
            .isEqualTo(Availability.ACTIVE);
    }

    @Test
    void expired_is_no_value_a_curate_stores() {
        assertThat(Availability.STORED).containsExactly("active", "inactive", "archived")
            .doesNotContain(Availability.EXPIRED);
    }
}
