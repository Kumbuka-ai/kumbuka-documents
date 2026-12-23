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
import ai.kumbuka.documents.domain.PageCursor;
import ai.kumbuka.documents.domain.SortKey;
import ai.kumbuka.documents.platform.CallerPermissions;
import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import io.quarkus.test.security.TestSecurity;
import io.restassured.specification.RequestSpecification;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The refusals of query with the target {@code section}, and those the two
 * targets share, each raised on this verb (C8.8), against the running service
 * and PostgreSQL under the real roles (C22.3): the code, the status and the
 * offenders as the order of the step names them, on every way in, and no
 * refusal repeating a value the call sent. A target that is neither
 * {@code document} nor {@code section}; a field the model of the target does
 * not know, under {@code document} where it follows {@code document/}; the
 * forms the parser takes and the translation refuses; {@code count} over who
 * moved the document into the trash, in any branch; and the cursor of the
 * other target, of another listing of sections, and a text of a form that
 * names the other target.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
class QuerySectionRefusalIT {

    private static final String SCOPE = "query-section-refusal";
    private static final String SENT = "sent7d2a";
    private static final String QUOTED = "'" + SENT + "'";

    @BeforeAll
    static void layDownTheSections() {
        String scopeId = DatabaseResource.scope(SCOPE);
        QueryCalls.seeded(scopeId, "default", "refusal", Map.of(), List.of());
        for (int i = 0; i < 3; i++) {
            QueryCalls.seededSection(scopeId, "default", "refusal", "part-" + i, Map.of(), List.of("refusal:tag"));
        }
    }

    @Test
    void a_target_that_is_neither_document_nor_section_is_invalid_naming_target() {
        for (Way way : Way.values()) {
            for (String target : new String[] {"sections", "Section", SENT}) {
                refusedNaming(way, call(way, SCOPE, "default", Map.of("target", target)), "ARGUMENT_INVALID", 400,
                    "target");
            }
        }
    }

    @Test
    void a_field_the_model_of_the_target_does_not_know_is_predicate_unknown_on_both_targets() {
        Map<String, String> sections = new LinkedHashMap<>();
        for (String field : new String[] {"creator", "contributor", "body", "purpose", "summary", "folder",
            "trashed_by"}) {
            sections.put(field + " eq " + QUOTED, "filter." + field);
        }
        for (String field : new String[] {"creator", "contributor", "body", "ordinal", "protected"}) {
            sections.put("document/" + field + " eq " + QUOTED, "filter.document." + field);
        }
        sections.put("slug eq " + QUOTED + " or document/creator eq " + QUOTED, "filter.document.creator");
        Map<String, String> documents = new LinkedHashMap<>();
        for (String field : new String[] {"creator", "body", "ordinal", "size", "availability", "protected",
            "valid_until"}) {
            documents.put(field + " eq " + QUOTED, "filter." + field);
        }
        documents.put("document/slug eq " + QUOTED, "filter.document");
        for (Way way : Way.values()) {
            sections.forEach((filter, offender) -> refusedNaming(way, call(way, SCOPE, "*", Map.of("target", "section",
                "filter", filter)), "PREDICATE_UNKNOWN", 422, offender));
            documents.forEach((filter, offender) -> refusedNaming(way, call(way, SCOPE, "*", Map.of("target",
                "document", "filter", filter)), "PREDICATE_UNKNOWN", 422, offender));
        }
    }

