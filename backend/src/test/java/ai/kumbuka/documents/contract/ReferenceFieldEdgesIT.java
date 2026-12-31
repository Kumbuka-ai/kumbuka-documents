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
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import io.restassured.path.json.JsonPath;
import io.restassured.response.Response;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static ai.kumbuka.documents.contract.ReferenceCalls.PEOPLE;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The edges of the reference fields, against the real database under the
 * runtime role, on REST and on MCP: every element of a value of a field of
 * type {@code ref} is an edge of origin {@code field} that names the field
 * definition of its field, laid down by {@code create}, {@code edit} and
 * {@code write}, read in the store and through {@code include=refs} with the
 * name of its field; a field sent as {@code null} or as the empty list keeps
 * no edge; two fields with one target are two lines; a write of the body of a
 * section leaves the edges of its fields as they stand, and a write of its
 * values the edges of its prose; a value written as it stands changes no
 * edge, nor does a raise to a version under which a value that stands stays
 * valid; the trash, the emptying of the trash and the removal of a section
 * take the edges of the fields as they take those of the prose; and the
 * pages of {@code include=refs} over more than 200 lines of the prose and of
 * the fields to one target hand out every line once, a cursor of the form
 * before the field read on as a line without a field. The lines, states and
 * codes are the order's literals.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
@OidcSecurity(claims = @Claim(key = "azp", value = WithoutRealm.CONSOLE))
class ReferenceFieldEdgesIT {

    private static final String REPORTS = "reports";
    private static final String FIELDS = "{\"owner\":{\"type\":\"ref\"},\"links\":{\"type\":\"ref\",\"many\":true},"
        + "\"cc\":{\"type\":\"ref\"}}";

    @Test
    void create_edit_and_write_lay_one_edge_per_element_and_null_and_the_empty_list_keep_none() {
        for (Surface surface : Surface.values()) {
            String scope = "ref-edges-" + surface.name().toLowerCase();
            String scopeId = ReferenceCalls.ready(scope, REPORTS, FIELDS);
            String ada = ReferenceCalls.address(scope, "people/ada");
            String bob = ReferenceCalls.address(scope, "people/bob");
            ValueCalls.created(surface, scope, PEOPLE, "ada", null);
            ValueCalls.created(surface, scope, PEOPLE, "bob", null);

            MoveCalls.Answer created = ValueCalls.created(surface, scope, REPORTS, "q1", "{\"owner\":\"" + ada
                + "\",\"links\":[\"" + ada + "\",\"" + bob + "\"]}");
            assertThat(ReferenceCalls.stored(scopeId, REPORTS, "q1", null)).as(surface + ": the store after create")
                .containsExactly(ada + " field links resolved", ada + " field owner resolved",
                    bob + " field links resolved");
            assertThat(DatabaseResource.asRuntime(DatabaseResource.TENANT, DatabaseResource.WRITER, "SELECT count(*) "
                + "FROM edge e JOIN field_definition f ON f.id = e.field_definition_id JOIN folder r ON r.id = "
                + "f.folder_id WHERE e.scope_id = '" + scopeId + "' AND r.selector = 'reports' AND e.origin = 'field'"))
                .as(surface + ": each edge names a field definition of the folder of its source").isEqualTo(3);
            String q1 = ReferenceCalls.address(scope, "reports/q1");
            assertThat(ReferenceCalls.walk(surface, scope, "reports/q1")).as(surface + ": include=refs")
                .containsExactly("outgoing " + q1 + " " + ada + " field links - resolved",
                    "outgoing " + q1 + " " + ada + " field owner - resolved",
                    "outgoing " + q1 + " " + bob + " field links - resolved");

            MoveCalls.Answer edited = ValueCalls.edit(surface, scope, REPORTS, "q1", ValueCalls.token(created), null,
                "{\"links\":[\"" + bob + "\"]}");
            assertThat(edited.refused()).as(edited.raw()).isFalse();
            assertThat(ReferenceCalls.stored(scopeId, REPORTS, "q1", null)).as(surface + ": the edit replaced links")
                .containsExactly(ada + " field owner resolved", bob + " field links resolved");
            MoveCalls.Answer nulled = ValueCalls.edit(surface, scope, REPORTS, "q1", ValueCalls.token(edited), null,
                "{\"owner\":null}");
            assertThat(nulled.refused()).as(nulled.raw()).isFalse();
            assertThat(ReferenceCalls.stored(scopeId, REPORTS, "q1", null)).as(surface + ": null removed the edge")
                .containsExactly(bob + " field links resolved");
            MoveCalls.Answer emptied = ValueCalls.edit(surface, scope, REPORTS, "q1", ValueCalls.token(nulled), null,
                "{\"links\":[]}");
            assertThat(emptied.refused()).as(emptied.raw()).isFalse();
            assertThat(ReferenceCalls.stored(scopeId, REPORTS, "q1", null)).as(surface + ": the empty list removed "
                + "the edges").isEmpty();

            MoveCalls.Answer laid = ValueCalls.written(surface, scope, REPORTS, "q1", "part", null,
                "{\"title\":\"Part\",\"body\":\"No address.\"}", "{\"cc\":\"" + ada + "\",\"links\":[\"" + ada
                    + "\"]}");
            assertThat(ReferenceCalls.stored(scopeId, REPORTS, "q1", "part")).as(surface + ": the write of a section")
                .containsExactly(ada + " field cc resolved", ada + " field links resolved");
            assertThat(ReferenceCalls.walk(surface, scope, "reports/q1/part")).as(surface + ": two fields, two lines")
                .containsExactly("outgoing " + ReferenceCalls.address(scope, "reports/q1/part") + " " + ada
                    + " field cc - resolved", "outgoing " + ReferenceCalls.address(scope, "reports/q1/part") + " " + ada
                    + " field links - resolved");
            MoveCalls.Answer removed = ValueCalls.written(surface, scope, REPORTS, "q1", "part",
                ValueCalls.token(laid), null, "{\"cc\":null}");
            assertThat(removed.refused()).isFalse();
            assertThat(ReferenceCalls.stored(scopeId, REPORTS, "q1", "part")).as(surface + ": null on a section")
                .containsExactly(ada + " field links resolved");
        }
    }

