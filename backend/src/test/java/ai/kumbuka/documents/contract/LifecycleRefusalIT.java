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
import io.restassured.response.Response;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static ai.kumbuka.documents.contract.LifecycleCalls.answered;
import static ai.kumbuka.documents.contract.LifecycleCalls.curate;
import static ai.kumbuka.documents.contract.LifecycleCalls.documentRow;
import static ai.kumbuka.documents.contract.LifecycleCalls.protect;
import static ai.kumbuka.documents.contract.LifecycleCalls.sectionRow;
import static ai.kumbuka.documents.contract.LifecycleCalls.trash;
import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The refusals curate, protect and trash share with write, remove and edit, on
 * REST and on MCP, against the running service and PostgreSQL under the real
 * roles, with the platform's read contract staged (C22.3; C1.3, C8.7, C10.2,
 * C10.4; REA-0001 A1): a caller who holds {@code documents-reader} alone is
 * refused with {@code SCOPE_READ_ONLY}; a scope the caller does not see
 * answers {@code NOT_FOUND}; a locked scope {@code SCOPE_LOCKED}; a former
 * address {@code ADDRESS_MOVED}, naming the read of the current address; a
 * stale token {@code CONFLICT_TOKEN_STALE} with the object as it stands; a
 * repeated idempotency key answers the object as it stands and moves nothing,
 * and refuses other arguments with {@code IDEMPOTENCY_KEY_REUSED}; and the
 * form refusals each call declares -- a missing or mistyped argument, a
 * truncated or malformed address, a missing token -- on the call itself. Every
 * refusal is shown to have written nothing by the rows compared before and
 * after.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
class LifecycleRefusalIT {

    private static final String SEEDED = "lifecycle-seeded";
    private static final String LOCKED = "lifecycle-locked";
    private static final String TOKEN = "2026-12-14T06:00:00Z";

    @BeforeAll
    static void layDownTheDocuments() {
        seed(DatabaseResource.VISIBLE_ID, SEEDED);
        seed(DatabaseResource.LOCKED_ID, LOCKED);
    }

    /** A document {@code slug} with the section intro in the scope {@code scope}, laid down once as the superuser. */
    private static void seed(String scope, String slug) {
        DatabaseResource.execute("INSERT INTO documents.document (id, tenant_id, scope_id, folder, slug, title, "
            + "purpose, language, existence, version, conflict_token, created_at, updated_at) SELECT "
            + "gen_random_uuid(), '" + DatabaseResource.TENANT + "', '" + scope + "', 'default', '" + slug
            + "', 't', 'p', 'en', 'live', 1, '" + TOKEN + "', '" + TOKEN + "', '" + TOKEN + "' WHERE NOT EXISTS "
            + "(SELECT 1 FROM documents.document WHERE scope_id = '" + scope + "' AND slug = '" + slug + "')");
        DatabaseResource.execute("INSERT INTO documents.section (id, tenant_id, scope_id, document_id, slug, "
            + "ordinal, title, body, language_effective, availability, protected, existence, version, "
            + "conflict_token, created_at, updated_at) SELECT gen_random_uuid(), d.tenant_id, d.scope_id, d.id, "
            + "'intro', 1, 't', 'b', 'en', 'active', false, 'live', 1, '" + TOKEN + "', '" + TOKEN + "', '" + TOKEN
            + "' FROM documents.document d WHERE d.scope_id = '" + scope + "' AND d.slug = '" + slug
            + "' AND NOT EXISTS (SELECT 1 FROM documents.section s WHERE s.document_id = d.id)");
        assertThat(SectionCalls.count("SELECT count(*) FROM section s JOIN document d ON d.id = s.document_id WHERE "
            + "d.scope_id = '" + scope + "' AND d.slug = '" + slug + "'")).as("the seeded section of " + slug)
            .isEqualTo(1);
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.READER,
        augmentors = CallerPermissions.class)
    void the_reader_is_refused_curate_protect_and_trash_with_scope_read_only() {
        String section = sectionRow(SEEDED, "intro");
        String document = documentRow(SEEDED);
        for (Surface surface : Surface.values()) {
            for (MoveCalls.Answer refused : List.of(
                    curate(surface, SEEDED + "/intro", TOKEN, Map.of("availability", "inactive")),
                    protect(surface, SEEDED + "/intro", TOKEN), trash(surface, SEEDED, TOKEN))) {
                MoveCalls.refused(surface, refused, "SCOPE_READ_ONLY", 403);
            }
            for (MoveCalls.Answer absent : List.of(
                    curate(surface, SEEDED + "/absent", TOKEN, Map.of("availability", "inactive")),
                    protect(surface, SEEDED + "/absent", TOKEN), trash(surface, "lifecycle-absent", TOKEN))) {
                MoveCalls.refused(surface, absent, "NOT_FOUND", 404);
            }
        }
        assertThat(sectionRow(SEEDED, "intro")).as("the reader curated and protected nothing").isEqualTo(section);
        assertThat(documentRow(SEEDED)).as("the reader moved nothing into the trash").isEqualTo(document);
    }

