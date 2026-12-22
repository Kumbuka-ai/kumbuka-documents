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
import java.util.Set;
import java.util.function.Supplier;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The refusals of {@code tag_attach} and {@code tag_detach} on REST and on MCP,
 * against the running service and PostgreSQL under the real roles, with the
 * platform's two read contracts staged (C22.3; ADR-0054, REA-0001 A2, A3), each
 * with the proof that {@code tag_attachment} is as it was: every form a token
 * may not take, decided before the scope (ADR-0054 C18, C1.3); a token the
 * scope does not declare -- one only another visible scope declares, one only
 * a scope of another tenant declares -- and a withdrawn one on an attach,
 * carried or not (ADR-0054 C11 to C13, C20 to C22); the check order of the two
 * calls: the scope's visibility, the vocabulary, the resolution of the object,
 * the permission, the lock of the scope, the object under its lock and its
 * state (C1.3, C8.7); a document in the trash and every section of it, an
 * archived and a protected section (REA-0001 A3); a former address of a
 * document and of a section (REA-0001 A1); an unexpected failure; and every
 * code the declaration names for each of the two calls raised on exactly that
 * call (C8.8). No refusal gives the token it was sent back (DEC-0043 R18).
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
class TagRefusalIT {

    private static final String SEEDED = "tagref-seeded";
    private static final String TIME = "2026-12-14T06:00:00Z";
    private static final String DECLARED = "tagref-declared";
    private static final String WITHDRAWN = "tagref-withdrawn";
    private static final String ELSEWHERE = "tagref-elsewhere";
    private static final String FOREIGN = "tagref-foreign";
    private static final List<String> VERBS = List.of("tag_attach", "tag_detach");