    @Test
    void the_prose_and_the_fields_of_a_section_never_replace_each_other() {
        for (Surface surface : Surface.values()) {
            String scope = "ref-apart-" + surface.name().toLowerCase();
            String scopeId = ReferenceCalls.ready(scope, REPORTS, FIELDS);
            String ada = ReferenceCalls.address(scope, "people/ada");
            String bob = ReferenceCalls.address(scope, "people/bob");
            ValueCalls.created(surface, scope, PEOPLE, "ada", null);
            ValueCalls.created(surface, scope, REPORTS, "q2", null);
            MoveCalls.Answer laid = ValueCalls.written(surface, scope, REPORTS, "q2", "part", null,
                "{\"title\":\"Part\",\"body\":\"See " + bob + " here.\"}", "{\"cc\":\"" + ada + "\"}");
            List<String> fieldEdges = ReferenceCalls.identities(scopeId, REPORTS, "q2", "part", "field");
            List<String> proseEdges = ReferenceCalls.identities(scopeId, REPORTS, "q2", "part", "prose");
            assertThat(fieldEdges).hasSize(1);
            assertThat(proseEdges).hasSize(1);

            MoveCalls.Answer body = ValueCalls.written(surface, scope, REPORTS, "q2", "part", ValueCalls.token(laid),
                "{\"body\":\"See " + ada + " now.\"}", null);
            assertThat(ReferenceCalls.identities(scopeId, REPORTS, "q2", "part", "field"))
                .as(surface + ": a write of the body leaves the edge of the field as it stands").isEqualTo(fieldEdges);
            assertThat(ReferenceCalls.stored(scopeId, REPORTS, "q2", "part")).as(surface + ": the prose is replaced")
                .containsExactly(ada + " field cc resolved", ada + " prose - resolved");
            List<String> proseNow = ReferenceCalls.identities(scopeId, REPORTS, "q2", "part", "prose");

            ValueCalls.written(surface, scope, REPORTS, "q2", "part", ValueCalls.token(body), null,
                "{\"cc\":\"" + bob + "\"}");
            assertThat(ReferenceCalls.identities(scopeId, REPORTS, "q2", "part", "prose"))
                .as(surface + ": a write of a value leaves the edges of the prose as they stand").isEqualTo(proseNow);
            assertThat(ReferenceCalls.stored(scopeId, REPORTS, "q2", "part")).as(surface + ": the field is replaced")
                .containsExactly(ada + " prose - resolved", bob + " field cc unresolved");
        }
    }