    @Test
    void the_forms_the_parser_takes_and_the_translation_refuses_are_invalid_naming_the_field_or_the_filter() {
        Map<String, String> sections = new LinkedHashMap<>();
        sections.put("document eq null", "filter");
        sections.put("document ne null", "filter");
        sections.put("document/tags/$count gt 1", "filter.document.tags");
        sections.put("document/tags/any()", "filter.document.tags");
        sections.put("document/slug eq slug", "filter.document.slug");
        sections.put("$it/slug eq " + QUOTED, "filter");
        sections.put("$it/document/slug eq " + QUOTED, "filter");
        sections.put("protected", "filter.protected");
        sections.put("not protected", "filter.protected");
        sections.put("protected gt false", "filter.protected");
        sections.put("document in (" + QUOTED + ")", "filter");
        sections.put("derived_summary_state gt " + QUOTED, "filter.derived_summary_state");
        sections.put("derived_summary_state lt " + QUOTED, "filter.derived_summary_state");
        sections.put("contains(derived_summary_state, " + QUOTED + ")", "filter.derived_summary_state");
        sections.put("derived_summary_state eq null", "filter.derived_summary_state");
        sections.put("document/derived_summary_state ge " + QUOTED, "filter.document.derived_summary_state");
        sections.put("tolower(document/title) eq " + QUOTED, "filter.document.title");
        sections.put("size eq 1.5", "filter.size");
        sections.put("tags/any(t: contains(t, " + QUOTED + "))", "filter.tags");
        Map<String, String> documents = new LinkedHashMap<>();
        documents.put("derived_summary_state gt " + QUOTED, "filter.derived_summary_state");
        documents.put("startswith(derived_summary_state, " + QUOTED + ")", "filter.derived_summary_state");
        documents.put("derived_summary_state ne null", "filter.derived_summary_state");
        String over = String.join(" and ", Collections.nCopies(33, "document/slug ne " + QUOTED));
        for (Way way : Way.values()) {
            sections.forEach((filter, offender) -> refusedNaming(way, call(way, SCOPE, "default", Map.of("target",
                "section", "filter", filter)), "ARGUMENT_INVALID", 400, offender));
            documents.forEach((filter, offender) -> refusedNaming(way, call(way, SCOPE, "default", Map.of("target",
                "document", "filter", filter)), "ARGUMENT_INVALID", 400, offender));
            refusedNaming(way, call(way, SCOPE, "default", Map.of("target", "section", "filter", over)),
                "ARGUMENT_INVALID", 400, "filter");
        }
    }

    @Test
    void a_count_over_who_trashed_the_document_is_invalid_in_any_branch_and_the_page_answers_without_it() {
        for (Way way : Way.values()) {
            for (String filter : new String[] {"document/trashed_by eq " + QUOTED,
                "not (document/trashed_by ne " + QUOTED + ")", "slug eq " + QUOTED + " or document/trashed_by eq null",
                "document/existence eq 'trashed' and document/trashed_by ne null"}) {
                refusedNaming(way, call(way, SCOPE, "*", Map.of("target", "section", "filter", filter, "count", true)),
                    "ARGUMENT_INVALID", 400, "count");
                QueryCalls.page(way, SCOPE, "*", Map.of("target", "section", "filter", filter));
                QueryCalls.page(way, SCOPE, "*", Map.of("target", "section", "filter", filter, "count", false));
            }
            assertThat(QueryCalls.page(way, SCOPE, "*", Map.of("target", "section", "filter",
                "document/trashed_at eq null", "count", true)).getLong("count")).as(way + ": no person in it")
                .isEqualTo(3L);
        }
    }

