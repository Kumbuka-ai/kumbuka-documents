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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The filter of {@code query} on {@code creator} and {@code contributor}, the
 * same on {@code GET}, in the body of {@code $query} and on MCP, against
 * PostgreSQL: finding the objects of a person is admitted, counting them is
 * not (the concept of the documents, section 6). The rows of the class lie in
 * a scope of its own, laid down past every policy with the values each
 * comparison selects -- A, the writer, and B, the second member -- and one
 * document and one section whose columns the owner of the table set to NULL
 * afterwards, as the rows laid down before V7 are.
 *
 * <p>On both targets the fields compare as texts an object may lack, as OData
 * reads such a field: {@code ne null} and {@code in} and {@code contains} find
 * no row without a value, and {@code ne} with a value finds it; with the
 * target {@code section} they are those of the section itself, and those of
 * its document under {@code document/}. {@code count=true} with any of them,
 * under {@code or} and {@code not} too, is {@code ARGUMENT_INVALID} naming
 * {@code count}; the filter of a relation of {@code expand} that touches one
 * is {@code ARGUMENT_INVALID} naming {@code expand.<relation>.filter}; the
 * objects of a page show both members where the selection names them, a
 * section its own and not those of its document; and the selection of a
 * relation shows both members of the object at the other end of an edge.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
class QueryCreatorFilterIT {

    private static final String SCOPE = "query-creator";
    private static final String DEFAULT = "default";
    private static final String A = "probe-writer";
    private static final String B = "probe-second";

    /** Whether the rows of the class are laid down; the objects of the edge through the service, so once it runs. */
    private static boolean laid;

    @BeforeEach
    void layDownTheRows() {
        if (laid) {
            return;
        }
        laid = true;
        String scopeId = DatabaseResource.scope(SCOPE);
        QueryCalls.seeded(scopeId, DEFAULT, "alpha", by(A, A), List.of());
        QueryCalls.seeded(scopeId, DEFAULT, "bravo", by(A, B), List.of());
        QueryCalls.seeded(scopeId, DEFAULT, "charlie", by(B, B), List.of());
        QueryCalls.seeded(scopeId, DEFAULT, "delta", by(A, A), List.of());
        QueryCalls.seededSection(scopeId, DEFAULT, "alpha", "part", by(B, B), List.of());
        QueryCalls.seededSection(scopeId, DEFAULT, "bravo", "part", by(A, A), List.of());
        QueryCalls.seededSection(scopeId, DEFAULT, "charlie", "part", by(A, B), List.of());
        QueryCalls.seededSection(scopeId, DEFAULT, "delta", "part", by(A, A), List.of());
        DatabaseResource.asMigratorInTenant("UPDATE documents.document SET creator = NULL, contributor = NULL WHERE "
            + "scope_id = '" + scopeId + "' AND slug = 'delta'", "UPDATE documents.section s SET creator = NULL, "
            + "contributor = NULL FROM documents.document d WHERE d.id = s.document_id AND d.scope_id = '" + scopeId
            + "' AND d.slug = 'delta'");
        ExpandCalls.document(SCOPE, "target");
        ExpandCalls.document(SCOPE, "source");
        ExpandCalls.section(SCOPE, "source", "intro", "See " + ExpandCalls.own(SCOPE) + "target.");
        DatabaseResource.asMigratorInTenant("UPDATE documents.document SET contributor = '" + B + "' WHERE "
            + "scope_id = '" + scopeId + "' AND slug = 'target'");
    }

    @Test
    void a_filter_on_creator_or_contributor_of_a_document_finds_its_objects_on_every_way() {
        Map<String, List<String>> found = new LinkedHashMap<>();
        found.put("creator eq '" + A + "'", List.of("default/alpha", "default/bravo", "default/source",
            "default/target"));
        found.put("contributor eq '" + B + "'", List.of("default/bravo", "default/charlie", "default/target"));
        found.put("creator eq null", List.of("default/delta"));
        found.put("contributor ne null and creator ne '" + A + "'", List.of("default/charlie"));
        found.put("startswith(contributor, 'probe-s') and not (creator eq '" + B + "')",
            List.of("default/bravo", "default/target"));
        for (Way way : Way.values()) {
            found.forEach((filter, paths) -> assertThat(QueryCalls.paths(QueryCalls.page(way, SCOPE, DEFAULT,
                Map.of("filter", filter)))).as(way + ": " + filter).containsExactlyElementsOf(paths));
        }
    }