    @Test
    void a_value_written_as_it_stands_changes_no_edge() {
        for (Surface surface : Surface.values()) {
            String scope = "ref-stands-" + surface.name().toLowerCase();
            String scopeId = ReferenceCalls.ready(scope, REPORTS, FIELDS);
            String ada = ReferenceCalls.address(scope, "people/ada");
            MoveCalls.Answer created = ValueCalls.created(surface, scope, REPORTS, "q3", "{\"owner\":\"" + ada
                + "\"}");
            MoveCalls.Answer laid = ValueCalls.written(surface, scope, REPORTS, "q3", "part", null,
                "{\"title\":\"Part\",\"body\":\"Text.\"}", "{\"cc\":\"" + ada + "\"}");
            List<String> onDocument = ReferenceCalls.identities(scopeId, REPORTS, "q3", null, "field");
            List<String> onSection = ReferenceCalls.identities(scopeId, REPORTS, "q3", "part", "field");
            ValueCalls.created(surface, scope, PEOPLE, "ada", null);
            String standing = ValueCalls.token(ValueCalls.read(surface, scope, REPORTS, "q3"));

            MoveCalls.Answer edited = ValueCalls.edit(surface, scope, REPORTS, "q3", standing, null,
                "{\"owner\":\"" + ada + "\"}");
            assertThat(edited.refused()).as(edited.raw()).isFalse();
            MoveCalls.Answer written = ValueCalls.written(surface, scope, REPORTS, "q3", "part",
                ValueCalls.token(laid), null, "{\"cc\":\"" + ada + "\"}");

            assertThat(ReferenceCalls.identities(scopeId, REPORTS, "q3", null, "field")).as(surface + ": the edit")
                .isEqualTo(onDocument);
            assertThat(ReferenceCalls.identities(scopeId, REPORTS, "q3", "part", "field")).as(surface + ": the write")
                .isEqualTo(onSection);
            assertThat(ReferenceCalls.stored(scopeId, REPORTS, "q3", null))
                .as(surface + ": the state stored at the write stays, the read computes the state of now")
                .containsExactly(ada + " field owner unresolved");
            assertThat(ValueCalls.token(edited)).as(surface + ": nothing moved").isEqualTo(standing);
            assertThat(created.refused()).isFalse();
            assertThat(ValueCalls.token(written)).isEqualTo(ValueCalls.token(laid));
        }
    }

    @Test
    void a_raise_under_which_a_standing_value_stays_valid_keeps_its_edge_row() {
        for (Surface surface : Surface.values()) {
            String scope = "ref-raise-keeps-" + surface.name().toLowerCase();
            String scopeId = ReferenceCalls.ready(scope, REPORTS, "{\"owner\":{\"type\":\"ref\"}}");
            String ada = ReferenceCalls.address(scope, "people/ada");
            ValueCalls.created(surface, scope, PEOPLE, "ada", null);
            ValueCalls.created(surface, scope, REPORTS, "q6", "{\"owner\":\"" + ada + "\"}");
            List<String> before = ReferenceCalls.identities(scopeId, REPORTS, "q6", null, "field");
            List<String> stored = ReferenceCalls.stored(scopeId, REPORTS, "q6", null);
            assertThat(before).hasSize(1);
            assertThat(ValueCalls.declared(scope, REPORTS, "{\"owner\":{\"type\":\"ref\",\"target\":[\"people\"],"
                + "\"resolution\":true},\"note\":{\"type\":\"text\"}}")).isEqualTo(2);

            MoveCalls.Answer raised = ValueCalls.raise(surface, scope, REPORTS, "q6",
                ValueCalls.token(ValueCalls.read(surface, scope, REPORTS, "q6")), null, null);

            assertThat(raised.refused()).as(surface + ": " + raised.raw()).isFalse();
            assertThat(raised.body().getLong("fields.schema_version")).isEqualTo(2);
            assertThat(ReferenceCalls.identities(scopeId, REPORTS, "q6", null, "field"))
                .as(surface + ": the edge row keeps its identity and created_at").isEqualTo(before);
            assertThat(ReferenceCalls.stored(scopeId, REPORTS, "q6", null))
                .as(surface + ": its target, field and stored state").isEqualTo(stored)
                .containsExactly(ada + " field owner resolved");
        }
    }

