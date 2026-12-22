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
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.IntStream;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The refusals of {@code derive} on REST and on MCP, against the running
 * service and PostgreSQL under the real roles (C22.3; REA-0001 A2, A3), each
 * with the proof that {@code machine_field} is as it was: every form the
 * fields, the model, the node and the input version may not take, decided
 * before the scope (C1.3, C7.8); the check order of the call -- the scope's
 * visibility, the resolution of the object, the permission, the lock of the
 * scope, the object under its lock and its state, the input version against
 * the version of the object (C1.3, C8.7); a reader refused with
 * {@code SCOPE_READ_ONLY}, also in a locked scope; a document in the trash
 * and every section of it, an archived and a protected section (REA-0001 A3);
 * a former address of a document and of a section (REA-0001 A1); a conflict
 * token and an idempotency key as unknown arguments; an unexpected failure;
 * and every code the declaration names for the call raised on exactly this
 * call (C8.8). No refusal gives the model it was sent back (DEC-0043 R18).
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
class DeriveRefusalIT {

    private static final String SEEDED = "deriveref-seeded";
    private static final String MARKED_MODEL = "deriveref-model-7c1e";
    private static final String TIME = "2026-12-14T06:00:00Z";

    @BeforeAll
    static void theObjects() {
        for (String scope : List.of(DatabaseResource.VISIBLE_ID, DatabaseResource.LOCKED_ID,
                DatabaseResource.ARCHIVED_ID, DatabaseResource.PRIVATE_ID)) {
            DeriveCalls.seed(scope, SEEDED);
        }
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    void every_form_the_fields_may_not_take_is_refused_before_the_scope() {
        for (Surface surface : Surface.values()) {
            for (String scope : List.of(DatabaseResource.VISIBLE, DatabaseResource.OTHER)) {
                Map<String, Object> absent = DeriveCalls.sent(Map.of(), 1);
                absent.remove("fields");
                refused(surface, () -> DeriveCalls.call(surface, scope, SEEDED, absent), "ARGUMENT_MISSING", 400,
                    List.of("fields"));
                refused(surface, () -> DeriveCalls.call(surface, scope, SEEDED, DeriveCalls.sent(Map.of(), 1)),
                    "ARGUMENT_MISSING", 400, List.of("fields"));
                Map<String, Object> notAnObject = DeriveCalls.sent(Map.of(), 1);
                notAnObject.put("fields", 7);
                refused(surface, () -> DeriveCalls.call(surface, scope, SEEDED, notAnObject), "ARGUMENT_INVALID", 400,
                    List.of("fields"));
                for (String other : List.of("embedding", "title", "tags")) {
                    MoveCalls.Answer unknown = refused(surface, () -> DeriveCalls.call(surface, scope, SEEDED,
                        DeriveCalls.sent(DeriveCalls.fields(other, List.of(0.5, 0.25)), 1)), "ARGUMENT_UNKNOWN", 400,
                        List.of());
                    assertThat(unknown.body().getList("data.accepts")).as(unknown.raw())
                        .containsExactly("fields.summary", "fields.tag_suggestions");
                }
                for (Object summary : List.of("", "   ", "s".repeat(1501), 7, List.of("a summary"))) {
                    refused(surface, () -> DeriveCalls.call(surface, scope, SEEDED,
                        DeriveCalls.sent(DeriveCalls.fields("summary", summary), 1)), "ARGUMENT_INVALID", 400,
                        List.of("fields.summary"));
                }
                List<String> twentyOne = IntStream.range(0, 21).mapToObj(i -> "deriveref-" + i).toList();
                for (Object suggestions : List.of(List.of(), twentyOne, List.of("Deriveref-upper"),
                        List.of("deriveref_under"), List.of("-deriveref"), List.of("t".repeat(64)), List.of(7),
                        "deriveref-text", Map.of("token", "deriveref"))) {
                    refused(surface, () -> DeriveCalls.call(surface, scope, SEEDED,
                        DeriveCalls.sent(DeriveCalls.fields("tag_suggestions", suggestions), 1)), "ARGUMENT_INVALID",
                        400, List.of("fields.tag_suggestions"));
                }
            }
        }
        List<String> twenty = IntStream.range(0, 20).mapToObj(i -> "deriveref-" + i).toList();
        Map<String, Object> longest = new LinkedHashMap<>();
        longest.put("summary", "s".repeat(1500));
        longest.put("tag_suggestions", twenty);
        JsonPath taken = DeriveCalls.derived(Surface.REST, DeriveCalls.derive(Surface.REST, SEEDED, longest, 1));
        assertThat(taken.getList("fields.derived.tag_suggestions.value")).hasSize(20);
        assertThat(taken.getString("fields.derived.summary.value")).hasSize(1500);
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    void every_form_the_model_the_node_and_the_input_version_may_not_take_is_refused_before_the_scope() {
        Map<String, Object> fields = DeriveCalls.fields("summary", "A summary.");
        for (Surface surface : Surface.values()) {
            for (String scope : List.of(DatabaseResource.VISIBLE, DatabaseResource.OTHER)) {
                for (String member : List.of("model", "input_version")) {
                    Map<String, Object> missing = DeriveCalls.sent(fields, 1);
                    missing.remove(member);
                    refused(surface, () -> DeriveCalls.call(surface, scope, SEEDED, missing), "ARGUMENT_MISSING", 400,
                        List.of(member));
                }
                for (String member : List.of("model", "node")) {
                    for (Object value : List.of("", "  ", "m".repeat(201), 7)) {
                        Map<String, Object> sent = DeriveCalls.sent(fields, 1);
                        sent.put(member, value);
                        refused(surface, () -> DeriveCalls.call(surface, scope, SEEDED, sent), "ARGUMENT_INVALID",
                            400, List.of(member));
                    }
                }
                for (Object value : List.of(0, -1, 1.5, "1", List.of(1))) {
                    Map<String, Object> sent = DeriveCalls.sent(fields, 1);
                    sent.put("input_version", value);
                    refused(surface, () -> DeriveCalls.call(surface, scope, SEEDED, sent), "ARGUMENT_INVALID", 400,
                        List.of("input_version"));
                }
            }
            Map<String, Object> longest = DeriveCalls.sent(fields, 1);
            longest.put("model", "m".repeat(200));
            longest.put("node", "n".repeat(200));
            DeriveCalls.derived(surface, DeriveCalls.call(surface, DatabaseResource.VISIBLE, SEEDED, longest));
        }
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    void an_input_version_above_the_version_of_the_object_is_refused_once_the_object_is_resolved() {
        SectionCalls.document("deriveref-version");
        SectionCalls.laid("deriveref-version", "intro", "Intro", "Body.");
        for (Surface surface : Surface.values()) {
            for (String path : List.of("deriveref-version", "deriveref-version/intro")) {
                refused(surface, () -> DeriveCalls.derive(surface, path, DeriveCalls.fields("summary", "A summary."),
                    2), "ARGUMENT_INVALID", 400, List.of("input_version"));
                refused(surface, () -> DeriveCalls.derive(surface, "deriveref-absent", DeriveCalls.fields("summary",
                    "A summary."), 99), "NOT_FOUND", 404, List.of());
            }
        }
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    void an_invisible_and_an_absent_scope_and_an_absent_object_are_not_found() {
        for (Surface surface : Surface.values()) {
            for (String scope : List.of(DatabaseResource.PRIVATE, DatabaseResource.OTHER, "deriveref-nowhere")) {
                refused(surface, () -> DeriveCalls.call(surface, scope, SEEDED, marked()), "NOT_FOUND", 404, List.of());
            }
            for (String path : List.of("deriveref-absent", SEEDED + "/absent", "deriveref-absent/intro")) {
                refused(surface, () -> DeriveCalls.call(surface, DatabaseResource.VISIBLE, path, marked()), "NOT_FOUND",
                    404, List.of());
            }
        }
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.READER,
        augmentors = CallerPermissions.class)
    void the_reader_is_refused_with_scope_read_only_also_in_a_locked_scope() {
        for (Surface surface : Surface.values()) {
            for (String scope : List.of(DatabaseResource.VISIBLE, DatabaseResource.LOCKED)) {
                for (String path : List.of(SEEDED, SEEDED + "/intro")) {
                    refused(surface, () -> DeriveCalls.call(surface, scope, path, marked()), "SCOPE_READ_ONLY", 403,
                        List.of());
                }
                refused(surface, () -> DeriveCalls.call(surface, scope, "deriveref-absent", marked()), "NOT_FOUND",
                    404, List.of());
            }
            JsonPath read = MoveCalls.read(surface, SEEDED, "meta", Optional.empty()).body();
            assertThat(read.getString("address")).as("the reader reads what it may not derive: " + read.prettify())
                .isEqualTo(MoveCalls.address(SEEDED));
        }
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.FOREIGN_ROLE,
        augmentors = CallerPermissions.class)
    void a_caller_without_a_permission_of_the_service_sees_no_scope() {
        for (Surface surface : Surface.values()) {
            refused(surface, () -> DeriveCalls.call(surface, DatabaseResource.VISIBLE, SEEDED, marked()), "NOT_FOUND",
                404, List.of());
        }
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    void the_owner_is_refused_by_a_locked_and_a_retired_scope_with_scope_locked() {
        for (Surface surface : Surface.values()) {
            for (String scope : List.of(DatabaseResource.LOCKED, DatabaseResource.ARCHIVED)) {
                for (String path : List.of(SEEDED, SEEDED + "/intro")) {
                    refused(surface, () -> DeriveCalls.call(surface, scope, path, marked()), "SCOPE_LOCKED", 409,
                        List.of());
                }
            }
        }
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    void a_document_in_the_trash_and_an_archived_or_protected_section_refuse_the_call() {
        SectionCalls.document("deriveref-trashed");
        SectionCalls.laid("deriveref-trashed", "intro", "Intro", "Body.");
        SectionCalls.trash("deriveref-trashed");
        SectionCalls.document("deriveref-frozen");
        SectionCalls.laid("deriveref-frozen", "archived", "Archived", "Body.");
        SectionCalls.laid("deriveref-frozen", "protected", "Protected", "Body.");
        SectionCalls.freeze("deriveref-frozen", "archived", "availability = 'archived'");
        SectionCalls.freeze("deriveref-frozen", "protected", "protected = true");
        for (Surface surface : Surface.values()) {
            for (String path : List.of("deriveref-trashed", "deriveref-trashed/intro", "deriveref-frozen/archived",
                    "deriveref-frozen/protected")) {
                refused(surface, () -> DeriveCalls.call(surface, DatabaseResource.VISIBLE, path, marked()),
                    "TRANSITION_REFUSED", 409, List.of());
            }
        }
        DeriveCalls.derived(Surface.REST, DeriveCalls.call(Surface.REST, DatabaseResource.VISIBLE, "deriveref-frozen",
            marked()));
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    void a_former_address_of_a_document_and_of_a_section_is_address_moved() {
        SectionCalls.document("deriveref-current");
        SectionCalls.laid("deriveref-current", "intro", "Intro", "Body.");
        MoveCalls.redirect("deriveref-former", "deriveref-current");
        for (Surface surface : Surface.values()) {
            for (String path : List.of("deriveref-former", "deriveref-former/intro")) {
                MoveCalls.Answer moved = refused(surface, () -> DeriveCalls.call(surface, DatabaseResource.VISIBLE,
                    path, marked()), "ADDRESS_MOVED", 409, List.of());
                assertThat(moved.body().getList("data.next.call")).as(moved.raw())
                    .containsExactly((surface == Surface.MCP ? "documents_read " : "read ")
                        + MoveCalls.address(path.replace("deriveref-former", "deriveref-current")));
            }
        }
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    void every_code_declared_for_derive_is_raised_on_it() {
        String document = "deriveref-codes";
        SectionCalls.document(document);
        SectionCalls.laid(document, "intro", "Intro", "Body.");
        SectionCalls.document(document + "-trashed");
        SectionCalls.trash(document + "-trashed");
        MoveCalls.redirect(document + "-former", document);
        Set<String> raised = new LinkedHashSet<>();
        Map<String, Object> unknown = new LinkedHashMap<>(marked());
        unknown.put("address", MoveCalls.address(document));
        unknown.put("conflict_token", TIME);
        raised.add(refused(Surface.MCP, () -> DeriveCalls.mcp(unknown), "ARGUMENT_UNKNOWN", 400, List.of()).reason());
        unknown.remove("conflict_token");
        unknown.put("idempotency_key", "deriveref-key");
        raised.add(refused(Surface.MCP, () -> DeriveCalls.mcp(unknown), "ARGUMENT_UNKNOWN", 400, List.of()).reason());
        Map<String, Object> body = new LinkedHashMap<>(marked());
        body.put("conflict_token", TIME);
        raised.add(refused(Surface.REST, () -> DeriveCalls.call(Surface.REST, DatabaseResource.VISIBLE, document, body),
            "ARGUMENT_UNKNOWN", 400, List.of()).reason());
        Map<String, Object> noAddress = new LinkedHashMap<>(marked());
        raised.add(refused(Surface.MCP, () -> DeriveCalls.mcp(noAddress), "ARGUMENT_MISSING", 400,
            List.of("address")).reason());
        Map<String, Object> invalid = marked();
        invalid.put("input_version", 0);
        raised.add(refused(Surface.REST, () -> DeriveCalls.call(Surface.REST, DatabaseResource.VISIBLE, document,
            invalid), "ARGUMENT_INVALID", 400, List.of("input_version")).reason());
        Map<String, Object> malformed = new LinkedHashMap<>(marked());
        malformed.put("address", "documents://" + DatabaseResource.VISIBLE + "/default/Upper");
        raised.add(refused(Surface.MCP, () -> DeriveCalls.mcp(malformed), "ADDRESS_MALFORMED", 400, List.of())
            .reason());
        Map<String, Object> truncated = new LinkedHashMap<>(marked());
        truncated.put("address", "documents://" + DatabaseResource.VISIBLE + "/default");
        raised.add(refused(Surface.MCP, () -> DeriveCalls.mcp(truncated), "ADDRESS_TRUNCATED", 405, List.of())
            .reason());
        raised.add(refused(Surface.REST, () -> DeriveCalls.call(Surface.REST, DatabaseResource.VISIBLE,
            document + "/absent", marked()), "NOT_FOUND", 404, List.of()).reason());
        raised.add(refused(Surface.REST, () -> DeriveCalls.call(Surface.REST, DatabaseResource.LOCKED, SEEDED,
            marked()), "SCOPE_LOCKED", 409, List.of()).reason());
        raised.add(refused(Surface.REST, () -> DeriveCalls.call(Surface.REST, DatabaseResource.VISIBLE,
            document + "-trashed", marked()), "TRANSITION_REFUSED", 409, List.of()).reason());
        raised.add(refused(Surface.REST, () -> DeriveCalls.call(Surface.REST, DatabaseResource.VISIBLE,
            document + "-former", marked()), "ADDRESS_MOVED", 409, List.of()).reason());
        DatabaseResource.execute("REVOKE INSERT ON documents.machine_field FROM " + DatabaseResource.RUNTIME);
        try {
            raised.add(refused(Surface.REST, () -> DeriveCalls.call(Surface.REST, DatabaseResource.VISIBLE, document,
                marked()), "UNEXPECTED_FAILURE", 500, List.of()).reason());
        } finally {
            DatabaseResource.execute("GRANT INSERT ON documents.machine_field TO " + DatabaseResource.RUNTIME);
        }
        raised.add("SCOPE_READ_ONLY");

        JsonPath declaration = given().get("/api/declaration").jsonPath();
        List<String> declared = declaration.getList("calls.find { it.rest_name == 'derive' }.refusals");
        assertThat(new ArrayList<>(raised)).as("every code declared for derive, and none beyond")
            .containsExactlyInAnyOrderElementsOf(declared);
        DeriveCalls.derived(Surface.REST, DeriveCalls.call(Surface.REST, DatabaseResource.VISIBLE, document, marked()));
    }

    /** A derive of a summary under input version 1, naming the marked model. */
    private static Map<String, Object> marked() {
        Map<String, Object> sent = DeriveCalls.sent(DeriveCalls.fields("summary", "A summary."), 1);
        sent.put("model", MARKED_MODEL);
        return sent;
    }

    /**
     * Makes {@code call}, and holds that its answer is the refusal
     * {@code reason} of derive, on REST with {@code status}, naming
     * {@code offenders} where it names any and the call it refused under
     * {@code data.attempted}, without the model it was sent, and that
     * {@code machine_field} is as it was before the call.
     */
    private static MoveCalls.Answer refused(Surface surface, Supplier<MoveCalls.Answer> call, String reason,
                                            int status, List<String> offenders) {
        String before = DeriveCalls.rows();
        MoveCalls.Answer answer = call.get();
        MoveCalls.refused(surface, answer, reason, status);
        if (!reason.equals("NOT_FOUND")) {
            assertThat(answer.body().getString("data.attempted")).as(answer.raw())
                .isEqualTo(surface == Surface.MCP ? "documents_derive" : "derive");
        }
        if (!offenders.isEmpty()) {
            assertThat(answer.body().getList("data.offenders")).as(answer.raw())
                .containsExactlyElementsOf(offenders);
        }
        assertThat(answer.body().prettify()).as("the refusal names no model it was sent: " + answer.raw())
            .doesNotContain(MARKED_MODEL);
        assertThat(DeriveCalls.rows()).as("the refused derive wrote nothing to machine_field: " + answer.raw())
            .isEqualTo(before);
        return answer;
    }
}