    @Test
    void the_cursor_of_the_other_target_and_of_another_listing_of_sections_is_foreign() {
        String sections = QueryCalls.page(Way.GET, SCOPE, "default", Map.of("target", "section", "page_size", 1))
            .getString("next_cursor");
        assertThat(sections).isNotBlank();
        String filtered = QueryCalls.page(Way.GET, SCOPE, "default", Map.of("target", "section", "page_size", 1,
            "filter", "tags/any(t: t eq 'refusal:tag')")).getString("next_cursor");
        assertThat(filtered).isNotBlank();
        QueryCalls.seeded(DatabaseResource.scope(SCOPE), "default", "refusal-second", Map.of(), List.of());
        String documents = QueryCalls.page(Way.GET, SCOPE, "default", Map.of("target", "document", "page_size", 1))
            .getString("next_cursor");
        assertThat(documents).isNotBlank();
        for (Way way : Way.values()) {
            refusedNaming(way, call(way, SCOPE, "default", Map.of("target", "document", "after", sections)),
                "CURSOR_FOREIGN", 400, "after");
            refusedNaming(way, call(way, SCOPE, "default", Map.of("target", "section", "after", documents)),
                "CURSOR_FOREIGN", 400, "after");
            refusedNaming(way, call(way, SCOPE, "*", Map.of("target", "section", "after", sections)),
                "CURSOR_FOREIGN", 400, "after");
            refusedNaming(way, call(way, SCOPE, "default", Map.of("target", "section", "after", sections, "sort",
                "created_at")), "CURSOR_FOREIGN", 400, "after");
            refusedNaming(way, call(way, SCOPE, "default", Map.of("target", "section", "after", sections,
                "direction", "desc")), "CURSOR_FOREIGN", 400, "after");
            refusedNaming(way, call(way, SCOPE, "default", Map.of("target", "section", "after", filtered)),
                "CURSOR_FOREIGN", 400, "after");
            refusedNaming(way, call(way, SCOPE, "default", Map.of("target", "section", "after", sections, "filter",
                "slug ne " + QUOTED)), "CURSOR_FOREIGN", 400, "after");
            refusedNaming(way, call(way, "no-such-scope-" + SENT.length(), "default", Map.of("target", "section",
                "after", sections, "filter", "creator eq " + QUOTED)), "CURSOR_FOREIGN", 400, "after");
            assertThat(QueryCalls.page(way, SCOPE, "default", Map.of("target", "section", "after", sections))
                .getList("objects")).as(way + ": its own listing goes on").isNotEmpty();
        }
    }

    @Test
    void a_text_of_a_form_that_names_the_other_target_is_malformed() {
        String tenant = DatabaseResource.TENANT;
        String sectionsInD2 = encode(String.join("|", "d2", tenant, SCOPE, "default", "section", "slug", "asc",
            PageCursor.UNFILTERED, "2026-12-14T06:00:00Z", "default", SENT));
        String documentsInD3 = encode(String.join("|", "d3", tenant, SCOPE, "default", "document", "slug", "asc",
            PageCursor.UNFILTERED, "2026-12-14T06:00:00Z", "default", "refusal", SENT));
        String sectionsInD1 = encode(String.join("|", "d1", tenant, SCOPE, "default", "section", "slug", "asc",
            "2026-12-14T06:00:00Z", SENT));
        for (Way way : Way.values()) {
            for (String target : new String[] {"section", "document"}) {
                for (String cursor : new String[] {sectionsInD2, documentsInD3, sectionsInD1}) {
                    refusedNaming(way, call(way, SCOPE, "default", Map.of("target", target, "after", cursor)),
                        "CURSOR_MALFORMED", 400, "after");
                }
            }
        }
    }

