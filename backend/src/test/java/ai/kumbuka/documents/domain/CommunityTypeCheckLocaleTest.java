/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The stored and the answer forms of the community type check are written in
 * ASCII digits whatever the default format locale of the JVM: under a locale
 * whose digits are not ASCII ({@code ar-EG-u-nu-arab}), set as the default of
 * {@link Locale.Category#FORMAT} for the test and restored after it, a
 * datetime, a time and a duration with a fraction of a second take the forms
 * written out here (DEC-0060 C6, C13).
 */
class CommunityTypeCheckLocaleTest {

    private final CommunityTypeCheck check = new CommunityTypeCheck(new CommunityTypeCatalogue(), text -> Optional.empty());

    @Test
    void the_stored_and_the_answer_forms_are_ascii_under_a_locale_with_other_digits() {
        Locale format = Locale.getDefault(Locale.Category.FORMAT);
        Locale.setDefault(Locale.Category.FORMAT, Locale.forLanguageTag("ar-EG-u-nu-arab"));
        try {
            assertThat(String.format("%d", 5)).as("the locale formats with digits other than ASCII")
                .isNotEqualTo("5");
            assertThat(check.stored(member("datetime"), "2026-12-20T10:18:00.5+01:00"))
                .containsExactly("2026-12-20T09:18:00.500Z");
            assertThat(check.stored(member("time"), "12:00:00.5")).containsExactly("12:00:00.500");
            assertThat(check.stored(member("duration"), "PT1.05S")).containsExactly("1050");
            assertThat(check.answered(member("duration"), List.of("1050"))).isEqualTo("PT1.05S");
            assertThat(check.answered(member("duration"), List.of("86400500"))).isEqualTo("P1DT0.5S");
        } finally {
            Locale.setDefault(Locale.Category.FORMAT, format);
        }
    }

    private static Membership member(String type) {
        return new Membership(UUID.fromString("00000000-0000-4000-8000-0000000000e1"), "f", type, false, false,
            FieldDeclaration.CALLER, List.of());
    }
}