    @Test
    void a_filter_on_creator_or_contributor_of_a_section_or_of_its_document_finds_its_sections_on_every_way() {
        Map<String, List<String>> found = new LinkedHashMap<>();
        found.put("creator eq '" + B + "'", List.of("default/alpha/part"));
        found.put("contributor eq '" + B + "'", List.of("default/alpha/part", "default/charlie/part"));
        found.put("contributor eq null", List.of("default/delta/part"));
        found.put("document/creator eq '" + A + "' and document/slug ne 'source'",
            List.of("default/alpha/part", "default/bravo/part"));
        found.put("document/contributor eq '" + B + "' and creator eq '" + A + "'", List.of("default/bravo/part",
            "default/charlie/part"));
        found.put("document/creator eq null", List.of("default/delta/part"));
        for (Way way : Way.values()) {
            found.forEach((filter, paths) -> assertThat(QueryCalls.sectionPaths(QueryCalls.page(way, SCOPE, DEFAULT,
                Map.of("target", "section", "filter", filter)))).as(way + ": " + filter)
                .containsExactlyElementsOf(paths));
        }
    }

    @Test
    void a_comparison_on_creator_treats_a_row_without_a_value_as_odata_reads_it_on_every_way() {
        Map<String, List<String>> documents = new LinkedHashMap<>();
        documents.put("creator ne null", List.of("default/alpha", "default/bravo", "default/charlie",
            "default/source", "default/target"));
        documents.put("creator ne 'probe-nobody'", List.of("default/alpha", "default/bravo", "default/charlie",
            "default/delta", "default/source", "default/target"));
        documents.put("creator in ('probe-second')", List.of("default/charlie"));
        documents.put("contains(creator, 'second')", List.of("default/charlie"));
        Map<String, List<String>> sections = new LinkedHashMap<>();
        sections.put("document/creator ne null", List.of("default/alpha/part", "default/bravo/part",
            "default/charlie/part", "default/source/intro"));
        sections.put("document/creator ne 'probe-nobody'", List.of("default/alpha/part", "default/bravo/part",
            "default/charlie/part", "default/delta/part", "default/source/intro"));
        sections.put("document/creator in ('probe-second')", List.of("default/charlie/part"));
        sections.put("contains(document/creator, 'second')", List.of("default/charlie/part"));
        for (Way way : Way.values()) {
            documents.forEach((filter, paths) -> assertThat(QueryCalls.paths(QueryCalls.page(way, SCOPE, DEFAULT,
                Map.of("filter", filter)))).as(way + ": " + filter).containsExactlyInAnyOrderElementsOf(paths));
            sections.forEach((filter, paths) -> assertThat(QueryCalls.sectionPaths(QueryCalls.page(way, SCOPE,
                DEFAULT, Map.of("target", "section", "filter", filter)))).as(way + ": " + filter)
                .containsExactlyInAnyOrderElementsOf(paths));
        }
    }

    @Test
    void the_objects_of_a_page_show_creator_and_contributor_where_the_selection_names_them() {
        for (Way way : Way.values()) {
            JsonPath page = QueryCalls.page(way, SCOPE, DEFAULT, Map.of("filter", "slug eq 'bravo'", "select",
                "creator,contributor"));
            assertThat(page.getMap("objects[0].fields")).as(way.toString())
                .containsExactly(Map.entry("creator", A), Map.entry("contributor", B));
            JsonPath empty = QueryCalls.page(way, SCOPE, DEFAULT, Map.of("filter", "slug eq 'delta'", "select",
                "creator,contributor"));
            assertThat(empty.getMap("objects[0].fields")).as(way + ": a member without a value is absent (C7.2)")
                .isEmpty();
        }
    }

