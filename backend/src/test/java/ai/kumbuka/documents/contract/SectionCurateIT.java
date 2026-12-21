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
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static ai.kumbuka.documents.contract.LifecycleCalls.answered;
import static ai.kumbuka.documents.contract.LifecycleCalls.curate;
import static ai.kumbuka.documents.contract.LifecycleCalls.sectionRow;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The curate of a section on REST and on MCP, against the running service and
 * PostgreSQL under the real roles, with the platform's read contract staged
 * (C22.3; REA-0001 S10): the availability active, inactive and archived and
 * back, archiving and unarchiving among them; the validity window set and
 * cleared with {@code null}; the version standing while the time and the
 * token move; a curate that changes nothing moving nothing; the refusals of
 * the form -- {@code expired} and an unknown availability, a window that is
 * not half open, no member at all -- and of the state -- a protected section,
 * a section of a document in the trash --, each with the row of the section
 * compared before and after, so that a refusal is shown to have written
 * nothing.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
class SectionCurateIT {

    private static final String FROM = "2090-01-01T00:00:00Z";
    private static final String UNTIL = "2090-06-30T12:30:00.123456Z";

    @Test
    void a_curate_sets_the_availability_and_back_and_moves_the_time_and_the_token_and_not_the_version_on_rest() {
        availability(Surface.REST);
    }

    @Test
    void a_curate_sets_the_availability_and_back_and_moves_the_time_and_the_token_and_not_the_version_on_mcp() {
        availability(Surface.MCP);
    }

    private static void availability(Surface surface) {
        String document = "curate-availability-" + name(surface);
        SectionCalls.document(document);
        String token = SectionCalls.laid(document, "intro", "Intro", "Body").getString("conflict_token");
        String documentRow = LifecycleCalls.documentRow(document);

        for (String availability : List.of("inactive", "archived", "active")) {
            String before = sectionRow(document, "intro");
            MoveCalls.Answer curated = answered(surface, curate(surface, document + "/intro", token,
                Map.of("availability", availability)));
            assertThat(curated.body().getString("address")).as("the answer is the section")
                .isEqualTo(MoveCalls.address(document + "/intro"));
            assertThat(curated.body().getString("fields.availability")).isEqualTo(availability);
            assertThat(curated.body().getLong("fields.version")).as("the version counts the content").isEqualTo(1);
            assertThat(curated.body().getString("conflict_token")).as("the token moves").isNotEqualTo(token);
            assertThat(curated.body().getMap("fields")).as("meta, without the body").doesNotContainKey("body");
            String after = sectionRow(document, "intro");
            assertThat(after).as("the row of the section changed").isNotEqualTo(before)
                .startsWith(availability + "|-|-|false|live|1|");
            assertThat(SectionCalls.section(document, "intro").getString("conflict_token"))
                .isEqualTo(curated.body().getString("conflict_token"));
            token = curated.body().getString("conflict_token");
        }
        assertThat(LifecycleCalls.documentRow(document)).as("the document is not touched").isEqualTo(documentRow);
    }

    @Test
    void a_curate_sets_the_validity_window_and_clears_it_with_null_on_rest() {
        window(Surface.REST);
    }

    @Test
    void a_curate_sets_the_validity_window_and_clears_it_with_null_on_mcp() {
        window(Surface.MCP);
    }

