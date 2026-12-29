/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.contract;

import ai.kumbuka.documents.DatabaseResource;
import ai.kumbuka.documents.WithoutRealm;
import ai.kumbuka.documents.contract.OutlineCalls.Surface;
import ai.kumbuka.documents.contract.QueryCalls.Way;
import ai.kumbuka.documents.platform.CallerPermissions;
import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import org.jboss.logmanager.ExtLogRecord;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.logging.SimpleFormatter;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A stored element of a date or a datetime in the year 0000 -- a date the
 * type check takes as sent ({@code 0000-01-01}), a datetime of that year
 * laid into the store past the service -- breaks no filter on its field and
 * shows nowhere: against the running service and PostgreSQL, a predicate on
 * a value within the range of the service compares every element by its
 * time, the element of the year 0000 before every element of the year 1, at
 * the target {@code document}, at the target {@code section} under
 * {@code values/} and under {@code document/values/}, as a single value, in a
 * list after {@code in}, and in {@code any} and {@code all} over a field that
 * is {@code many}, with {@code count}; on every way in. No answer and no log
 * line of these calls holds the stored text of such an element. The expected
 * matches are written out here.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
@OidcSecurity(claims = @Claim(key = "azp", value = WithoutRealm.CONSOLE))
class QueryValueYearZeroIT {

    private static final String SCOPE = "query-values-year-zero";
    private static final String FOLDER = "ledger";
    private static final String DECLARATION = "{\"day\":{\"type\":\"date\"},\"days\":{\"type\":\"date\",\"many\":true},"
        + "\"at\":{\"type\":\"datetime\"},\"ats\":{\"type\":\"datetime\",\"many\":true}}";
    private static final String SECTION = "{\"title\":\"S\",\"body\":\"B\"}";
    /** The stored datetimes of the year 0000, laid past the service, which no answer or log line may show. */
    private static final String ZERO_AT = "0000-12-31T23:00:00.000Z";
    private static final String ZERO_ATS = "0000-06-01T00:00:00.000Z";

    private static boolean laid;

    private final List<String> lines = new CopyOnWriteArrayList<>();
    private final Handler catcher = new Handler() {
        private final SimpleFormatter format = new SimpleFormatter();

        @Override
        public void publish(LogRecord line) {
            String message = line instanceof ExtLogRecord formatted ? formatted.getFormattedMessage()
                : format.formatMessage(line);
            lines.add(message + " " + Arrays.toString(line.getParameters()) + (line.getThrown() == null ? ""
                : " " + line.getThrown()));
        }

        @Override
        public void flush() {
            // every line is held as it comes
        }

        @Override
        public void close() {
            // nothing to release
        }
    };

    /**
     * Declares the folder, lays down the documents zero and recent, each with
     * a section of the same values, and moves the datetimes of zero and of its
     * section into the year 0000 past the service. Once.
     */
    private static synchronized void ready() {
        if (laid) {
            return;
        }
        String scopeId = DatabaseResource.scope(SCOPE);
        ValueCalls.declared(SCOPE, FOLDER, DECLARATION);
        String zero = "{\"day\":\"0000-01-01\",\"days\":[\"0000-06-01\",\"2026-01-01\"],"
            + "\"at\":\"2026-01-01T00:00:00Z\",\"ats\":[\"2026-01-01T00:00:00Z\",\"2026-02-01T00:00:00Z\"]}";
        String recent = "{\"day\":\"2026-06-01\",\"days\":[\"2026-06-01\"],\"at\":\"2026-06-01T00:00:00Z\","
            + "\"ats\":[\"2026-06-01T00:00:00Z\"]}";
        ValueCalls.created(Surface.REST, SCOPE, FOLDER, "zero", zero);
        ValueCalls.written(Surface.REST, SCOPE, FOLDER, "zero", "mirror", null, SECTION, zero);
        ValueCalls.created(Surface.REST, SCOPE, FOLDER, "recent", recent);
        ValueCalls.written(Surface.REST, SCOPE, FOLDER, "recent", "mirror", null, SECTION, recent);
        String document = "(SELECT id FROM documents.document WHERE scope_id = '" + scopeId + "' AND slug = 'zero')";
        String section = "(SELECT id FROM documents.section WHERE document_id = " + document + ")";
        for (String owner : List.of("document_id = " + document, "section_id = " + section)) {
            DatabaseResource.execute(planted(scopeId, owner, "at", ZERO_AT), planted(scopeId, owner, "ats", ZERO_ATS));
        }
        laid = true;
    }