    @Test
    void an_invisible_scope_answers_not_found_and_a_locked_scope_scope_locked() {
        String path = "/api/" + DatabaseResource.PRIVATE + "/default/any";
        for (Response absent : List.of(given().header("If-Match", "\"" + TOKEN + "\"").post(path + "/intro:protect"),
                given().header("If-Match", "\"" + TOKEN + "\"").post(path + ":trash"),
                SectionCalls.json().header("If-Match", "\"" + TOKEN + "\"")
                    .body(SectionCalls.text(Map.of("fields", Map.of("availability", "inactive"))))
                    .post(path + "/intro:curate"))) {
            assertThat(absent.statusCode()).as(absent.asString()).isEqualTo(404);
            assertThat(absent.jsonPath().getString("reason")).isEqualTo("NOT_FOUND");
        }
        Response tool = SectionCalls.mcp("documents_trash", Map.of("address", "documents://"
            + DatabaseResource.PRIVATE + "/default/any", "conflict_token", TOKEN));
        assertThat(tool.jsonPath().getString("result.structuredContent.reason")).isEqualTo("NOT_FOUND");

        String section = sectionRow(LOCKED, "intro");
        String document = documentRow(LOCKED);
        String locked = "/api/" + DatabaseResource.LOCKED + "/default/" + LOCKED;
        for (Response refused : List.of(given().header("If-Match", "\"" + TOKEN + "\"").post(locked + "/intro:protect"),
                given().header("If-Match", "\"" + TOKEN + "\"").post(locked + ":trash"),
                SectionCalls.json().header("If-Match", "\"" + TOKEN + "\"")
                    .body(SectionCalls.text(Map.of("fields", Map.of("availability", "inactive"))))
                    .post(locked + "/intro:curate"))) {
            assertThat(refused.statusCode()).as(refused.asString()).isEqualTo(409);
            assertThat(refused.jsonPath().getString("reason")).isEqualTo("SCOPE_LOCKED");
        }
        String address = "documents://" + DatabaseResource.LOCKED + "/default/" + LOCKED;
        for (Response refused : List.of(SectionCalls.mcp("documents_trash", Map.of("address", address,
                "conflict_token", TOKEN)), SectionCalls.mcp("documents_protect", Map.of("address", address + "/intro",
                "conflict_token", TOKEN)), SectionCalls.mcp("documents_curate", Map.of("address", address + "/intro",
                "conflict_token", TOKEN, "fields", Map.of("valid_until", "2090-01-01T00:00:00Z"))))) {
            assertThat(refused.jsonPath().getString("result.structuredContent.reason")).as(refused.asString())
                .isEqualTo("SCOPE_LOCKED");
        }
        assertThat(sectionRow(LOCKED, "intro")).as("nothing curated or protected in the locked scope")
            .isEqualTo(section);
        assertThat(documentRow(LOCKED)).as("nothing moved into the trash in the locked scope").isEqualTo(document);
    }