    private static void window(Surface surface) {
        String document = "curate-window-" + name(surface);
        SectionCalls.document(document);
        String token = SectionCalls.laid(document, "intro", "Intro", "Body").getString("conflict_token");

        MoveCalls.Answer set = answered(surface, curate(surface, document + "/intro", token,
            Map.of("valid_from", FROM, "valid_until", UNTIL)));
        assertThat(set.body().getString("fields.valid_from")).isEqualTo(FROM);
        assertThat(set.body().getString("fields.valid_until")).isEqualTo(UNTIL);
        assertThat(set.body().getString("fields.availability")).as("the window lies ahead").isEqualTo("active");
        assertThat(set.body().getLong("fields.version")).isEqualTo(1);
        assertThat(SectionCalls.count("SELECT count(*) FROM section s JOIN document d ON d.id = s.document_id WHERE "
            + "d.slug = '" + document + "' AND s.valid_from = '" + FROM + "' AND s.valid_until = '" + UNTIL + "'"))
            .as("the window is stored to the microsecond").isEqualTo(1);

        Map<String, Object> clearFrom = new HashMap<>();
        clearFrom.put("valid_from", null);
        MoveCalls.Answer cleared = answered(surface, curate(surface, document + "/intro",
            set.body().getString("conflict_token"), clearFrom));
        assertThat(cleared.body().getMap("fields")).as("a cleared limit is absent (C7.2)")
            .doesNotContainKey("valid_from").containsEntry("valid_until", UNTIL);
        assertThat(cleared.body().getString("conflict_token")).isNotEqualTo(set.body().getString("conflict_token"));

        Map<String, Object> clearUntil = new HashMap<>();
        clearUntil.put("valid_until", null);
        clearUntil.put("availability", null);
        MoveCalls.Answer clearedBoth = answered(surface, curate(surface, document + "/intro",
            cleared.body().getString("conflict_token"), clearUntil));
        assertThat(clearedBoth.body().getMap("fields")).doesNotContainKeys("valid_from", "valid_until")
            .containsEntry("availability", "active");
        assertThat(sectionRow(document, "intro")).startsWith("active|-|-|false|live|1|");
    }

    @Test
    void a_curate_that_changes_nothing_moves_nothing_on_rest() {
        unchanged(Surface.REST);
    }

    @Test
    void a_curate_that_changes_nothing_moves_nothing_on_mcp() {
        unchanged(Surface.MCP);
    }

    private static void unchanged(Surface surface) {
        String document = "curate-unchanged-" + name(surface);
        SectionCalls.document(document);
        String token = SectionCalls.laid(document, "intro", "Intro", "Body").getString("conflict_token");
        Map<String, Object> standing = new HashMap<>();
        standing.put("availability", "active");
        standing.put("valid_from", null);
        standing.put("valid_until", null);
        String before = sectionRow(document, "intro");

        MoveCalls.Answer curated = answered(surface, curate(surface, document + "/intro", token, standing));

        assertThat(curated.body().getString("conflict_token")).as("the token stays").isEqualTo(token);
        assertThat(sectionRow(document, "intro")).as("the row stays as it is").isEqualTo(before);
    }

    @Test
    void a_curate_outside_the_form_is_refused_and_writes_nothing_on_rest() {
        form(Surface.REST);
    }

    @Test
    void a_curate_outside_the_form_is_refused_and_writes_nothing_on_mcp() {
        form(Surface.MCP);
    }

    private static void form(Surface surface) {
        String document = "curate-form-" + name(surface);
        SectionCalls.document(document);
        String token = SectionCalls.laid(document, "intro", "Intro", "Body").getString("conflict_token");
        String path = document + "/intro";
        String before = sectionRow(document, "intro");

        for (Object availability : List.of("expired", "deleted", "ACTIVE", 1)) {
            invalid(surface, curate(surface, path, token, Map.of("availability", availability)),
                List.of("fields.availability"));
        }
        for (Object time : List.of("2027-01-01", "2027-01-01T00:00:00+01:00", "tomorrow",
                "2027-01-01T00:00:00.000000001Z", 7)) {
            invalid(surface, curate(surface, path, token, Map.of("valid_from", time)), List.of("fields.valid_from"));
        }
        List<String> window = List.of("fields.valid_from", "fields.valid_until");
        invalid(surface, curate(surface, path, token, Map.of("valid_from", FROM, "valid_until", FROM)), window);
        invalid(surface, curate(surface, path, token, Map.of("valid_from", UNTIL, "valid_until", FROM)), window);
        for (Map<String, Object> empty : List.of(Map.<String, Object>of(), nullAvailability())) {
            MoveCalls.Answer missing = curate(surface, path, token, empty);
            MoveCalls.refused(surface, missing, "ARGUMENT_MISSING", 400);
            assertThat(missing.body().getList("data.offenders")).containsExactly("fields");
        }
        MoveCalls.Answer unknown = curate(surface, path, token, Map.of("title", "t"));
        MoveCalls.refused(surface, unknown, "ARGUMENT_UNKNOWN", 400);

        assertThat(sectionRow(document, "intro")).as("no refused curate wrote anything").isEqualTo(before);
    }