    @BeforeAll
    static void theVocabularyAndTheObjects() {
        for (String scope : List.of(DatabaseResource.VISIBLE_ID, DatabaseResource.LOCKED_ID,
                DatabaseResource.ARCHIVED_ID)) {
            DatabaseResource.declare(scope, DECLARED, "declared");
            seed(DatabaseResource.TENANT, scope, SEEDED);
        }
        DatabaseResource.declare(DatabaseResource.VISIBLE_ID, WITHDRAWN, "withdrawn");
        DatabaseResource.declare(DatabaseResource.ARCHIVED_ID, ELSEWHERE, "declared");
        DatabaseResource.declare(DatabaseResource.PRIVATE_ID, ELSEWHERE, "declared");
        DatabaseResource.declare(DatabaseResource.OTHER_TENANT, DatabaseResource.OTHER_ID, FOREIGN, "declared");
        seed(DatabaseResource.OTHER_TENANT, DatabaseResource.OTHER_ID, SEEDED);
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    void every_form_a_token_may_not_take_is_refused_before_the_scope_and_never_folded() {
        DatabaseResource.declare(DatabaseResource.VISIBLE_ID, "tagref-upper", "declared");
        Map<String, Object> invalid = new LinkedHashMap<>();
        invalid.put("empty", "");
        invalid.put("upper case", "Tagref-upper");
        invalid.put("underscore", "tagref_declared");
        invalid.put("leading hyphen", "-tagref");
        invalid.put("64 characters", "t".repeat(64));
        invalid.put("blank inside", "tagref declared");
        invalid.put("a number", 7);
        invalid.put("an object", Map.of("token", DECLARED));
        for (String verb : VERBS) {
            for (Surface surface : Surface.values()) {
                for (String scope : List.of(DatabaseResource.VISIBLE, DatabaseResource.OTHER)) {
                    for (Map.Entry<String, Object> form : invalid.entrySet()) {
                        refused(surface, () -> TagCalls.call(surface, verb, scope, SEEDED, form.getValue()),
                            "ARGUMENT_INVALID", 400, verb, List.of("tag"));
                    }
                    refused(surface, () -> TagCalls.call(surface, verb, scope, SEEDED, null), "ARGUMENT_MISSING", 400,
                        verb, List.of("tag"));
                    refused(surface, () -> TagCalls.call(surface, verb, scope, SEEDED, TagCalls.ABSENT),
                        "ARGUMENT_MISSING", 400, verb, List.of("tag"));
                }
            }
        }
        assertThat(TagCalls.onDocument(SEEDED)).as("the upper-case token was folded onto none").isZero();
        String longest = "t".repeat(63);
        DatabaseResource.declare(DatabaseResource.VISIBLE_ID, longest, "declared");
        TagCalls.tagged(Surface.REST, TagCalls.attach(Surface.REST, SEEDED, longest), List.of(longest));
        TagCalls.tagged(Surface.MCP, TagCalls.detach(Surface.MCP, SEEDED, longest), List.of());
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    void a_token_the_scope_does_not_declare_is_value_undeclared_on_both_calls() {
        SectionCalls.document("tagref-undeclared");
        SectionCalls.laid("tagref-undeclared", "intro", "Intro", "Body.");
        for (String verb : VERBS) {
            for (Surface surface : Surface.values()) {
                for (String path : List.of("tagref-undeclared", "tagref-undeclared/intro")) {
                    for (String token : List.of("tagref-never", ELSEWHERE, FOREIGN)) {
                        refused(surface, () -> TagCalls.call(surface, verb, DatabaseResource.VISIBLE, path, token),
                            "VALUE_UNDECLARED", 422, verb, List.of("tag"));
                    }
                }
            }
        }
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    void a_withdrawn_token_takes_no_attachment_carried_or_not() {
        SectionCalls.document("tagref-withdrawn");
        SectionCalls.laid("tagref-withdrawn", "intro", "Intro", "Body.");
        for (Surface surface : Surface.values()) {
            for (String path : List.of("tagref-withdrawn", "tagref-withdrawn/intro")) {
                refused(surface, () -> TagCalls.attach(surface, path, WITHDRAWN), "VALUE_WITHDRAWN", 422, "tag_attach",
                    List.of("tag"));
            }
        }
        DatabaseResource.declare(DatabaseResource.VISIBLE_ID, "tagref-carried", "declared");
        for (String path : List.of("tagref-withdrawn", "tagref-withdrawn/intro")) {
            TagCalls.tagged(Surface.REST, TagCalls.attach(Surface.REST, path, "tagref-carried"),
                List.of("tagref-carried"));
        }
        DatabaseResource.declare(DatabaseResource.VISIBLE_ID, "tagref-carried", "withdrawn");
        for (Surface surface : Surface.values()) {
            for (String path : List.of("tagref-withdrawn", "tagref-withdrawn/intro")) {
                refused(surface, () -> TagCalls.attach(surface, path, "tagref-carried"), "VALUE_WITHDRAWN", 422,
                    "tag_attach", List.of("tag"));
            }
        }
        assertThat(TagCalls.onDocument("tagref-withdrawn") + TagCalls.onSection("tagref-withdrawn", "intro"))
            .as("the attachments carried stay").isEqualTo(2);
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    void the_scope_comes_before_the_vocabulary_and_the_vocabulary_before_the_object() {
        for (String verb : VERBS) {
            for (Surface surface : Surface.values()) {
                for (String scope : List.of(DatabaseResource.PRIVATE, DatabaseResource.OTHER, "tagref-nowhere")) {
                    refused(surface, () -> TagCalls.call(surface, verb, scope, SEEDED, "tagref-never"), "NOT_FOUND", 404,
                        verb, List.of());
                }
                for (String path : List.of("tagref-absent", SEEDED + "/absent", "tagref-absent/intro")) {
                    refused(surface, () -> TagCalls.call(surface, verb, DatabaseResource.VISIBLE, path, "tagref-never"),
                        "VALUE_UNDECLARED", 422, verb, List.of("tag"));
                    refused(surface, () -> TagCalls.call(surface, verb, DatabaseResource.VISIBLE, path, DECLARED),
                        "NOT_FOUND", 404, verb, List.of());
                }
            }
        }
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.READER,
        augmentors = CallerPermissions.class)
    void the_reader_learns_the_vocabulary_and_is_refused_with_scope_read_only_also_in_a_locked_scope() {
        for (String verb : VERBS) {
            for (Surface surface : Surface.values()) {
                for (String scope : List.of(DatabaseResource.VISIBLE, DatabaseResource.LOCKED)) {
                    for (String path : List.of(SEEDED, SEEDED + "/intro")) {
                        refused(surface, () -> TagCalls.call(surface, verb, scope, path, DECLARED), "SCOPE_READ_ONLY",
                            403, verb, List.of());
                        refused(surface, () -> TagCalls.call(surface, verb, scope, path, "tagref-never"),
                            "VALUE_UNDECLARED", 422, verb, List.of("tag"));
                    }
                    refused(surface, () -> TagCalls.call(surface, verb, scope, "tagref-absent", DECLARED), "NOT_FOUND",
                        404, verb, List.of());
                }
            }
        }
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.FOREIGN_ROLE,
        augmentors = CallerPermissions.class)
    void a_caller_without_a_permission_of_the_service_sees_no_scope() {
        for (String verb : VERBS) {
            for (Surface surface : Surface.values()) {
                refused(surface, () -> TagCalls.call(surface, verb, DatabaseResource.VISIBLE, SEEDED, DECLARED),
                    "NOT_FOUND", 404, verb, List.of());
            }
        }
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    void the_owner_is_refused_by_a_locked_and_a_retired_scope_with_scope_locked() {
        for (String verb : VERBS) {
            for (Surface surface : Surface.values()) {
                for (String scope : List.of(DatabaseResource.LOCKED, DatabaseResource.ARCHIVED)) {
                    for (String path : List.of(SEEDED, SEEDED + "/intro")) {
                        refused(surface, () -> TagCalls.call(surface, verb, scope, path, DECLARED), "SCOPE_LOCKED", 409,
                            verb, List.of());
                    }
                }
            }
        }
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    void a_document_in_the_trash_and_an_archived_or_protected_section_refuse_both_calls() {
        SectionCalls.document("tagref-trashed");
        SectionCalls.laid("tagref-trashed", "intro", "Intro", "Body.");
        SectionCalls.trash("tagref-trashed");
        SectionCalls.document("tagref-frozen");
        SectionCalls.laid("tagref-frozen", "archived", "Archived", "Body.");
        SectionCalls.laid("tagref-frozen", "protected", "Protected", "Body.");
        SectionCalls.freeze("tagref-frozen", "archived", "availability = 'archived'");
        SectionCalls.freeze("tagref-frozen", "protected", "protected = true");
        for (String verb : VERBS) {
            for (Surface surface : Surface.values()) {
                for (String path : List.of("tagref-trashed", "tagref-trashed/intro", "tagref-frozen/archived",
                        "tagref-frozen/protected")) {
                    refused(surface, () -> TagCalls.call(surface, verb, DatabaseResource.VISIBLE, path, DECLARED),
                        "TRANSITION_REFUSED", 409, verb, List.of());
                }
            }
        }
        TagCalls.tagged(Surface.REST, TagCalls.attach(Surface.REST, "tagref-frozen", DECLARED), List.of(DECLARED));
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    void a_former_address_of_a_document_and_of_a_section_is_address_moved_on_both_calls() {
        SectionCalls.document("tagref-current");
        SectionCalls.laid("tagref-current", "intro", "Intro", "Body.");
        MoveCalls.redirect("tagref-former", "tagref-current");
        for (String verb : VERBS) {
            for (Surface surface : Surface.values()) {
                for (String path : List.of("tagref-former", "tagref-former/intro")) {
                    MoveCalls.Answer moved = refused(surface, () -> TagCalls.call(surface, verb, DatabaseResource.VISIBLE,
                        path, DECLARED), "ADDRESS_MOVED", 409, verb, List.of());
                    assertThat(moved.body().getList("data.next.call")).as(moved.raw())
                        .containsExactly((surface == Surface.MCP ? "documents_read " : "read ")
                            + MoveCalls.address(path.replace("tagref-former", "tagref-current")));
                }
            }
        }
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    void every_code_declared_for_tag_attach_is_raised_on_it() {
        everyDeclaredCode("tag_attach");
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    void every_code_declared_for_tag_detach_is_raised_on_it() {
        everyDeclaredCode("tag_detach");
    }

    /**
     * Raises on {@code verb} every code the declaration names for it, but
     * {@code SCOPE_READ_ONLY}, which the reader's test raises on the same call,
     * and holds the codes raised against that list (C8.8).
     */
    private static void everyDeclaredCode(String verb) {
        String document = "tagref-codes-" + verb.replace('_', '-');
        SectionCalls.document(document);
        SectionCalls.laid(document, "intro", "Intro", "Body.");
        SectionCalls.document(document + "-trashed");
        SectionCalls.trash(document + "-trashed");
        MoveCalls.redirect(document + "-former", document);
        Set<String> raised = new LinkedHashSet<>();
        Map<String, Object> unknown = new LinkedHashMap<>();
        unknown.put("address", MoveCalls.address(document));
        unknown.put("tag", DECLARED);
        unknown.put("conflict_token", TIME);
        raised.add(refused(Surface.MCP, () -> TagCalls.mcp(verb, unknown), "ARGUMENT_UNKNOWN", 400, verb, List.of())
            .reason());
        unknown.remove("conflict_token");
        unknown.put("idempotency_key", "tagref-key");
        raised.add(refused(Surface.MCP, () -> TagCalls.mcp(verb, unknown), "ARGUMENT_UNKNOWN", 400, verb, List.of())
            .reason());
        raised.add(refused(Surface.REST, () -> MoveCalls.rest(SectionCalls.json().body("{\"tag\":\"" + DECLARED
            + "\",\"fields\":{}}").post(SectionCalls.FOLDER + "/" + document + ":" + verb)), "ARGUMENT_UNKNOWN", 400,
            verb, List.of()).reason());
        raised.add(refused(Surface.MCP, () -> TagCalls.mcp(verb, Map.of("tag", DECLARED)), "ARGUMENT_MISSING", 400, verb,
            List.of("address")).reason());
        raised.add(refused(Surface.REST, () -> TagCalls.call(Surface.REST, verb, DatabaseResource.VISIBLE, document,
            "Tagref"), "ARGUMENT_INVALID", 400, verb, List.of("tag")).reason());
        raised.add(refused(Surface.MCP, () -> TagCalls.mcp(verb, Map.of("address", "documents://"
            + DatabaseResource.VISIBLE + "/default/Upper", "tag", DECLARED)), "ADDRESS_MALFORMED", 400, verb,
            List.of()).reason());
        raised.add(refused(Surface.MCP, () -> TagCalls.mcp(verb, Map.of("address", "documents://"
            + DatabaseResource.VISIBLE + "/default", "tag", DECLARED)), "ADDRESS_TRUNCATED", 405, verb, List.of())
            .reason());
        raised.add(refused(Surface.REST, () -> TagCalls.call(Surface.REST, verb, DatabaseResource.VISIBLE, document,
            "tagref-never"), "VALUE_UNDECLARED", 422, verb, List.of("tag")).reason());
        if (verb.equals("tag_attach")) {
            raised.add(refused(Surface.REST, () -> TagCalls.call(Surface.REST, verb, DatabaseResource.VISIBLE, document,
                WITHDRAWN), "VALUE_WITHDRAWN", 422, verb, List.of("tag")).reason());
        } else {
            TagCalls.tagged(Surface.REST, TagCalls.call(Surface.REST, verb, DatabaseResource.VISIBLE, document,
                WITHDRAWN), List.of());
        }
        raised.add(refused(Surface.REST, () -> TagCalls.call(Surface.REST, verb, DatabaseResource.VISIBLE,
            document + "/absent", DECLARED), "NOT_FOUND", 404, verb, List.of()).reason());
        raised.add(refused(Surface.REST, () -> TagCalls.call(Surface.REST, verb, DatabaseResource.LOCKED, SEEDED,
            DECLARED), "SCOPE_LOCKED", 409, verb, List.of()).reason());
        raised.add(refused(Surface.REST, () -> TagCalls.call(Surface.REST, verb, DatabaseResource.VISIBLE,
            document + "-trashed", DECLARED), "TRANSITION_REFUSED", 409, verb, List.of()).reason());
        raised.add(refused(Surface.REST, () -> TagCalls.call(Surface.REST, verb, DatabaseResource.VISIBLE,
            document + "-former", DECLARED), "ADDRESS_MOVED", 409, verb, List.of()).reason());
        DatabaseResource.execute("REVOKE SELECT ON platform.tag_access FROM " + DatabaseResource.RUNTIME);
        try {
            raised.add(refused(Surface.REST, () -> TagCalls.call(Surface.REST, verb, DatabaseResource.VISIBLE, document,
                DECLARED), "UNEXPECTED_FAILURE", 500, verb, List.of()).reason());
        } finally {
            DatabaseResource.execute("GRANT SELECT ON platform.tag_access TO " + DatabaseResource.RUNTIME);
        }
        raised.add("SCOPE_READ_ONLY");

        JsonPath declaration = given().get("/api/declaration").jsonPath();
        List<String> declared = declaration.getList("calls.find { it.rest_name == '" + verb + "' }.refusals");
        assertThat(new ArrayList<>(raised)).as("every code declared for " + verb + ", and none beyond")
            .containsExactlyInAnyOrderElementsOf(declared);
        TagCalls.tagged(Surface.REST, TagCalls.call(Surface.REST, verb, DatabaseResource.VISIBLE, document,
            DECLARED), verb.equals("tag_attach") ? List.of(DECLARED) : List.of());
    }

    /**
     * Makes {@code call}, and holds that its answer is the refusal
     * {@code reason} of the call {@code verb}, on REST with {@code status},
     * naming {@code offenders} where it names any and the call it refused
     * under {@code data.attempted}, without a token the tests send, and that
     * {@code tag_attachment} is as it was before the call.
     */
    private static MoveCalls.Answer refused(Surface surface, Supplier<MoveCalls.Answer> call, String reason,
                                            int status, String verb, List<String> offenders) {
        String before = TagCalls.attachments();
        MoveCalls.Answer answer = call.get();
        MoveCalls.refused(surface, answer, reason, status);
        if (!reason.equals("NOT_FOUND")) {
            assertThat(answer.body().getString("data.attempted")).as(answer.raw())
                .isEqualTo(surface == Surface.MCP ? "documents_" + verb : verb);
        }
        if (!offenders.isEmpty()) {
            assertThat(answer.body().getList("data.offenders")).as(answer.raw())
                .containsExactlyElementsOf(offenders);
        }
        for (String token : List.of("tagref-never", ELSEWHERE, FOREIGN, WITHDRAWN, DECLARED, "tagref-carried")) {
            assertThat(answer.body().prettify()).as("the refusal names no token it was sent: " + answer.raw())
                .doesNotContain(token + "\"");
        }
        assertThat(TagCalls.attachments()).as("the refused " + verb + " wrote nothing to tag_attachment: "
            + answer.raw()).isEqualTo(before);
        return answer;
    }

    /**
     * A document {@code slug} with the section {@code intro} in the scope
     * {@code scope} of {@code tenant}, laid down once, past every policy: the
     * object of the refusals in a scope no call of the writer can write in.
     */
    private static void seed(String tenant, String scope, String slug) {
        DatabaseResource.execute("INSERT INTO documents.document (id, tenant_id, scope_id, folder, slug, title, "
            + "purpose, language, existence, version, conflict_token, created_at, updated_at) SELECT "
            + "gen_random_uuid(), '" + tenant + "', '" + scope + "', 'default', '" + slug + "', 't', 'p', 'en', "
            + "'live', 1, '" + TIME + "', '" + TIME + "', '" + TIME + "' WHERE NOT EXISTS (SELECT 1 FROM "
            + "documents.document WHERE scope_id = '" + scope + "' AND slug = '" + slug + "')");
        DatabaseResource.execute("INSERT INTO documents.section (id, tenant_id, scope_id, document_id, slug, "
            + "ordinal, title, body, language_effective, availability, protected, existence, version, "
            + "conflict_token, created_at, updated_at) SELECT gen_random_uuid(), d.tenant_id, d.scope_id, d.id, "
            + "'intro', 1, 't', 'b', 'en', 'active', false, 'live', 1, '" + TIME + "', '" + TIME + "', '" + TIME
            + "' FROM documents.document d WHERE d.scope_id = '" + scope + "' AND d.slug = '" + slug + "' AND NOT "
            + "EXISTS (SELECT 1 FROM documents.section s WHERE s.document_id = d.id AND s.slug = 'intro')");
    }
}