    @Test
    void the_sections_of_a_page_show_their_own_creator_and_contributor_where_the_selection_names_them() {
        for (Way way : Way.values()) {
            JsonPath page = QueryCalls.page(way, SCOPE, DEFAULT, Map.of("target", "section", "filter",
                "slug eq 'part' and document/slug eq 'charlie'", "select", "creator,contributor"));
            assertThat(page.getMap("objects[0].fields")).as(way + ": the section laid down by probe-writer and "
                + "changed by probe-second, in a document both laid down and changed by probe-second")
                .containsExactly(Map.entry("creator", "probe-writer"), Map.entry("contributor", "probe-second"));
            JsonPath other = QueryCalls.page(way, SCOPE, DEFAULT, Map.of("target", "section", "filter",
                "slug eq 'part' and document/slug eq 'alpha'", "select", "creator,contributor"));
            assertThat(other.getMap("objects[0].fields")).as(way + ": the section laid down and changed by "
                + "probe-second, in a document probe-writer laid down and changed")
                .containsExactly(Map.entry("creator", "probe-second"), Map.entry("contributor", "probe-second"));
        }
    }

    @Test
    void a_count_over_creator_or_contributor_is_invalid_naming_count_on_every_way() {
        List<String> documents = List.of("creator eq '" + A + "'", "contributor eq '" + B + "'",
            "slug eq 'alpha' or creator eq '" + A + "'", "not (contributor ne '" + B + "')",
            "slug eq 'alpha' and not (creator eq null)");
        List<String> sections = List.of("creator eq '" + A + "'", "contributor eq '" + B + "'",
            "document/creator eq '" + A + "'", "document/contributor eq '" + B + "'",
            "slug eq 'part' or document/creator eq '" + A + "'", "not (document/contributor ne '" + B + "')",
            "slug eq 'part' or not (creator eq null)");
        for (Way way : Way.values()) {
            for (String filter : documents) {
                countRefused(way, Map.of("filter", filter, "count", true), filter);
            }
            for (String filter : sections) {
                countRefused(way, Map.of("target", "section", "filter", filter, "count", true), filter);
            }
            assertThat(QueryCalls.page(way, SCOPE, DEFAULT, Map.of("filter", "creator eq '" + A + "'"))
                .getMap("$")).as(way + ": the same filter without count is answered, and carries no count")
                .doesNotContainKey("count");
        }
    }

    @Test
    void a_filter_of_a_relation_on_creator_or_contributor_is_invalid_and_a_selection_of_a_relation_shows_them() {
        for (Way way : Way.values()) {
            for (String target : List.of("document", "section")) {
                for (String expression : List.of("creator eq '" + A + "'", "title eq 'a' or contributor eq '" + B
                        + "'", "not (document/creator eq '" + A + "')")) {
                    Map<String, Object> arguments = new LinkedHashMap<>();
                    arguments.put("target", target);
                    arguments.put("expand", "outgoing(filter=" + expression + ")");
                    MoveCalls.Answer refused = QueryCalls.query(way, SCOPE, DEFAULT, arguments);
                    MoveCalls.refused(surface(way), refused, "ARGUMENT_INVALID", 400);
                    assertThat(refused.body().getList("data.offenders")).as(way + " " + target + ": " + expression)
                        .containsExactly("expand.outgoing.filter");
                }
            }
            JsonPath page = ExpandCalls.page(way, SCOPE, ExpandCalls.arguments("section",
                "document/slug eq 'source' and slug eq 'intro'",
                Optional.of("outgoing(levels=1;select=creator,contributor)")));
            assertThat(page.getString("objects[0].expanded.outgoing.edges[0].object.address")).as(way.toString())
                .isEqualTo(ExpandCalls.own(SCOPE) + "target");
            assertThat(page.getMap("objects[0].expanded.outgoing.edges[0].object.fields")).as(way.toString())
                .containsExactly(Map.entry("creator", A), Map.entry("contributor", B));
        }
    }

    private static void countRefused(Way way, Map<String, Object> arguments, String filter) {
        MoveCalls.Answer refused = QueryCalls.query(way, SCOPE, DEFAULT, arguments);
        MoveCalls.refused(surface(way), refused, "ARGUMENT_INVALID", 400);
        assertThat(refused.body().getList("data.offenders")).as(way + ": " + filter).containsExactly("count");
    }

    private static Surface surface(Way way) {
        return way == Way.MCP ? Surface.MCP : Surface.REST;
    }

    /** The columns {@code creator} and {@code contributor} as SQL literals. */
    private static Map<String, String> by(String creator, String contributor) {
        return Map.of("creator", "'" + creator + "'", "contributor", "'" + contributor + "'");
    }
}