    @Test
    void curate_protect_and_trash_on_a_former_address_are_refused_with_address_moved_on_rest() {
        former(Surface.REST);
    }

    @Test
    void curate_protect_and_trash_on_a_former_address_are_refused_with_address_moved_on_mcp() {
        former(Surface.MCP);
    }

    private static void former(Surface surface) {
        String former = "lifecycle-former-" + name(surface);
        String current = "lifecycle-current-" + name(surface);
        SectionCalls.document(former);
        String section = SectionCalls.laid(former, "intro", "Intro", "Body").getString("conflict_token");
        String document = SectionCalls.head(former).getString("conflict_token");
        MoveCalls.move(former, current);
        String sectionBefore = sectionRow(current, "intro");
        String documentBefore = documentRow(current);

        moved(surface, curate(surface, former + "/intro", section, Map.of("availability", "inactive")),
            current + "/intro", "curate");
        moved(surface, protect(surface, former + "/intro", section), current + "/intro", "protect");
        moved(surface, trash(surface, former, document), current, "trash");

        assertThat(sectionRow(current, "intro")).as("the section is untouched").isEqualTo(sectionBefore);
        assertThat(documentRow(current)).as("the document is untouched").isEqualTo(documentBefore);
    }

    @Test
    void a_stale_token_is_refused_with_the_object_as_it_stands_on_rest() {
        stale(Surface.REST);
    }

    @Test
    void a_stale_token_is_refused_with_the_object_as_it_stands_on_mcp() {
        stale(Surface.MCP);
    }

    private static void stale(Surface surface) {
        String document = "lifecycle-stale-" + name(surface);
        SectionCalls.document(document);
        String read = SectionCalls.laid(document, "intro", "Intro", "Body").getString("conflict_token");
        String current = answered(surface, curate(surface, document + "/intro", read,
            Map.of("availability", "inactive"))).body().getString("conflict_token");
        String head = SectionCalls.head(document).getString("conflict_token");
        Response edited = SectionCalls.edit(document, head, Map.of("title", "Changed"));
        assertThat(edited.statusCode()).as(edited.asString()).isEqualTo(200);
        String section = sectionRow(document, "intro");
        String row = documentRow(document);

        staleWith(surface, curate(surface, document + "/intro", read, Map.of("availability", "archived")), current,
            "curate");
        staleWith(surface, protect(surface, document + "/intro", read), current, "protect");
        staleWith(surface, trash(surface, document, head), edited.jsonPath().getString("conflict_token"), "trash");

        assertThat(sectionRow(document, "intro")).as("the section is untouched").isEqualTo(section);
        assertThat(documentRow(document)).as("the document is untouched").isEqualTo(row);
    }

    @Test
    void a_repeated_idempotency_key_answers_the_object_as_it_stands_and_refuses_other_arguments_on_rest() {
        repeated(Surface.REST);
    }

    @Test
    void a_repeated_idempotency_key_answers_the_object_as_it_stands_and_refuses_other_arguments_on_mcp() {
        repeated(Surface.MCP);
    }

