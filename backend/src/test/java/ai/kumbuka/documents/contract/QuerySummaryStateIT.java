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
import io.restassured.path.json.JsonPath;
import io.restassured.response.Response;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@code derived_summary_state} on both targets of query (the concept of the
 * documents, section 6: the state of a summary is a filterable system property
 * of documents and sections), against the running service and PostgreSQL under
 * the real roles (C22.3), the objects written through the verbs: a section
 * whose summary a derive wrote from its version is {@code present}, and
 * {@code stale} after a write of its body; a section with tag suggestions
 * alone and one with no machine field are {@code absent}; a document with a
 * summary an edit wrote and no machine summary is {@code absent}, and one with
 * a derived summary {@code present} until an edit moves its version, then
 * {@code stale}. The value an object shows is the value of the filter that
 * finds it, on every way in; a value that is none of the three finds nothing
 * with {@code eq} and everything with {@code ne}.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
class QuerySummaryStateIT {

    private static final String DOCUMENT = "query-summary-state";
    private static final String AUTHORED = "query-summary-authored";
    private static final String OF_DOCUMENT = "document/slug eq '" + DOCUMENT + "' and ";
    private static final String OF_BOTH = "slug in ('" + DOCUMENT + "', '" + AUTHORED + "') and ";

    @Test
    void the_state_of_the_machine_summary_follows_derive_write_and_edit_on_both_targets() {
        SectionCalls.document(DOCUMENT);
        for (String section : new String[] {"alpha", "beta", "gamma", "delta"}) {
            SectionCalls.laid(DOCUMENT, section, "Part " + section, "Body of " + section + ".");
        }
        SectionCalls.document(AUTHORED);
        Response authored = SectionCalls.edit(AUTHORED, SectionCalls.head(AUTHORED).getString("conflict_token"),
            Map.of("summary", "A summary a person wrote."));
        assertThat(authored.statusCode()).as(authored.asString()).isEqualTo(200);

        derive(DOCUMENT + "/alpha", "summary", "The alpha part.", 1);
        derive(DOCUMENT + "/beta", "summary", "The beta part.", 1);
        derive(DOCUMENT + "/gamma", "tag_suggestions", List.of("topic:gamma"), 1);
        derive(DOCUMENT, "summary", "The whole document.", 1);
        sections("eq 'present'", List.of("alpha", "beta"));
        documents("eq 'present'", List.of(DOCUMENT));

        String beta = SectionCalls.section(DOCUMENT, "beta").getString("conflict_token");
        Response written = SectionCalls.write(DOCUMENT, "beta", beta, Map.of("body", "The beta part, rewritten."));
        assertThat(written.statusCode()).as(written.asString()).isEqualTo(200);
        sections("eq 'present'", List.of("alpha"));
        sections("eq 'stale'", List.of("beta"));
        sections("eq 'absent'", List.of("delta", "gamma"));
        sections("ne 'absent'", List.of("alpha", "beta"));
        sections("in ('stale', 'absent')", List.of("beta", "delta", "gamma"));
        sections("eq 'gone'", List.of());
        sections("ne 'gone'", List.of("alpha", "beta", "delta", "gamma"));
        documents("eq 'present'", List.of(DOCUMENT));
        documents("eq 'absent'", List.of(AUTHORED));

        Response edited = SectionCalls.edit(DOCUMENT, SectionCalls.head(DOCUMENT).getString("conflict_token"),
            Map.of("title", "The edited document"));
        assertThat(edited.statusCode()).as(edited.asString()).isEqualTo(200);
        documents("eq 'stale'", List.of(DOCUMENT));
        documents("eq 'present'", List.of());
        documents("ne 'stale'", List.of(AUTHORED));
        sections("eq 'present'", List.of("alpha"));
        for (Way way : Way.values()) {
            JsonPath page = QueryCalls.page(way, SectionCalls.SCOPE, "default", Map.of("target", "section", "filter",
                OF_DOCUMENT + "document/derived_summary_state eq 'stale'"));
            assertThat(QueryCalls.sectionPaths(page)).as(way + ": the state of the document under document/")
                .hasSize(4);
        }
        assertThat(SectionCalls.head(AUTHORED).getString("fields.summary")).as("the authored summary stands")
            .isEqualTo("A summary a person wrote.");
        assertThat(SectionCalls.head(DOCUMENT).getBoolean("fields.derived.summary.stale"))
            .as("a read shows the derived summary stale, as the query shows its state").isTrue();
    }

    /** That the sections of the document the filter on their state {@code condition} takes are {@code slugs}. */
    private static void sections(String condition, List<String> slugs) {
        for (Way way : Way.values()) {
            JsonPath page = QueryCalls.page(way, SectionCalls.SCOPE, "default", Map.of("target", "section", "filter",
                OF_DOCUMENT + "derived_summary_state " + condition, "select", "*"));
            assertThat(QueryCalls.sectionPaths(page)).as(way + ": " + condition)
                .containsExactlyElementsOf(slugs.stream().map(slug -> "default/" + DOCUMENT + "/" + slug).toList());
            shows(way, page, condition);
            List<Map<String, Object>> fields = page.getList("objects.fields");
            assertThat(fields).as(way + ": no derived in the complete object of query")
                .allSatisfy(object -> assertThat(object).doesNotContainKey("derived"));
        }
    }

    /** That the two documents the filter on their state {@code condition} takes are {@code slugs}. */
    private static void documents(String condition, List<String> slugs) {
        for (Way way : Way.values()) {
            JsonPath page = QueryCalls.page(way, SectionCalls.SCOPE, "default", Map.of("filter",
                OF_BOTH + "derived_summary_state " + condition));
            assertThat(QueryCalls.paths(page)).as(way + ": " + condition)
                .containsExactlyElementsOf(slugs.stream().map(slug -> "default/" + slug).toList());
            shows(way, page, condition);
        }
    }

    /**
     * That every object of {@code page} shows the state the filter
     * {@code condition} took it by: the value after {@code eq}, none where
     * that value is no state, not the value after {@code ne}, and one of the
     * values after {@code in}.
     */
    private static void shows(Way way, JsonPath page, String condition) {
        List<String> shown = page.getList("objects.fields.derived_summary_state");
        String value = condition.substring(condition.indexOf('\'') + 1, condition.lastIndexOf('\''));
        boolean state = List.of("absent", "present", "stale").contains(value);
        if (condition.startsWith("eq") && !state) {
            assertThat(shown).as(way + ": a value that is no state finds nothing").isEmpty();
        } else if (condition.startsWith("eq")) {
            assertThat(shown).as(way + ": the value shown is the value filtered by").isSubsetOf(value);
        } else if (condition.startsWith("ne")) {
            assertThat(shown).as(way + ": the value shown is not the value filtered out").doesNotContain(value);
        } else if (condition.startsWith("in")) {
            List<String> listed = Pattern.compile("'([^']*)'").matcher(condition).results()
                .map(match -> match.group(1)).toList();
            assertThat(shown).as(way + ": the value shown is one of the values listed").isSubsetOf(listed);
        }
        assertThat(shown).as(way + ": every object shows one of the three").isSubsetOf("absent", "present",
            "stale");
    }

    private static void derive(String path, String name, Object value, long inputVersion) {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put(name, value);
        DeriveCalls.derived(Surface.REST, DeriveCalls.derive(Surface.REST, path, fields, inputVersion));
    }
}