    @Test
    void a_limit_sent_alone_that_breaks_the_window_that_stands_is_refused_and_writes_nothing_on_rest() {
        standingWindow(Surface.REST);
    }

    @Test
    void a_limit_sent_alone_that_breaks_the_window_that_stands_is_refused_and_writes_nothing_on_mcp() {
        standingWindow(Surface.MCP);
    }

    private static void standingWindow(Surface surface) {
        String document = "curate-standing-" + name(surface);
        SectionCalls.document(document);
        String token = SectionCalls.laid(document, "intro", "Intro", "Body").getString("conflict_token");
        String path = document + "/intro";
        token = answered(surface, curate(surface, path, token, Map.of("valid_from", FROM, "valid_until", UNTIL)))
            .body().getString("conflict_token");
        String before = sectionRow(document, "intro");

        List<String> window = List.of("fields.valid_from", "fields.valid_until");
        invalid(surface, curate(surface, path, token, Map.of("valid_until", FROM)), window);
        invalid(surface, curate(surface, path, token, Map.of("valid_from", UNTIL)), window);

        assertThat(sectionRow(document, "intro")).as("the window stands as it was").isEqualTo(before);
    }

    @Test
    void a_protected_section_and_a_section_of_a_document_in_the_trash_take_no_curate_and_an_archived_one_does_on_rest() {
        state(Surface.REST);
    }

    @Test
    void a_protected_section_and_a_section_of_a_document_in_the_trash_take_no_curate_and_an_archived_one_does_on_mcp() {
        state(Surface.MCP);
    }

    private static void state(Surface surface) {
        String document = "curate-state-" + name(surface);
        SectionCalls.document(document);
        String token = SectionCalls.laid(document, "intro", "Intro", "Body").getString("conflict_token");
        String path = document + "/intro";

        SectionCalls.freeze(document, "intro", "protected = true");
        String guarded = sectionRow(document, "intro");
        transition(surface, curate(surface, path, token, Map.of("availability", "inactive")));
        assertThat(sectionRow(document, "intro")).as("the protected section is untouched").isEqualTo(guarded);

        SectionCalls.freeze(document, "intro", "protected = false, availability = 'archived'");
        MoveCalls.Answer unarchived = answered(surface, curate(surface, path, token,
            Map.of("availability", "active")));
        assertThat(unarchived.body().getString("fields.availability")).as("unarchiving is curating")
            .isEqualTo("active");
        token = unarchived.body().getString("conflict_token");

        SectionCalls.trash(document);
        String trashed = sectionRow(document, "intro");
        transition(surface, curate(surface, path, token, Map.of("availability", "inactive")));
        assertThat(sectionRow(document, "intro")).as("the section of the document in the trash is untouched")
            .isEqualTo(trashed);
    }

    /** That {@code answer} refuses the curate with {@code ARGUMENT_INVALID} naming {@code offenders}. */
    private static void invalid(Surface surface, MoveCalls.Answer answer, List<String> offenders) {
        MoveCalls.refused(surface, answer, "ARGUMENT_INVALID", 400);
        assertThat(answer.body().getList("data.offenders")).as(answer.raw()).containsExactlyElementsOf(offenders);
    }

    /** That {@code answer} refuses the curate with {@code TRANSITION_REFUSED}, naming the call. */
    private static void transition(Surface surface, MoveCalls.Answer answer) {
        MoveCalls.refused(surface, answer, "TRANSITION_REFUSED", 409);
        assertThat(answer.body().getString("data.attempted")).as(answer.raw())
            .isEqualTo(surface == Surface.REST ? "curate" : "documents_curate");
    }

    /** A {@code fields} whose one member is a {@code null} availability, which is one left out (C7.4). */
    private static Map<String, Object> nullAvailability() {
        Map<String, Object> fields = new HashMap<>();
        fields.put("availability", null);
        return fields;
    }

    private static String name(Surface surface) {
        return surface.name().toLowerCase(Locale.ROOT);
    }
}