    private static void repeated(Surface surface) {
        String document = "lifecycle-key-" + name(surface);
        String key = "lifecycle-" + name(surface) + "-";
        SectionCalls.document(document);
        String token = SectionCalls.laid(document, "intro", "Intro", "Body").getString("conflict_token");
        String path = document + "/intro";

        String curated = answered(surface, curate(surface, path, token, Map.of("availability", "inactive"),
            key + "curate")).body().getString("conflict_token");
        String row = sectionRow(document, "intro");
        MoveCalls.Answer again = answered(surface, curate(surface, path, token, Map.of("availability", "inactive"),
            key + "curate"));
        assertThat(again.body().getString("conflict_token")).as("the section as it stands").isEqualTo(curated);
        assertThat(again.body().getString("fields.availability")).isEqualTo("inactive");
        assertThat(sectionRow(document, "intro")).as("the repeat moves nothing").isEqualTo(row);
        MoveCalls.refused(surface, curate(surface, path, token, Map.of("availability", "archived"), key + "curate"),
            "IDEMPOTENCY_KEY_REUSED", 409);
        assertThat(sectionRow(document, "intro")).as("other arguments move nothing").isEqualTo(row);

        String guarded = answered(surface, protect(surface, path, curated, key + "protect")).body()
            .getString("conflict_token");
        row = sectionRow(document, "intro");
        assertThat(answered(surface, protect(surface, path, curated, key + "protect")).body()
            .getString("conflict_token")).as("the section as it stands").isEqualTo(guarded);
        MoveCalls.refused(surface, protect(surface, path, guarded, key + "protect"), "IDEMPOTENCY_KEY_REUSED", 409);
        assertThat(sectionRow(document, "intro")).as("neither repeat moves anything").isEqualTo(row);

        String head = SectionCalls.head(document).getString("conflict_token");
        MoveCalls.Answer trashed = answered(surface, trash(surface, document, head, key + "trash"));
        String documentRow = documentRow(document);
        MoveCalls.Answer repeat = answered(surface, trash(surface, document, head, key + "trash"));
        assertThat(repeat.body().getString("conflict_token")).as("the document as it stands, in the trash")
            .isEqualTo(trashed.body().getString("conflict_token"));
        assertThat(repeat.body().getString("fields.existence")).isEqualTo("trashed");
        MoveCalls.refused(surface, trash(surface, document, trashed.body().getString("conflict_token"),
            key + "trash"), "IDEMPOTENCY_KEY_REUSED", 409);
        assertThat(documentRow(document)).as("neither repeat moves anything").isEqualTo(documentRow);
    }

    @Test
    void a_malformed_address_and_a_missing_token_are_refused_on_every_call_and_write_nothing() {
        String section = sectionRow(SEEDED, "intro");
        String document = documentRow(SEEDED);
        for (String tool : List.of("documents_curate", "documents_protect", "documents_trash")) {
            String address = "documents://" + DatabaseResource.VISIBLE + "/default/Lifecycle-Seeded"
                + (tool.equals("documents_trash") ? "" : "/intro");
            Map<String, Object> arguments = new HashMap<>(Map.of("address", address, "conflict_token",
                TOKEN));
            if (tool.equals("documents_curate")) {
                arguments.put("fields", Map.of("availability", "inactive"));
            }
            MoveCalls.refused(Surface.MCP, MoveCalls.mcp(tool, arguments), "ADDRESS_MALFORMED", 400);
        }
        for (Surface surface : Surface.values()) {
            MoveCalls.refused(surface, curate(surface, SEEDED + "/intro", null, Map.of("availability", "inactive")),
                "CONFLICT_TOKEN_MISSING", 428);
            MoveCalls.refused(surface, protect(surface, SEEDED + "/intro", null), "CONFLICT_TOKEN_MISSING", 428);
            MoveCalls.refused(surface, trash(surface, SEEDED, null), "CONFLICT_TOKEN_MISSING", 428);
        }
        assertThat(sectionRow(SEEDED, "intro")).as("nothing curated or protected").isEqualTo(section);
        assertThat(documentRow(SEEDED)).as("nothing moved into the trash").isEqualTo(document);
    }

