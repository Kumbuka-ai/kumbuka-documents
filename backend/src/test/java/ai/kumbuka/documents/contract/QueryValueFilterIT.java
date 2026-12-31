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
import io.restassured.path.json.JsonPath;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The filter of query by the values of declared fields (DEC-0060 C9, C12;
 * the concept of the documents, section 6), against the running service and
 * PostgreSQL under the real roles (C22.3), on {@code GET}, on
 * {@code POST .../$query} and on the tool: every type with every operator it
 * takes, a predicate that takes objects and one that takes none; numbers
 * compared as exact decimals ({@code 10 gt 9}, {@code -1 lt 0},
 * {@code 1.50 eq 1.5}, twenty digits of a fraction), durations by their
 * milliseconds ({@code PT2H gt PT90M}, and {@code PT90M ge PT10M}, which a
 * comparison of texts would miss), a datetime sent with an offset as the same
 * instant; {@code any} and {@code all} on a field that is {@code many}, on a
 * list, an empty list and a field never written; {@code eq null} and
 * {@code ne null} on a field never written and one removed with {@code null};
 * a field the version in force withdrew, which finds the value standing on a
 * document of the earlier version; a value of a choice a later version
 * removed; the predicates combined with each other and with the system fields
 * by {@code and}, {@code or} and {@code not}; {@code count} with a predicate on
 * a value; and paging over several pages with one. For the target
 * {@code section} the same predicates take the sections that carry the same
 * values, and {@code document/values/<field>} takes them by the values of
 * their documents; a section is taken by its own value and never by that of
 * its document, which it does not inherit. The documents and their sections
 * are laid down through the service, with values whose expected matches are
 * written out here.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
@OidcSecurity(claims = @Claim(key = "azp", value = WithoutRealm.CONSOLE))
class QueryValueFilterIT {

    private static final String SCOPE = "query-values";
    private static final String OWN = "query-values-own";
    private static final String FOLDER = "ledger";
    private static final String LINK_A = "documents://query-values/ledger/target-a";
    private static final String LINK_B = "documents://query-values/ledger/target-b";
    private static final String COMMON = "\"flag\":{\"type\":\"boolean\"},\"amount\":{\"type\":\"number\"},"
        + "\"day\":{\"type\":\"date\"},\"at\":{\"type\":\"datetime\"},\"clock\":{\"type\":\"time\"},"
        + "\"span\":{\"type\":\"duration\"},\"note\":{\"type\":\"text\"},\"link\":{\"type\":\"ref\"},"
        + "\"secret\":{\"type\":\"secret_ref\"},\"labels\":{\"type\":\"text\",\"many\":true},"
        + "\"scores\":{\"type\":\"number\",\"many\":true}";
    private static final String FIRST = "{" + COMMON + ",\"level\":{\"type\":\"choice\",\"choices\":[{\"name\":"
        + "\"open\"},{\"name\":\"closed\"},{\"name\":\"gone\"}]},\"old\":{\"type\":\"text\"}}";
    private static final String SECOND = "{" + COMMON + ",\"level\":{\"type\":\"choice\",\"choices\":[{\"name\":"
        + "\"open\"},{\"name\":\"closed\"}]}}";
    private static final Map<String, String> VALUES = new LinkedHashMap<>();
    private static final String ALL = "alpha bravo charlie delta echo foxtrot";
    private static final String SECTION = "{\"title\":\"S\",\"body\":\"B\"}";

    private static boolean laid;

    static {
        VALUES.put("alpha", "{\"flag\":true,\"amount\":10,\"day\":\"2026-01-10\",\"at\":\"2026-06-01T12:00:00+02:00\","
            + "\"clock\":\"08:30:00\",\"span\":\"PT2H\",\"note\":\"Alpha note\",\"level\":\"open\",\"link\":\""
            + LINK_A + "\",\"secret\":\"vault:a\",\"labels\":[\"red\",\"blue\"],\"scores\":[1.5,2],\"old\":\"kept\"}");
        VALUES.put("bravo", "{\"flag\":false,\"amount\":9,\"day\":\"2026-02-01\",\"at\":\"2026-06-01T09:00:00Z\","
            + "\"clock\":\"17:45:00\",\"span\":\"PT90M\",\"note\":\"Bravo 50%_x\",\"level\":\"gone\",\"link\":\""
            + LINK_B + "\",\"secret\":\"vault:b\",\"labels\":[],\"scores\":[10]}");
        VALUES.put("charlie", "{\"amount\":1.50}");
        VALUES.put("delta", "{\"amount\":-1,\"note\":\"removed later\"}");
        VALUES.put("echo", "{\"amount\":0.12345678901234567890}");
    }

