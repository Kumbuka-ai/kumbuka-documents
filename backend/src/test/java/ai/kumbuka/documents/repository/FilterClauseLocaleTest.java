/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.repository;

import ai.kumbuka.documents.domain.Filter;
import ai.kumbuka.documents.domain.QueryField;
import ai.kumbuka.documents.domain.QueryModel;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The literal of a datetime and of a date is written in ASCII digits whatever
 * the default format locale of the JVM: under a locale whose digits are not
 * ASCII ({@code ar-EG-u-nu-arab}), set as the default of
 * {@link Locale.Category#FORMAT} for the test and restored after it, an exact
 * millisecond, a remainder beyond the millisecond and a date take the forms
 * written out here, the forms the stored elements are compared with.
 */
class FilterClauseLocaleTest {

    private static final List<QueryField> FIELDS = List.of(
        new QueryField(UUID.fromString("00000000-0000-4000-8000-0000000000d1"), "at", "datetime", false),
        new QueryField(UUID.fromString("00000000-0000-4000-8000-0000000000d2"), "day", "date", false),
        new QueryField(UUID.fromString("00000000-0000-4000-8000-0000000000d3"), "clock", "time", false));

    @Test
    void the_literal_of_a_datetime_and_a_date_is_ascii_under_a_locale_with_other_digits() {
        Locale format = Locale.getDefault(Locale.Category.FORMAT);
        Locale.setDefault(Locale.Category.FORMAT, Locale.forLanguageTag("ar-EG-u-nu-arab"));
        try {
            assertThat(String.format("%d", 5)).as("the locale formats with digits other than ASCII")
                .isNotEqualTo("5");
            assertThat(parameter("values/at eq 2026-12-20T09:18:00.123Z")).as("an exact millisecond")
                .isEqualTo("2026-12-20T09:18:00.123");
            assertThat(parameter("values/at gt 2026-12-20T09:18:00.1230456Z")).as("a remainder beyond it")
                .isEqualTo("2026-12-20T09:18:00.1230456");
            assertThat(parameter("values/at eq 2026-12-20T09:18:00Z")).isEqualTo("2026-12-20T09:18:00.000");
            assertThat(parameter("values/day eq 2026-12-20")).isEqualTo("2026-12-20");
            assertThat(parameter("values/clock eq 12:00:00.000000001")).isEqualTo("12:00:00.000000001");
            assertThat(parameter("values/clock eq 12:00:00")).isEqualTo("12:00:00.000");
        } finally {
            Locale.setDefault(Locale.Category.FORMAT, format);
        }
    }

    /** The parameter the literal of {@code text} is bound as. */
    private static Object parameter(String text) {
        Filter filter = ((Filter) QueryModel.parseQuery(text, QueryModel.Target.DOCUMENT)).against(FIELDS);
        Map<String, Object> parameters = FilterClause.of(filter).parameters();
        return parameters.get("f0");
    }
}