    /** Sets the element at position 0 of the field {@code field} of the owner {@code owner} to {@code stored}. */
    private static String planted(String scopeId, String owner, String field, String stored) {
        return "UPDATE documents.field_value_item SET value = '" + stored + "' WHERE position = 0 AND field_value_id "
            + "IN (SELECT v.id FROM documents.field_value v JOIN documents.field_definition d ON d.id = "
            + "v.field_definition_id WHERE v.scope_id = '" + scopeId + "' AND d.name = '" + field + "' AND v."
            + owner + ")";
    }

    @BeforeEach
    void catchTheLines() {
        catcher.setLevel(Level.ALL);
        Logger.getLogger("").addHandler(catcher);
    }

    @AfterEach
    void release() {
        Logger.getLogger("").removeHandler(catcher);
        assertThat(lines).as("no log line holds the stored text of the year 0000")
            .noneMatch(line -> line.contains("0000-01-01") || line.contains("0000-06-01") || line.contains(ZERO_AT));
    }

    /** Every predicate of this test with the documents it takes, by slug in their order, written out. */
    private static Map<String, String> expected() {
        Map<String, String> expected = new LinkedHashMap<>();
        expected.put("values/day eq 2026-06-01", "recent");
        expected.put("values/day ne 2026-06-01", "zero");
        expected.put("values/day lt 0001-01-01", "zero");
        expected.put("values/day ge 2026-01-01", "recent");
        expected.put("values/day in (2026-06-01, 2025-01-01)", "recent");
        expected.put("not (values/day gt 2000-01-01)", "zero");
        expected.put("values/days/any(v: v eq 2026-01-01)", "zero");
        expected.put("values/days/any(v: v in (2026-06-01))", "recent");
        expected.put("values/days/all(v: v in (2026-06-01))", "recent");
        expected.put("values/at eq 2026-06-01T02:00:00+02:00", "recent");
        expected.put("values/at ne 2026-06-01T00:00:00Z", "zero");
        expected.put("values/at lt 0001-01-01T00:00:00Z", "zero");
        expected.put("values/at gt 2026-01-01T00:00:00Z", "recent");
        expected.put("values/at in (2026-06-01T00:00:00Z)", "recent");
        expected.put("values/ats/any(v: v eq 2026-02-01T00:00:00Z)", "zero");
        expected.put("values/ats/any(v: v eq 2026-06-01T00:00:00Z)", "recent");
        expected.put("values/ats/all(v: v in (2026-06-01T00:00:00Z))", "recent");
        return expected;
    }

    @Test
    void a_stored_element_of_the_year_0000_is_compared_by_its_time_at_both_targets_on_every_way_in() {
        ready();
        expected().forEach((filter, slugs) -> {
            for (Way way : Way.values()) {
                MoveCalls.Answer documents = QueryCalls.query(way, SCOPE, FOLDER, Map.of("filter", filter,
                    "count", true));
                assertThat(documents.raw()).as(way + ": " + filter).doesNotContain("0000-");
                assertThat(documents.refused()).as(way + ": " + filter + ": " + documents.raw()).isFalse();
                assertThat(QueryCalls.paths(documents.body())).as(way + ": " + filter)
                    .containsExactly(FOLDER + "/" + slugs);
                assertThat(documents.body().getLong("count")).as(way + ": " + filter).isEqualTo(1L);
                String navigated = filter.replaceAll("(?<![\\w-])values/", "document/values/");
                for (String sectionFilter : List.of(filter, navigated)) {
                    MoveCalls.Answer sections = QueryCalls.query(way, SCOPE, FOLDER, Map.of("target", "section",
                        "filter", sectionFilter));
                    assertThat(sections.refused()).as(way + ": " + sectionFilter + ": " + sections.raw()).isFalse();
                    assertThat(sections.raw()).as(way + ": " + sectionFilter).doesNotContain("0000-");
                    assertThat(QueryCalls.sectionPaths(sections.body())).as(way + ": " + sectionFilter)
                        .containsExactly(FOLDER + "/" + slugs + "/mirror");
                }
            }
        });
    }
}