    /**
     * Declares the folder with its first version, lays down the five
     * documents of that version and a section of each with the same values,
     * removes the note of delta and of its section with {@code null}, declares
     * the second version -- {@code old} withdrawn, the choice {@code gone}
     * removed -- and lays down foxtrot under it with its section; and in a
     * scope of its own two documents whose sections carry values other than
     * their documents. Once.
     */
    private static synchronized void ready() {
        if (laid) {
            return;
        }
        DatabaseResource.scope(SCOPE);
        ValueCalls.declared(SCOPE, FOLDER, FIRST);
        VALUES.forEach((slug, values) -> {
            MoveCalls.Answer created = ValueCalls.created(Surface.REST, SCOPE, FOLDER, slug, values);
            if (slug.equals("delta")) {
                MoveCalls.Answer removed = ValueCalls.edit(Surface.REST, SCOPE, FOLDER, slug,
                    ValueCalls.token(created), null, "{\"note\":null}");
                assertThat(removed.refused()).as(removed.raw()).isFalse();
            }
            MoveCalls.Answer section = ValueCalls.written(Surface.REST, SCOPE, FOLDER, slug, "mirror", null, SECTION,
                values);
            if (slug.equals("delta")) {
                ValueCalls.written(Surface.REST, SCOPE, FOLDER, slug, "mirror", ValueCalls.token(section), null,
                    "{\"note\":null}");
            }
        });
        assertThat(ValueCalls.declared(SCOPE, FOLDER, SECOND)).as("the second version").isEqualTo(2);
        String foxtrot = "{\"amount\":1000,\"level\":\"open\"}";
        ValueCalls.created(Surface.REST, SCOPE, FOLDER, "foxtrot", foxtrot);
        ValueCalls.written(Surface.REST, SCOPE, FOLDER, "foxtrot", "mirror", null, SECTION, foxtrot);

        DatabaseResource.scope(OWN);
        ValueCalls.declared(OWN, FOLDER, "{\"amount\":{\"type\":\"number\"},\"note\":{\"type\":\"text\"}}");
        ValueCalls.created(Surface.REST, OWN, FOLDER, "one", "{\"amount\":10,\"note\":\"Document note\"}");
        ValueCalls.written(Surface.REST, OWN, FOLDER, "one", "intro", null, SECTION,
            "{\"amount\":5,\"note\":\"Section note\"}");
        ValueCalls.created(Surface.REST, OWN, FOLDER, "two", "{\"amount\":5}");
        ValueCalls.written(Surface.REST, OWN, FOLDER, "two", "body", null, SECTION, "{\"amount\":10}");
        laid = true;
    }

