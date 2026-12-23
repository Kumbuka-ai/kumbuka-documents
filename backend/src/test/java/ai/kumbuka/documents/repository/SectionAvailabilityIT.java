/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.repository;

import ai.kumbuka.documents.DatabaseResource;
import ai.kumbuka.documents.WithoutRealm;
import ai.kumbuka.documents.domain.Availability;
import ai.kumbuka.documents.domain.Filter;
import ai.kumbuka.documents.domain.ListedSection;
import ai.kumbuka.documents.domain.PageRequest;
import ai.kumbuka.documents.domain.QueryModel;
import ai.kumbuka.documents.domain.SortKey;
import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import jakarta.inject.Inject;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The availability a filter of sections compares in its statement is the one
 * {@link Availability#at} computes for a read at the same time (REA-0001 S10,
 * A5): over every stored value and the bounds of the validity window -- a
 * window that ends exactly at the time, one that ends a microsecond before,
 * one that ends a microsecond after, none --, an archived section with an
 * ended window among them, for every value a filter can name. The page of
 * sections is read by the repository against PostgreSQL under the runtime
 * role (C22.3), at a time the test chooses, which the service clock does not
 * let a call choose; the expectations stand written out beside the
 * comparison with {@link Availability#at}.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
class SectionAvailabilityIT {

    private static final String SCOPE = "query-availability";
    private static final Instant AT = Instant.parse("2026-12-23T12:00:00.123456Z");
    private static final Map<String, Optional<Instant>> WINDOWS = new LinkedHashMap<>();

    private static String scopeId = "";

    @Inject
    SectionRepository sections;

    @BeforeAll
    static void layDownTheSections() {
        WINDOWS.put("none", Optional.empty());
        WINDOWS.put("equal", Optional.of(AT));
        WINDOWS.put("before", Optional.of(AT.minus(1, ChronoUnit.MICROS)));
        WINDOWS.put("after", Optional.of(AT.plus(1, ChronoUnit.MICROS)));
        scopeId = DatabaseResource.scope(SCOPE);
        DatabaseResource.execute("INSERT INTO documents.document (id, tenant_id, scope_id, folder, slug, title, "
            + "purpose, language, existence, version, conflict_token, created_at, updated_at) SELECT "
            + "gen_random_uuid(), '" + DatabaseResource.TENANT + "', '" + scopeId + "', 'default', 'window', 't', 'p', "
            + "'en', 'live', 1, now(), now(), now() WHERE NOT EXISTS (SELECT 1 FROM documents.document WHERE "
            + "scope_id = '" + scopeId + "')");
        int ordinal = 0;
        for (String stored : Availability.STORED) {
            for (Map.Entry<String, Optional<Instant>> window : WINDOWS.entrySet()) {
                ordinal++;
                DatabaseResource.execute("INSERT INTO documents.section (id, tenant_id, scope_id, document_id, slug, "
                    + "ordinal, title, body, language_effective, availability, valid_until, protected, existence, "
                    + "version, conflict_token, created_at, updated_at) SELECT gen_random_uuid(), d.tenant_id, "
                    + "d.scope_id, d.id, '" + stored + "-" + window.getKey() + "', " + ordinal + ", 't', 'b', 'en', '"
                    + stored + "', " + window.getValue().map(at -> "'" + at + "'").orElse("NULL") + ", false, 'live', "
                    + "1, now(), now(), now() FROM documents.document d WHERE d.scope_id = '" + scopeId
                    + "' AND NOT EXISTS (SELECT 1 FROM documents.section x WHERE x.document_id = d.id AND x.slug = '"
                    + stored + "-" + window.getKey() + "')");
            }
        }
    }

    @Test
    void the_statement_compares_the_availability_availability_at_computes_for_every_value_and_bound() {
        for (String value : List.of("active", "inactive", "archived", "expired")) {
            List<String> expected = Availability.STORED.stream().flatMap(stored -> WINDOWS.entrySet().stream()
                    .filter(window -> Availability.at(stored, window.getValue(), AT).equals(value))
                    .map(window -> stored + "-" + window.getKey()))
                .sorted().toList();
            assertThat(slugs("availability eq '" + value + "'", AT)).as(value).isEqualTo(expected);
        }
        assertThat(slugs("availability eq 'expired'", AT)).as("ended exactly at the time, or a microsecond before")
            .containsExactly("active-before", "active-equal", "inactive-before", "inactive-equal");
        assertThat(slugs("availability eq 'active'", AT)).as("no window, or one that ends a microsecond after")
            .containsExactly("active-after", "active-none");
        assertThat(slugs("availability eq 'archived'", AT)).as("archived stays archived, its window ended or not")
            .containsExactly("archived-after", "archived-before", "archived-equal", "archived-none");
        assertThat(slugs("availability ne 'expired'", AT)).as("no expired section is active")
            .doesNotContain("active-before", "active-equal", "inactive-before", "inactive-equal").hasSize(8);
    }

    @Test
    void a_microsecond_before_the_end_of_its_window_a_section_is_not_yet_expired() {
        Instant before = AT.minus(1, ChronoUnit.MICROS);
        assertThat(slugs("availability eq 'expired'", before)).containsExactly("active-before", "inactive-before");
        for (String stored : Availability.STORED) {
            for (Map.Entry<String, Optional<Instant>> window : WINDOWS.entrySet()) {
                String slug = stored + "-" + window.getKey();
                assertThat(slugs("availability eq '" + Availability.at(stored, window.getValue(), before) + "'",
                    before)).as(slug).contains(slug);
            }
        }
    }

    /** The slugs of the sections of the scope the filter {@code text} takes at {@code now}, by slug. */
    private List<String> slugs(String text, Instant now) {
        Filter filter = (Filter) QueryModel.parse(text, QueryModel.Target.SECTION);
        return sections.page(UUID.fromString(scopeId), Optional.of("default"), new PageRequest(200, SortKey.SLUG,
                false, Optional.empty()), FilterClause.ofSections(filter, now)).stream().map(ListedSection::slug)
            .sorted().toList();
    }
}