    @Test
    void every_code_the_declaration_names_for_query_is_raised_on_it_with_the_target_section() {
        Set<String> raised = new LinkedHashSet<>();
        String foreign = new PageCursor(UUID.fromString(DatabaseResource.TENANT), SENT, "default", "section",
            SortKey.SLUG, false, PageCursor.UNFILTERED, Instant.parse("2026-12-14T06:00:00Z"), "default", SENT, SENT)
            .write();
        for (Way way : Way.values()) {
            raise(raised, way, call(way, SCOPE, "default", Map.of("target", "section", SENT, 1)), "ARGUMENT_UNKNOWN",
                400);
            raise(raised, way, way == Way.MCP ? MoveCalls.mcp("documents_query", Map.of("scope", SCOPE, "target",
                "section")) : call(way, SCOPE, "default", Map.of("filter", "slug eq " + QUOTED)), "ARGUMENT_MISSING",
                400);
            raise(raised, way, call(way, SCOPE, "default", Map.of("target", "section", "filter",
                "document eq null")), "ARGUMENT_INVALID", 400);
            raise(raised, way, call(way, "Query-" + SENT, "default", Map.of("target", "section")),
                "ADDRESS_MALFORMED", 400);
            raise(raised, way, call(way, "no-" + SENT, "default", Map.of("target", "section")), "NOT_FOUND", 404);
            raise(raised, way, call(way, SCOPE, "x" + SENT, Map.of("target", "section")), "SELECTOR_UNDECLARED", 422);
            raise(raised, way, call(way, SCOPE, "*", Map.of("target", "section", "filter",
                "document/creator eq " + QUOTED)), "PREDICATE_UNKNOWN", 422);
            raise(raised, way, call(way, SCOPE, "default", Map.of("target", "section", "page_size", 201)),
                "PAGE_SIZE_REJECTED", 400);
            raise(raised, way, call(way, SCOPE, "default", Map.of("target", "section", "after", foreign)),
                "CURSOR_FOREIGN", 400);
            raise(raised, way, call(way, SCOPE, "default", Map.of("target", "section", "after", SENT)),
                "CURSOR_MALFORMED", 400);
            raise(raised, way, call(way, SCOPE, "default", Map.of("target", "section", "sort", SENT)),
                "SORT_UNDECLARED", 400);
        }
        DatabaseResource.execute("REVOKE SELECT ON documents.section FROM " + DatabaseResource.RUNTIME);
        try {
            for (Way way : Way.values()) {
                raise(raised, way, call(way, SCOPE, "default", Map.of("target", "section", "filter",
                    "slug ne " + QUOTED)), "UNEXPECTED_FAILURE", 500);
            }
        } finally {
            DatabaseResource.execute("GRANT SELECT ON documents.section TO " + DatabaseResource.RUNTIME);
        }
        assertThat(QueryCalls.page(Way.GET, SCOPE, "default", Map.of("target", "section")).getList("objects"))
            .as("the grant back, the query of sections answers").isNotEmpty();

        List<String> declared = given().get("/api/declaration").jsonPath()
            .getList("calls.find { it.rest_name == 'query' }.refusals");
        assertThat(new ArrayList<>(raised)).as("every code declared for query, and none beyond")
            .containsExactlyInAnyOrderElementsOf(declared);
    }

    /** A query on {@code way} with exactly {@code arguments}, the target among them where the test sends it. */
    private static MoveCalls.Answer call(Way way, String scope, String folder, Map<String, Object> arguments) {
        return switch (way) {
            case GET -> {
                RequestSpecification call = given().redirects().follow(false);
                arguments.forEach(call::queryParam);
                yield MoveCalls.rest(call.get("/api/" + scope + "/" + folder));
            }
            case BODY -> MoveCalls.rest(SectionCalls.json().redirects().follow(false)
                .body(SectionCalls.text(arguments)).post("/api/" + scope + "/" + folder + "/$query"));
            case MCP -> {
                Map<String, Object> tool = new LinkedHashMap<>();
                tool.put("scope", scope);
                tool.put("folder", folder);
                tool.putAll(arguments);
                yield MoveCalls.mcp("documents_query", tool);
            }
        };
    }

    /** That {@code answer} is the refusal {@code reason} of query, repeating no value sent; records the code. */
    private static void raise(Set<String> raised, Way way, MoveCalls.Answer answer, String reason, int status) {
        MoveCalls.refused(way == Way.MCP ? OutlineCalls.Surface.MCP : OutlineCalls.Surface.REST, answer, reason,
            status);
        assertThat(answer.raw()).as(way + " " + reason + ": no refusal repeats a value the call sent")
            .doesNotContain(SENT);
        if (!reason.equals("NOT_FOUND")) {
            assertThat(answer.body().getString("data.attempted")).as(answer.raw())
                .isEqualTo(way == Way.MCP ? "documents_query" : "query");
        }
        raised.add(reason);
    }

    private static void refusedNaming(Way way, MoveCalls.Answer answer, String reason, int status, String offender) {
        MoveCalls.refused(way == Way.MCP ? OutlineCalls.Surface.MCP : OutlineCalls.Surface.REST, answer, reason,
            status);
        assertThat(answer.body().getList("data.offenders")).as(way + ": " + answer.raw()).containsExactly(offender);
        assertThat(answer.raw()).as(way + ": no refusal repeats a value the call sent").doesNotContain(SENT);
    }

    private static String encode(String text) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(text.getBytes(StandardCharsets.UTF_8));
    }
}