    @Test
    void the_trash_the_emptying_and_the_removal_take_the_edges_of_the_fields_as_those_of_the_prose() {
        String scope = "ref-lifecycle";
        String scopeId = ReferenceCalls.ready(scope, REPORTS, FIELDS);
        String ada = ReferenceCalls.address(scope, "people/ada");
        String source = ReferenceCalls.address(scope, "reports/q4");
        ValueCalls.created(Surface.REST, scope, PEOPLE, "ada", null);
        MoveCalls.Answer created = ValueCalls.created(Surface.REST, scope, REPORTS, "q4", "{\"owner\":\"" + ada
            + "\"}");
        ValueCalls.written(Surface.REST, scope, REPORTS, "q4", "part", null, "{\"title\":\"Part\",\"body\":\"See "
            + ada + ".\"}", "{\"cc\":\"" + ada + "\"}");
        assertThat(ReferenceCalls.walk(Surface.REST, scope, "people/ada")).containsExactly(
            "incoming " + source + " " + ada + " field owner - resolved",
            "incoming " + source + "/part " + ada + " field cc - resolved",
            "incoming " + source + "/part " + ada + " prose - - resolved");

        Response trashed = SectionCalls.json().header("If-Match", "\"" + ValueCalls.token(ValueCalls.read(Surface.REST, scope,
            REPORTS, "q4")) + "\"").post("/api/" + scope + "/reports/q4:trash");
        assertThat(trashed.statusCode()).as(trashed.asString()).isEqualTo(200);
        assertThat(ReferenceCalls.walk(Surface.MCP, scope, "people/ada"))
            .as("an edge from a source in the trash comes in to no target").isEmpty();
        assertThat(ReferenceCalls.walk(Surface.MCP, scope, "reports/q4")).as("and stays among those of its source")
            .containsExactly("outgoing " + source + " " + ada + " field owner - resolved",
                "outgoing " + source + "/part " + ada + " field cc - resolved",
                "outgoing " + source + "/part " + ada + " prose - - resolved");

        MoveCalls.Answer emptied = AdministrationCalls.emptyIn(scope, Map.of("addresses", List.of(source)));
        assertThat(emptied.refused()).as(emptied.raw()).isFalse();
        assertThat(ReferenceCalls.edges(scopeId)).as("the emptying took every edge of the document").isZero();

        MoveCalls.Answer other = ValueCalls.created(Surface.REST, scope, REPORTS, "q5", null);
        MoveCalls.Answer part = ValueCalls.written(Surface.MCP, scope, REPORTS, "q5", "part", null,
            "{\"title\":\"Part\",\"body\":\"Text.\"}", "{\"cc\":\"" + ada + "\"}");
        assertThat(ReferenceCalls.stored(scopeId, REPORTS, "q5", "part")).hasSize(1);
        Response removed = SectionCalls.json().header("If-Match", "\"" + ValueCalls.token(part) + "\"")
            .post("/api/" + scope + "/reports/q5/part:remove");
        assertThat(removed.statusCode()).as(removed.asString()).isEqualTo(200);
        assertThat(ReferenceCalls.edges(scopeId)).as("the removal took the edges of the section").isZero();
        assertThat(other.refused()).isFalse();
        assertThat(created.refused()).isFalse();
    }

    @Test
    void the_pages_of_more_than_200_lines_of_prose_and_fields_to_one_target_hand_out_every_line_once() {
        String scope = "ref-paging";
        String scopeId = ReferenceCalls.ready(scope, REPORTS, FIELDS);
        String hub = ReferenceCalls.address(scope, "people/hub");
        String source = ReferenceCalls.address(scope, "reports/many");
        ValueCalls.created(Surface.REST, scope, PEOPLE, "hub", null);
        ValueCalls.created(Surface.REST, scope, REPORTS, "many", null);
        List<String> expected = new ArrayList<>();
        for (int i = 0; i < 110; i++) {
            String section = String.format("part-%03d", i);
            ValueCalls.written(Surface.REST, scope, REPORTS, "many", section, null, "{\"title\":\"Part\",\"body\":"
                + "\"See " + hub + ".\"}", "{\"cc\":\"" + hub + "\"}");
            expected.add("outgoing " + source + "/" + section + " " + hub + " field cc - resolved");
            expected.add("outgoing " + source + "/" + section + " " + hub + " prose - - resolved");
        }

        for (Surface surface : Surface.values()) {
            JsonPath first = ReferenceCalls.page(surface, scope, "reports/many", Optional.empty());
            assertThat(first.getList("fields.edges")).as(surface + ": a full first page").hasSize(200);
            assertThat(first.getLong("fields.remaining")).isEqualTo(20);
            List<String> walked = ReferenceCalls.walk(surface, scope, "reports/many");
            assertThat(new HashSet<>(walked)).as(surface + ": no line twice").hasSize(walked.size());
            assertThat(walked).as(surface + ": every line, in the order of source, target, origin, field")
                .containsExactlyElementsOf(expected);
        }

        String document = DatabaseResource.textAsRuntime(DatabaseResource.TENANT, DatabaseResource.WRITER,
            "SELECT id::text FROM document WHERE scope_id = '" + scopeId + "' AND folder = 'reports' AND slug = "
                + "'many'");
        String before = Base64.getUrlEncoder().withoutPadding().encodeToString(("e1|" + DatabaseResource.TENANT + "|"
            + scope + "|reports|many|" + document + "||outgoing|reports/many/part-050|" + hub + "|prose")
            .getBytes(StandardCharsets.UTF_8));
        for (Surface surface : Surface.values()) {
            JsonPath after = ReferenceCalls.page(surface, scope, "reports/many", Optional.of(before));
            assertThat(ReferenceCalls.lines(after)).as(surface + ": a cursor of the form before the field reads on "
                + "after the line of the prose it names").startsWith(expected.get(102), expected.get(103))
                .hasSize(expected.size() - 102);
        }
    }
}
