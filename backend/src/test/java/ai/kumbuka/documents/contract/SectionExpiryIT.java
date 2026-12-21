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
import ai.kumbuka.documents.platform.CallerPermissions;
import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import io.quarkus.test.security.TestSecurity;
import io.restassured.path.json.JsonPath;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import static ai.kumbuka.documents.contract.LifecycleCalls.answered;
import static ai.kumbuka.documents.contract.LifecycleCalls.curate;
import static ai.kumbuka.documents.contract.LifecycleCalls.sectionRow;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The expiry of a section on the read, on REST and on MCP, against the running
 * service and PostgreSQL under the real roles (C22.3; REA-0001 S10, A5; the
 * sections concept, section 13, "Validity and expiry"): a section whose
 * {@code valid_until} lies in the past reads as {@code expired} in the read of
 * the section, with include meta and body, and in the rows of the outline and
 * the full document, while its row keeps the availability a curate stored --
 * the row is compared before and after the reads, so the expiry is shown to be
 * computed and never written; an archived section with a past
 * {@code valid_until} stays archived; before {@code valid_from} the stored
 * availability is read. The window is set through the verb curate, which
 * admits a window in the past. The boundary -- expired at {@code valid_until},
 * not a microsecond before -- needs a clock that stands still and is the
 * module test's ({@code AvailabilityTest}, {@code LifecycleServiceModuleTest}).
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
class SectionExpiryIT {

    private static final String PAST = "2020-01-01T00:00:00Z";
    private static final String FUTURE = "2090-01-01T00:00:00Z";

    @Test
    void a_section_past_its_window_reads_as_expired_and_its_row_is_not_written_on_rest() {
        expired(Surface.REST);
    }

    @Test
    void a_section_past_its_window_reads_as_expired_and_its_row_is_not_written_on_mcp() {
        expired(Surface.MCP);
    }

    private static void expired(Surface surface) {
        String document = "expiry-" + name(surface);
        SectionCalls.document(document);
        String ended = SectionCalls.laid(document, "ended", "Ended", "Body").getString("conflict_token");
        String quiet = SectionCalls.laid(document, "quiet", "Quiet", "Body").getString("conflict_token");
        String archived = SectionCalls.laid(document, "archived", "Archived", "Body").getString("conflict_token");
        String ahead = SectionCalls.laid(document, "ahead", "Ahead", "Body").getString("conflict_token");
        SectionCalls.laid(document, "open", "Open", "Body");
        answered(surface, curate(surface, document + "/ended", ended, Map.of("valid_until", PAST)));
        answered(surface, curate(surface, document + "/quiet", quiet, Map.of("availability", "inactive",
            "valid_until", PAST)));
        answered(surface, curate(surface, document + "/archived", archived, Map.of("availability", "archived",
            "valid_until", PAST)));
        answered(surface, curate(surface, document + "/ahead", ahead, Map.of("availability", "inactive",
            "valid_from", FUTURE)));
        Map<String, String> before = rows(document);
        assertThat(before.get("ended")).as("the store holds what the curate set").startsWith("active|-|");
        assertThat(before.get("quiet")).startsWith("inactive|-|");

        Map<String, String> expected = Map.of("ended", "expired", "quiet", "expired", "archived", "archived",
            "ahead", "inactive", "open", "active");
        for (String include : List.of("meta", "body")) {
            expected.forEach((section, availability) -> assertThat(read(surface, document + "/" + section, include)
                .getString("fields.availability")).as(section + " with include=" + include).isEqualTo(availability));
        }
        for (String include : List.of("outline", "fulldocument")) {
            JsonPath page = OutlineCalls.page(surface, document, include, Optional.empty());
            List<Map<String, Object>> sections = page.getList("fields.sections");
            assertThat(sections).as(include).hasSize(expected.size());
            for (Map<String, Object> row : sections) {
                assertThat(row.get("availability")).as(include + " row " + row.get("slug"))
                    .isEqualTo(expected.get((String) row.get("slug")));
            }
        }

        assertThat(rows(document)).as("no read wrote a row: the expiry is computed").isEqualTo(before);
        assertThat(SectionCalls.count("SELECT count(*) FROM section WHERE availability NOT IN ('active', "
            + "'inactive', 'archived')")).as("no row of the store holds another availability").isZero();
    }

    /** A read of the section path {@code path}, answered and not refused. */
    private static JsonPath read(Surface surface, String path, String include) {
        MoveCalls.Answer answer = MoveCalls.read(surface, path, include, Optional.empty());
        assertThat(answer.refused()).as(answer.raw()).isFalse();
        return answer.body();
    }

    /** The rows of the sections of {@code document}, by their slugs. */
    private static Map<String, String> rows(String document) {
        return Map.of("ended", sectionRow(document, "ended"), "quiet", sectionRow(document, "quiet"),
            "archived", sectionRow(document, "archived"), "ahead", sectionRow(document, "ahead"),
            "open", sectionRow(document, "open"));
    }

    private static String name(Surface surface) {
        return surface.name().toLowerCase(Locale.ROOT);
    }
}
