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
import ai.kumbuka.documents.contract.QueryCalls.Way;
import ai.kumbuka.documents.platform.CallerPermissions;
import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import io.quarkus.test.security.TestSecurity;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The refusals of the filter of a relation of {@code expand} of query, each
 * raised on this verb (C8.8), on every way in and for both targets, against
 * the running service and PostgreSQL under the real roles (C22.3). The form:
 * an empty value of {@code filter} or one of blanks, the option twice,
 * {@code $filter}, {@code FILTER}, a literal or a bracket of the expression
 * left open, a bracket closed once more, text after the bracket of the entry
 * and an empty option after {@code ;} are {@code ARGUMENT_INVALID} naming
 * {@code expand}, before the scope is looked at. The expression, where the
 * names of {@code select} are resolved and after them: one that resolves
 * against neither type is refused with the path the argument {@code filter}
 * would name under {@code expand.<relation>.} and its code --
 * {@code PREDICATE_UNKNOWN} for a field no model knows, {@code ARGUMENT_INVALID}
 * for a text the parser does not take, a literal of the wrong type, an
 * operator the service does not carry and a filter over a bound of the
 * argument {@code filter} (33 comparisons, nesting 9) --, the
 * {@code ARGUMENT_INVALID} of either type before a {@code PREDICATE_UNKNOWN},
 * that of the type of a document where both are; a field naming a person in
 * any branch, under {@code or} and under {@code not}, is
 * {@code ARGUMENT_INVALID} naming {@code expand.<relation>.filter}. One
 * refusal names every defect in the order of the entries sent, within an
 * entry the names of its selection before its filter; with defects of both
 * codes, {@code ARGUMENT_INVALID} names those of its code alone, and
 * {@code PREDICATE_UNKNOWN} names all of its own only where no
 * {@code ARGUMENT_INVALID} stands. A scope the caller does not see answers
 * {@code NOT_FOUND} first, and an unknown field of the filter of the call and
 * an unknown name of its {@code select} come before every offender of
 * {@code expand}. No refusal repeats a value the call sent.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
class QueryExpandFilterRefusalIT {

    private static final String SCOPE = "query-expand-filter-refusal";
    private static final String SENT = "sent4c2e";
    private static final String[] TARGETS = {"document", "section"};

    @BeforeAll
    static void layDownTheDocuments() {
        String scopeId = DatabaseResource.scope(SCOPE);
        QueryCalls.seeded(scopeId, "default", "refusal", Map.of(), List.of());
        QueryCalls.seededSection(scopeId, "default", "refusal", "part", Map.of(), List.of());
    }

    @Test
    void a_filter_of_a_relation_outside_the_form_is_invalid_naming_expand_before_the_scope_is_looked_at() {
        List<String> texts = List.of("outgoing(filter=)", "outgoing(filter= )",
            "outgoing(filter=title eq '" + SENT + "';filter=title eq 'y')", "outgoing($filter=title eq '" + SENT + "')",
            "outgoing(FILTER=title eq '" + SENT + "')", "outgoing(filter=title eq '" + SENT + ")",
            "outgoing(filter=contains(title,'" + SENT + "')", "outgoing(filter=title eq '" + SENT + "'))",
            "outgoing(filter=title eq '" + SENT + "')y", "outgoing(filter=title eq '" + SENT + "';)",
            "outgoing(Filter=title eq '" + SENT + "')", "outgoing(filter=(title eq '" + SENT + "')",
            "outgoing(filter=(title eq '" + SENT + "';levels=1)");
        for (Way way : Way.values()) {
            for (String target : TARGETS) {
                for (String text : texts) {
                    refusedNaming(way, expand(way, SCOPE, target, text), "ARGUMENT_INVALID", 400, List.of("expand"));
                }
                refusedNaming(way, expand(way, "no-" + SENT, target, "outgoing(filter=title eq '" + SENT + "'))"),
                    "ARGUMENT_INVALID", 400, List.of("expand"));
            }
        }
    }

    @Test
    void an_expression_that_resolves_against_neither_type_is_refused_with_its_path_and_code() {
        Map<String, List<String>> invalid = new LinkedHashMap<>();
        invalid.put("outgoing(filter=title eq 1 and title eq '" + SENT + "')", List.of("expand.outgoing.filter"));
        invalid.put("outgoing(filter=title gt null and title eq '" + SENT + "')",
            List.of("expand.outgoing.filter.title"));
        invalid.put("incoming(filter=document/title gt null and title eq '" + SENT + "')",
            List.of("expand.incoming.filter.document.title"));
        invalid.put("outgoing(filter=ordinal gt null and title eq '" + SENT + "')",
            List.of("expand.outgoing.filter.ordinal"));
        invalid.put("outgoing(filter=purpose gt null and title eq '" + SENT + "')",
            List.of("expand.outgoing.filter.purpose"));
        invalid.put("outgoing(filter=title eq)", List.of("expand.outgoing.filter"));
        invalid.put("outgoing(filter=length(title) eq 1 and title eq '" + SENT + "')",
            List.of("expand.outgoing.filter.title"));
        invalid.put("outgoing(filter=" + String.join(" or ", Collections.nCopies(33, "title eq '" + SENT + "'")) + ")",
            List.of("expand.outgoing.filter"));
        invalid.put("outgoing(filter=" + "not (".repeat(8) + "title eq '" + SENT + "'" + ")".repeat(8) + ")",
            List.of("expand.outgoing.filter"));
        Map<String, List<String>> unknown = new LinkedHashMap<>();
        unknown.put("outgoing(filter=foo eq '" + SENT + "')", List.of("expand.outgoing.filter.foo"));
        unknown.put("incoming(filter=document/foo eq '" + SENT + "')", List.of("expand.incoming.filter.document"));
        for (Way way : Way.values()) {
            for (String target : TARGETS) {
                invalid.forEach((text, offenders) -> refusedNaming(way, expand(way, SCOPE, target, text),
                    "ARGUMENT_INVALID", 400, offenders));
                unknown.forEach((text, offenders) -> refusedNaming(way, expand(way, SCOPE, target, text),
                    "PREDICATE_UNKNOWN", 422, offenders));
            }
        }
    }