    /** Every predicate of this step on a value with the documents it takes, by slug, written out. */
    private static Map<String, String> expected() {
        Map<String, String> expected = new LinkedHashMap<>();
        expected.put("values/amount eq 1.5", "charlie");
        expected.put("values/amount eq 1.51", "");
        expected.put("values/amount ne 10", "bravo charlie delta echo foxtrot");
        expected.put("values/amount gt 9", "alpha foxtrot");
        expected.put("values/amount gt 1000", "");
        expected.put("values/amount ge 9", "alpha bravo foxtrot");
        expected.put("values/amount lt 0", "delta");
        expected.put("values/amount lt -1", "");
        expected.put("values/amount le 0.12345678901234567890", "delta echo");
        expected.put("values/amount eq 0.12345678901234567890", "echo");
        expected.put("values/amount eq 0.12345678901234567891", "");
        expected.put("values/amount in (9, 1000)", "bravo foxtrot");
        expected.put("values/amount in (8, 11)", "");
        expected.put("values/amount eq null", "");
        expected.put("values/amount ne null", ALL);
        expected.put("10 gt values/amount", "bravo charlie delta echo");
        expected.put("values/flag eq true", "alpha");
        expected.put("values/flag eq false", "bravo");
        expected.put("values/flag ne true", "bravo charlie delta echo foxtrot");
        expected.put("values/flag eq null", "charlie delta echo foxtrot");
        expected.put("values/flag ne null", "alpha bravo");
        expected.put("values/day eq 2026-01-10", "alpha");
        expected.put("values/day eq 2026-01-11", "");
        expected.put("values/day ne 2026-01-10", "bravo charlie delta echo foxtrot");
        expected.put("values/day gt 2026-01-10", "bravo");
        expected.put("values/day ge 2026-02-01", "bravo");
        expected.put("values/day lt 2026-02-01", "alpha");
        expected.put("values/day le 2026-01-09", "");
        expected.put("values/day in (2026-02-01, 2027-01-01)", "bravo");
        expected.put("values/day eq null", "charlie delta echo foxtrot");
        expected.put("values/at eq 2026-06-01T10:00:00Z", "alpha");
        expected.put("values/at eq 2026-06-01T12:00:00+02:00", "alpha");
        expected.put("values/at eq 2026-06-01T05:00:00-04:00", "bravo");
        expected.put("values/at ne 2026-06-01T10:00:00Z", "bravo charlie delta echo foxtrot");
        expected.put("values/at gt 2026-06-01T09:30:00Z", "alpha");
        expected.put("values/at ge 2026-06-01T09:00:00Z", "alpha bravo");
        expected.put("values/at lt 2026-06-01T10:00:00Z", "bravo");
        expected.put("values/at le 2026-06-01T08:59:59.999Z", "");
        expected.put("values/at in (2026-06-01T11:00:00+01:00)", "alpha");
        expected.put("values/clock eq 08:30:00", "alpha");
        expected.put("values/clock ne 08:30:00", "bravo charlie delta echo foxtrot");
        expected.put("values/clock gt 12:00:00", "bravo");
        expected.put("values/clock ge 08:30:00", "alpha bravo");
        expected.put("values/clock lt 08:30:00", "");
        expected.put("values/clock le 08:30:00.000", "alpha");
        expected.put("values/clock in (17:45:00)", "bravo");
        expected.put("values/span gt duration'PT90M'", "alpha");
        expected.put("values/span eq duration'PT1H30M'", "bravo");
        expected.put("values/span ne duration'PT2H'", "bravo charlie delta echo foxtrot");
        expected.put("values/span ge duration'PT10M'", "alpha bravo");
        expected.put("values/span lt duration'PT2H'", "bravo");
        expected.put("values/span le duration'PT1M'", "");
        expected.put("values/span in (duration'PT120M')", "alpha");
        expected.put("values/note eq 'Alpha note'", "alpha");
        expected.put("values/note eq 'alpha note'", "");
        expected.put("values/note ne 'Alpha note'", "bravo charlie delta echo foxtrot");
        expected.put("values/note gt 'B'", "bravo");
        expected.put("values/note ge 'Alpha note'", "alpha bravo");
        expected.put("values/note lt 'B'", "alpha");
        expected.put("values/note le 'A'", "");
        expected.put("values/note in ('Bravo 50%_x', 'x')", "bravo");
        expected.put("contains(values/note, '%_')", "bravo");
        expected.put("contains(values/note, '_n')", "");
        expected.put("startswith(values/note, 'Al')", "alpha");
        expected.put("endswith(values/note, 'note')", "alpha");
        expected.put("values/note eq null", "charlie delta echo foxtrot");
        expected.put("values/note ne null", "alpha bravo");
        expected.put("values/level eq 'gone'", "bravo");
        expected.put("values/level eq 'closed'", "");
        expected.put("values/level ne 'open'", "bravo charlie delta echo");
        expected.put("values/level in ('open', 'closed')", "alpha foxtrot");
        expected.put("values/level eq null", "charlie delta echo");
        expected.put("values/link eq '" + LINK_A + "'", "alpha");
        expected.put("values/link ne '" + LINK_A + "'", "bravo charlie delta echo foxtrot");
        expected.put("values/link in ('" + LINK_A + "', '" + LINK_B + "')", "alpha bravo");
        expected.put("values/link eq 'not an address'", "");
        expected.put("values/secret eq 'vault:b'", "bravo");
        expected.put("values/secret ne 'vault:a'", "bravo charlie delta echo foxtrot");
        expected.put("values/secret in ('vault:a')", "alpha");
        expected.put("values/secret eq 'vault:c'", "");
        expected.put("values/labels/any(v: v eq 'red')", "alpha");
        expected.put("values/labels/any(v: v eq 'green')", "");
        expected.put("values/labels/any(v: v in ('blue', 'green'))", "alpha");
        expected.put("values/labels/any(v: v eq 'red' and not (v eq 'blue'))", "alpha");
        expected.put("values/labels/all(v: v eq 'red')", "bravo charlie delta echo foxtrot");
        expected.put("values/labels/all(v: v in ('red', 'blue'))", ALL);
        expected.put("values/scores/any(v: v eq 2.00)", "alpha");
        expected.put("values/scores/any(v: v in (10.0, 99))", "bravo");
        expected.put("values/scores/all(v: v in (1.5, 2))", "alpha charlie delta echo foxtrot");
        expected.put("values/old eq 'kept'", "alpha");
        expected.put("values/old ne null", "alpha");
        expected.put("values/amount ne 10 and values/amount ne 9 and values/amount ne 1.5 and values/amount ne -1 "
            + "and values/amount ne 0.12345678901234567890 and values/amount ne 1000", "");
        expected.put("values/flag eq true and values/flag eq false", "");
        expected.put("values/flag ne true and values/flag ne false", "charlie delta echo foxtrot");
        expected.put("values/flag ne true and values/flag ne false and values/flag ne null", "");
        expected.put("values/day ne 2026-01-10 and values/day ne 2026-02-01 and values/day ne null", "");
        expected.put("values/day gt 2026-02-01", "");
        expected.put("values/day ge 2026-02-02", "");
        expected.put("values/at ne 2026-06-01T10:00:00Z and values/at ne 2026-06-01T09:00:00Z and values/at ne null",
            "");
        expected.put("values/at gt 2026-06-01T10:00:00Z", "");
        expected.put("values/at ge 2026-06-01T10:00:00.001Z", "");
        expected.put("values/at in (2026-06-01T10:00:00.001Z)", "");
        expected.put("values/clock ne 08:30:00 and values/clock ne 17:45:00 and values/clock ne null", "");
        expected.put("values/clock gt 17:45:00", "");
        expected.put("values/clock ge 17:45:01", "");
        expected.put("values/clock in (09:00:00)", "");
        expected.put("values/span ne duration'PT2H' and values/span ne duration'PT90M' and values/span ne null", "");
        expected.put("values/span gt duration'PT2H'", "");
        expected.put("values/span ge duration'PT2H0.001S'", "");
        expected.put("values/span in (duration'PT91M')", "");
        expected.put("values/note ne 'Alpha note' and values/note ne 'Bravo 50%_x' and values/note ne null", "");
        expected.put("values/note gt 'C'", "");
        expected.put("values/note ge 'Bravo 50%_y'", "");
        expected.put("startswith(values/note, 'Bravo 50%_y')", "");
        expected.put("endswith(values/note, 'Alpha')", "");
        expected.put("values/level ne 'open' and values/level ne 'gone' and values/level ne null", "");
        expected.put("values/level in ('closed')", "");
        expected.put("values/link ne '" + LINK_A + "' and values/link ne '" + LINK_B + "' and values/link ne null",
            "");
        expected.put("values/link in ('" + LINK_A + "x')", "");
        expected.put("values/secret ne 'vault:a' and values/secret ne 'vault:b' and values/secret ne null", "");
        expected.put("values/flag eq true or values/amount lt 0", "alpha delta");
        expected.put("not (values/amount gt 1)", "delta echo");
        expected.put("values/level eq 'open' and values/amount gt 100", "foxtrot");
        return expected;
    }