    @Test
    void the_form_refusals_and_an_invisible_scope_are_raised_on_protect_and_trash_and_curate_on_mcp() {
        String section = sectionRow(SEEDED, "intro");
        String document = documentRow(SEEDED);
        String sectionAddress = MoveCalls.address(SEEDED + "/intro");
        String documentAddress = MoveCalls.address(SEEDED);
        for (String tool : List.of("documents_protect", "documents_trash")) {
            MoveCalls.Answer missing = MoveCalls.mcp(tool, Map.of("conflict_token", TOKEN));
            MoveCalls.refused(Surface.MCP, missing, "ARGUMENT_MISSING", 400);
            assertThat(missing.body().getList("data.offenders")).as(missing.raw()).containsExactly("address");
            String address = tool.equals("documents_trash") ? documentAddress : sectionAddress;
            for (String argument : List.of("address", "conflict_token", "idempotency_key")) {
                Map<String, Object> arguments = new HashMap<>(Map.of("address", address, "conflict_token", TOKEN));
                arguments.put(argument, 7);
                MoveCalls.Answer invalid = MoveCalls.mcp(tool, arguments);
                MoveCalls.refused(Surface.MCP, invalid, "ARGUMENT_INVALID", 400);
                assertThat(invalid.body().getList("data.offenders")).as(tool + " " + argument + ": " + invalid.raw())
                    .containsExactly(argument);
            }
        }
        String longKey = "k".repeat(256);
        for (MoveCalls.Answer invalid : List.of(protect(Surface.REST, SEEDED + "/intro", TOKEN, longKey),
                trash(Surface.REST, SEEDED, TOKEN, longKey))) {
            MoveCalls.refused(Surface.REST, invalid, "ARGUMENT_INVALID", 400);
            assertThat(invalid.body().getList("data.offenders")).as(invalid.raw()).containsExactly("idempotency_key");
        }
        for (String truncated : List.of("documents://" + DatabaseResource.VISIBLE + "/default",
                "documents://" + DatabaseResource.VISIBLE)) {
            MoveCalls.Answer refused = MoveCalls.mcp("documents_trash", Map.of("address", truncated,
                "conflict_token", TOKEN));
            MoveCalls.refused(Surface.MCP, refused, "ADDRESS_TRUNCATED", 405);
        }
        String invisible = "documents://" + DatabaseResource.PRIVATE + "/default/any/intro";
        MoveCalls.refused(Surface.MCP, MoveCalls.mcp("documents_curate", Map.of("address", invisible,
            "conflict_token", TOKEN, "fields", Map.of("availability", "inactive"))), "NOT_FOUND", 404);
        MoveCalls.refused(Surface.MCP, MoveCalls.mcp("documents_protect", Map.of("address", invisible,
            "conflict_token", TOKEN)), "NOT_FOUND", 404);

        assertThat(sectionRow(SEEDED, "intro")).as("nothing curated or protected").isEqualTo(section);
        assertThat(documentRow(SEEDED)).as("nothing moved into the trash").isEqualTo(document);
    }

    /**
     * That {@code answer} refuses {@code verb} with {@code ADDRESS_MOVED}, 409
     * on REST, naming the read of {@code current} under {@code next}.
     */
    private static void moved(Surface surface, MoveCalls.Answer answer, String current, String verb) {
        MoveCalls.refused(surface, answer, "ADDRESS_MOVED", 409);
        assertThat(answer.body().getString("data.attempted")).as(answer.raw())
            .isEqualTo(surface == Surface.REST ? verb : "documents_" + verb);
        assertThat(MoveCalls.next(answer.body(), "data.next")).containsExactly((surface == Surface.REST ? "read"
            : "documents_read") + " " + MoveCalls.address(current));
    }

    /** That {@code answer} refuses {@code verb} as stale, with {@code token} as the object's current token. */
    private static void staleWith(Surface surface, MoveCalls.Answer answer, String token, String verb) {
        MoveCalls.refused(surface, answer, "CONFLICT_TOKEN_STALE", 412);
        assertThat(answer.body().getString("data.attempted")).as(answer.raw())
            .isEqualTo(surface == Surface.REST ? verb : "documents_" + verb);
        assertThat(answer.body().getString("data.conflict_token")).as(answer.raw()).isEqualTo(token);
    }

    private static String name(Surface surface) {
        return surface.name().toLowerCase(Locale.ROOT);
    }
}