    @Test
    void a_field_naming_a_person_in_any_branch_is_invalid_naming_the_filter_of_the_relation() {
        for (String expression : List.of("trashed_by eq '" + SENT + "'", "title eq 'a' or trashed_by eq '" + SENT + "'",
                "not (trashed_by eq '" + SENT + "')", "slug eq 'a' or not (document/trashed_by eq '" + SENT + "')")) {
            for (Way way : Way.values()) {
                for (String target : TARGETS) {
                    refusedNaming(way, expand(way, SCOPE, target, "incoming(filter=" + expression + ")"),
                        "ARGUMENT_INVALID", 400, List.of("expand.incoming.filter"));
                }
            }
        }
    }

    @Test
    void one_refusal_names_every_defect_in_the_order_sent_and_argument_invalid_goes_before_predicate_unknown() {
        String mixed = "incoming(filter=foo eq '" + SENT + "';select=zeta),tags(filter=title eq 1),"
            + "outgoing(filter=title gt null and title eq '" + SENT + "';select=alpha)";
        String unknowns = "outgoing(filter=foo eq '" + SENT + "'),incoming(filter=bar eq '" + SENT + "')";
        for (Way way : Way.values()) {
            for (String target : TARGETS) {
                refusedNaming(way, expand(way, SCOPE, target, mixed), "ARGUMENT_INVALID", 400, List.of(
                    "expand.incoming.select.zeta", "expand.tags", "expand.outgoing.select.alpha",
                    "expand.outgoing.filter.title"));
                refusedNaming(way, expand(way, SCOPE, target, unknowns), "PREDICATE_UNKNOWN", 422, List.of(
                    "expand.outgoing.filter.foo", "expand.incoming.filter.bar"));
            }
        }
    }

    @Test
    void the_scope_the_filter_and_the_select_of_the_call_answer_before_the_filter_of_a_relation() {
        String refused = "outgoing(filter=foo eq '" + SENT + "')";
        for (Way way : Way.values()) {
            for (String target : TARGETS) {
                MoveCalls.refused(surface(way), expand(way, "no-such-scope", target, refused), "NOT_FOUND", 404);
                MoveCalls.refused(surface(way), expand(way, DatabaseResource.PRIVATE, target, refused), "NOT_FOUND",
                    404);
                Map<String, Object> filtered = new LinkedHashMap<>();
                filtered.put("target", target);
                filtered.put("filter", "unknownfield eq 'x'");
                filtered.put("expand", "outgoing(filter=title gt null)");
                refusedNaming(way, QueryCalls.query(way, SCOPE, "default", filtered), "PREDICATE_UNKNOWN", 422,
                    List.of("filter.unknownfield"));
                Map<String, Object> selected = new LinkedHashMap<>();
                selected.put("target", target);
                selected.put("select", "title,unknownname");
                selected.put("expand", refused);
                refusedNaming(way, QueryCalls.query(way, SCOPE, "default", selected), "ARGUMENT_INVALID", 400,
                    List.of("select.unknownname"));
            }
        }
    }

    /** A query of {@code target} in the folder default of {@code scope} with {@code expand} on {@code way}. */
    private static MoveCalls.Answer expand(Way way, String scope, String target, String expand) {
        Map<String, Object> arguments = new LinkedHashMap<>();
        arguments.put("target", target);
        arguments.put("expand", expand);
        return QueryCalls.query(way, scope, "default", arguments);
    }

    private static OutlineCalls.Surface surface(Way way) {
        return way == Way.MCP ? OutlineCalls.Surface.MCP : OutlineCalls.Surface.REST;
    }

    private static void refusedNaming(Way way, MoveCalls.Answer answer, String reason, int status,
                                      List<String> offenders) {
        MoveCalls.refused(surface(way), answer, reason, status);
        assertThat(answer.body().getList("data.offenders")).as(way + ": " + answer.raw())
            .containsExactlyElementsOf(offenders);
        assertThat(answer.body().getString("data.attempted")).as(answer.raw())
            .isEqualTo(way == Way.MCP ? "documents_query" : "query");
        assertThat(answer.raw()).as(way + ": no refusal repeats a value the call sent").doesNotContain(SENT);
    }
}