    @Test
    void every_type_with_every_operator_it_takes_selects_the_documents_on_every_way_in() {
        ready();
        Map<String, String> expected = expected();
        expected.put("values/amount gt 0 and slug ne 'alpha'", "bravo charlie echo foxtrot");
        expected.put("values/level eq 'open' and version ge 1 and existence eq 'live'", "alpha foxtrot");
        expected.forEach((filter, slugs) -> {
            for (Way way : Way.values()) {
                JsonPath page = QueryCalls.page(way, SCOPE, FOLDER, Map.of("filter", filter));
                assertThat(QueryCalls.paths(page)).as(way + ": " + filter).containsExactlyElementsOf(documents(slugs));
            }
        });
    }

    @Test
    void the_same_predicates_select_the_sections_by_their_own_values_and_under_document_by_those_of_their_documents() {
        ready();
        expected().forEach((filter, slugs) -> {
            for (Way way : Way.values()) {
                JsonPath own = QueryCalls.page(way, SCOPE, FOLDER, Map.of("target", "section", "filter", filter));
                assertThat(QueryCalls.sectionPaths(own)).as(way + ": " + filter)
                    .containsExactlyElementsOf(sections(slugs));
                String navigated = filter.replaceAll("(?<![\\w-])values/", "document/values/");
                JsonPath ofDocument = QueryCalls.page(way, SCOPE, FOLDER, Map.of("target", "section", "filter",
                    navigated));
                assertThat(QueryCalls.sectionPaths(ofDocument)).as(way + ": " + navigated)
                    .containsExactlyElementsOf(sections(slugs));
            }
        });
    }

    @Test
    void a_section_is_taken_by_its_own_value_and_never_by_that_of_its_document() {
        ready();
        Map<String, List<String>> expected = new LinkedHashMap<>();
        expected.put("values/amount eq 10", List.of("ledger/two/body"));
        expected.put("document/values/amount eq 10", List.of("ledger/one/intro"));
        expected.put("values/note eq 'Document note'", List.of());
        expected.put("document/values/note eq 'Document note'", List.of("ledger/one/intro"));
        expected.put("values/note eq 'Section note'", List.of("ledger/one/intro"));
        expected.put("values/amount eq 5 and document/values/amount eq 10", List.of("ledger/one/intro"));
        expected.put("values/note eq null", List.of("ledger/two/body"));
        expected.put("document/values/note eq null", List.of("ledger/two/body"));
        expected.forEach((filter, paths) -> {
            for (Way way : Way.values()) {
                assertThat(QueryCalls.sectionPaths(QueryCalls.page(way, OWN, FOLDER, Map.of("target", "section",
                    "filter", filter)))).as(way + ": " + filter).containsExactlyElementsOf(paths);
            }
        });
        for (Way way : Way.values()) {
            assertThat(QueryCalls.paths(QueryCalls.page(way, OWN, FOLDER, Map.of("filter", "values/amount eq 10"))))
                .as(way + ": the document by its own value").containsExactly("ledger/one");
        }
    }

    @Test
    void count_counts_the_objects_a_predicate_on_a_value_takes_and_the_walk_over_several_pages_hands_out_each_once() {
        ready();
        String filter = "values/amount gt 0";
        for (Way way : Way.values()) {
            List<JsonPath> pages = QueryCalls.walk(way, SCOPE, FOLDER, 2, Map.of("filter", filter, "count", true));
            assertThat(pages).as(way + ": three pages of two").hasSize(3);
            assertThat(QueryCalls.paths(pages)).as(way.toString())
                .containsExactlyElementsOf(documents("alpha bravo charlie echo foxtrot"));
            assertThat(pages).allSatisfy(page -> assertThat(page.getLong("count")).as(way.toString()).isEqualTo(5L));
            List<JsonPath> sectionPages = QueryCalls.walk(way, SCOPE, FOLDER, 2, Map.of("target", "section",
                "filter", "document/" + filter, "count", true));
            assertThat(QueryCalls.sectionPaths(sectionPages)).as(way.toString())
                .containsExactlyElementsOf(sections("alpha bravo charlie echo foxtrot"));
            assertThat(sectionPages).allSatisfy(page -> assertThat(page.getLong("count")).isEqualTo(5L));
        }
    }

    private static List<String> documents(String slugs) {
        return slugs.isEmpty() ? List.of() : List.of(slugs.split(" ")).stream().map(slug -> FOLDER + "/" + slug)
            .toList();
    }

    private static List<String> sections(String slugs) {
        return documents(slugs).stream().map(document -> document + "/mirror").toList();
    }
}
