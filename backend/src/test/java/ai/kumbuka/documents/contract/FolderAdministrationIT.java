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
import ai.kumbuka.documents.platform.CallerPermissions;
import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import io.restassured.response.Response;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import static ai.kumbuka.documents.contract.FolderCalls.admin;
import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The creation, the read, the withdrawal and the restore of the folders of a
 * scope on the administration surface (REA-0002 S1, S14), against the running
 * service and PostgreSQL under the real roles (C22.3), by the owner from the
 * console without a delegated identity: a folder is created with its title
 * and its purpose, read, withdrawn and restored under its conflict token
 * ({@code ETag} out, {@code If-Match} in, C10.3), and never deleted;
 * {@code default} is read as the constant it is; an idempotency key repeats a
 * creation (C10.4); two creations of one selector at the same moment lay down
 * one folder; every path of the folders carries its one method, and
 * {@code Allow} names it (C3.3), the declaration among them; and folders named
 * after words of the surface -- {@code folders}, {@code exports},
 * {@code attachments} -- are created, withdrawn and restored while every other
 * route of the surface stays what it is. The declaration of a folder is held
 * in {@code FolderDeclarationIT} and {@code FolderDeclarationRefusalIT}.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
@OidcSecurity(claims = @Claim(key = "azp", value = WithoutRealm.CONSOLE))
class FolderAdministrationIT {

    private static final int ROUNDS = 6;
    private static final ExecutorService CALLERS = Executors.newFixedThreadPool(2);

    @AfterAll
    static void stopTheCallers() {
        CALLERS.shutdownNow();
    }

    @Test
    void a_folder_is_declared_read_withdrawn_and_restored_under_its_conflict_token() {
        String scope = "folder-lifecycle";
        String scopeId = DatabaseResource.scope(scope);

        Response created = FolderCalls.create(scope, "reports", "Reports", "The monthly reports of the team.");
        assertThat(created.statusCode()).as(created.asString()).isEqualTo(201);
        assertThat(created.jsonPath().getMap("$").keySet()).as("the members of a folder")
            .containsExactlyInAnyOrder("folder", "title", "purpose", "withdrawn", "created_at", "updated_at");
        assertThat(created.jsonPath().getString("folder")).isEqualTo("reports");
        assertThat(created.jsonPath().getString("title")).isEqualTo("Reports");
        assertThat(created.jsonPath().getString("purpose")).isEqualTo("The monthly reports of the team.");
        assertThat(created.jsonPath().getBoolean("withdrawn")).isFalse();
        assertThat(created.header("Location")).as("the path of the read of the folder")
            .isEqualTo("/api/" + scope + "/admin/folders/reports");
        String declared = FolderCalls.token(created);
        assertThat(Instant.parse(declared)).as("the token is the time of the row (C10.1)")
            .isEqualTo(Instant.parse(created.jsonPath().getString("updated_at")));
        assertThat(FolderCalls.row(scopeId, "reports")).as("the row: open, its title and purpose, no document yet")
            .startsWith("false|Reports|The monthly reports of the team.|").endsWith("|-");

        Response read = FolderCalls.read(scope, "reports");
        assertThat(read.statusCode()).as(read.asString()).isEqualTo(200);
        assertThat(read.jsonPath().getMap("$")).as("the read answers what the declaration answered")
            .isEqualTo(created.jsonPath().getMap("$"));
        assertThat(FolderCalls.token(read)).isEqualTo(declared);

        String before = FolderCalls.row(scopeId, "reports");
        refusedFolder(FolderCalls.withdraw(scope, "reports", null), "CONFLICT_TOKEN_MISSING", 428,
            "folder_withdraw");
        Response stale = FolderCalls.withdraw(scope, "reports", "2026-01-01T00:00:00Z");
        refusedFolder(stale, "CONFLICT_TOKEN_STALE", 412, "folder_withdraw");
        assertThat(stale.jsonPath().getString("data.conflict_token")).as("the folder as it stands")
            .isEqualTo(declared);
        assertThat(stale.jsonPath().getString("data.address")).isEqualTo("documents://" + scope + "/reports");
        assertThat(stale.jsonPath().getBoolean("data.fields.withdrawn")).isFalse();
        assertThat(stale.jsonPath().getString("data.fields.title")).isEqualTo("Reports");
        assertThat(stale.jsonPath().getString("data.service")).isEqualTo("documents");
        assertThat(FolderCalls.row(scopeId, "reports")).as("no refusal changed the folder").isEqualTo(before);

        Response withdrawn = FolderCalls.withdraw(scope, "reports", declared);
        assertThat(withdrawn.statusCode()).as(withdrawn.asString()).isEqualTo(200);
        assertThat(withdrawn.jsonPath().getBoolean("withdrawn")).isTrue();
        assertThat(withdrawn.jsonPath().getString("title")).as("the title stays").isEqualTo("Reports");
        assertThat(withdrawn.jsonPath().getString("created_at")).isEqualTo(created.jsonPath().getString("created_at"));
        String afterWithdrawal = FolderCalls.token(withdrawn);
        assertThat(Instant.parse(afterWithdrawal)).as("the token moves forward").isAfter(Instant.parse(declared));
        assertThat(Instant.parse(withdrawn.jsonPath().getString("updated_at")))
            .isEqualTo(Instant.parse(afterWithdrawal));
        refusedFolder(FolderCalls.withdraw(scope, "reports", afterWithdrawal), "TRANSITION_REFUSED", 409,
            "folder_withdraw");
        refusedFolder(FolderCalls.restore(scope, "reports", declared), "CONFLICT_TOKEN_STALE", 412,
            "folder_restore");

        Response restored = FolderCalls.restore(scope, "reports", afterWithdrawal);
        assertThat(restored.statusCode()).as(restored.asString()).isEqualTo(200);
        assertThat(restored.jsonPath().getBoolean("withdrawn")).isFalse();
        assertThat(Instant.parse(FolderCalls.token(restored))).isAfter(Instant.parse(afterWithdrawal));
        refusedFolder(FolderCalls.restore(scope, "reports", FolderCalls.token(restored)), "TRANSITION_REFUSED", 409,
            "folder_restore");
        assertThat(FolderCalls.row(scopeId, "reports")).as("title, purpose and the empty first document stay")
            .startsWith("false|Reports|The monthly reports of the team.|").endsWith("|-");
        assertThat(FolderCalls.rows(scopeId, "reports")).as("one row, never a second, never deleted").isEqualTo(1);
    }

    @Test
    void default_is_read_as_the_constant_and_is_neither_declared_nor_withdrawn_nor_restored() {
        String scope = "folder-default";
        String scopeId = DatabaseResource.scope(scope);

        Response read = FolderCalls.read(scope, "default");
        assertThat(read.statusCode()).as(read.asString()).isEqualTo(200);
        assertThat(read.jsonPath().getMap("$")).as("default without title, purpose and times")
            .isEqualTo(Map.of("folder", "default", "withdrawn", false));
        assertThat(read.header("ETag")).as("default has no conflict token").isNull();

        refusedFolder(FolderCalls.create(scope, "default", "Default", "Every scope has it."), "ADDRESS_OCCUPIED", 409,
            "folder_create");
        refusedFolder(FolderCalls.withdraw(scope, "default", "2026-12-24T06:00:00Z"), "TRANSITION_REFUSED", 409,
            "folder_withdraw");
        refusedFolder(FolderCalls.withdraw(scope, "default", null), "TRANSITION_REFUSED", 409, "folder_withdraw");
        refusedFolder(FolderCalls.restore(scope, "default", null), "TRANSITION_REFUSED", 409, "folder_restore");
        assertThat(FolderCalls.rows(scopeId, "default")).as("no row of default arises").isZero();
    }

    @Test
    void a_selector_the_scope_carries_withdrawn_or_not_is_occupied_and_a_folder_not_declared_is_not_found() {
        String scope = "folder-occupied";
        String scopeId = DatabaseResource.scope(scope);
        FolderCalls.declared(scope, "open");
        FolderCalls.withdrawn(scope, "closed");

        for (String selector : List.of("open", "closed")) {
            Response occupied = FolderCalls.create(scope, selector, "Another title", "Another purpose.");
            refusedFolder(occupied, "ADDRESS_OCCUPIED", 409, "folder_create");
            assertThat(occupied.jsonPath().getMap("data")).as("no call of the surface under next")
                .doesNotContainKey("next");
            assertThat(FolderCalls.rows(scopeId, selector)).as("the collision is refused, never resolved")
                .isEqualTo(1);
        }
        assertThat(FolderCalls.row(scopeId, "open")).as("the first declaration stands").contains("|Title of open|");

        for (Response absent : List.of(FolderCalls.read(scope, "absent"), FolderCalls.withdraw(scope, "absent",
                "2026-12-24T06:00:00Z"), FolderCalls.restore(scope, "absent", "2026-12-24T06:00:00Z"))) {
            assertThat(absent.statusCode()).as(absent.asString()).isEqualTo(404);
            assertThat(absent.jsonPath().getString("reason")).isEqualTo("NOT_FOUND");
        }
        assertThat(FolderCalls.rows(scopeId, "absent")).as("a folder is never laid down by its use").isZero();
    }

    @Test
    void an_idempotency_key_repeats_the_declaration_and_refuses_other_arguments() {
        String scope = "folder-idempotent";
        String scopeId = DatabaseResource.scope(scope);
        String body = FolderCalls.body("minutes", "Minutes", "The minutes of the meetings.");

        Response first = FolderCalls.createWith(scope, body, "folder-key-1");
        assertThat(first.statusCode()).as(first.asString()).isEqualTo(201);
        Response repeated = FolderCalls.createWith(scope, body, "folder-key-1");
        assertThat(repeated.statusCode()).as(repeated.asString()).isEqualTo(201);
        assertThat(repeated.jsonPath().getMap("$")).as("the same answer").isEqualTo(first.jsonPath().getMap("$"));
        assertThat(FolderCalls.token(repeated)).isEqualTo(FolderCalls.token(first));
        assertThat(FolderCalls.rows(scopeId, "minutes")).as("no second folder").isEqualTo(1);

        refusedFolder(FolderCalls.createWith(scope, FolderCalls.body("minutes", "Minutes", "Another purpose."),
            "folder-key-1"), "IDEMPOTENCY_KEY_REUSED", 409, "folder_create");
        refusedFolder(FolderCalls.createWith(scope, FolderCalls.body("agendas", "Agendas", "The agendas."),
            "folder-key-1"), "IDEMPOTENCY_KEY_REUSED", 409, "folder_create");
        assertThat(FolderCalls.rows(scopeId, "agendas")).as("a reused key lays nothing down").isZero();

        Response withoutKey = FolderCalls.createWith(scope, body, null);
        refusedFolder(withoutKey, "ADDRESS_OCCUPIED", 409, "folder_create");
    }

    @Test
    void two_declarations_of_one_selector_at_the_same_moment_lay_down_one_folder() throws Exception {
        String scope = "folder-race";
        String scopeId = DatabaseResource.scope(scope);
        for (int round = 0; round < ROUNDS; round++) {
            String selector = "race-" + round;
            List<Response> answers = together(() -> FolderCalls.create(scope, selector, "First", "p"),
                () -> FolderCalls.create(scope, selector, "Second", "p"));

            assertThat(answers.get(0).statusCode()).as(describe(answers)).isEqualTo(201);
            assertThat(answers.get(1).statusCode()).as(describe(answers)).isEqualTo(409);
            assertThat(answers.get(1).jsonPath().getString("reason")).as(describe(answers))
                .isEqualTo("ADDRESS_OCCUPIED");
            assertThat(FolderCalls.rows(scopeId, selector)).as("one folder of the selector").isEqualTo(1);
        }
    }

    @Test
    void every_path_of_the_folders_carries_its_one_method_and_allow_names_it() {
        String scope = DatabaseResource.VISIBLE;
        String admin = admin(scope);

        notCarried(given().get(admin + "/folders"), "POST", "folder_create");
        notCarried(given().body("{}").put(admin + "/folders"), "POST", "folder_create");
        notCarried(given().delete(admin + "/folders"), "POST", "folder_create");
        notCarried(given().head(admin + "/folders"), "POST");
        notCarried(given().options(admin + "/folders"), "POST", "folder_create");
        notCarried(given().body("{}").post(admin + "/folders/default"), "GET", "folder_read");
        notCarried(given().delete(admin + "/folders/default"), "GET", "folder_read");
        notCarried(given().body("{}").patch(admin + "/folders/default"), "GET", "folder_read");
        notCarried(given().head(admin + "/folders/default"), "GET");
        for (String path : List.of("/default:withdraw", "/default:restore", "/attachments:withdraw",
                "/exports:restore", "/default:declare", "/folders:declare")) {
            notCarried(given().get(admin + path), "POST", "folder_withdraw", "folder_restore",
                "folder_declare");
            notCarried(given().body("{}").put(admin + path), "POST", "folder_withdraw", "folder_restore",
                "folder_declare");
            notCarried(given().delete(admin + path), "POST", "folder_withdraw", "folder_restore",
                "folder_declare");
        }
        notCarried(given().body("{}").post(admin + "/default:remove"), "POST", "folder_withdraw", "folder_restore",
                "folder_declare");
        notCarried(given().body("{}").post(admin + "/reports:archive"), "POST", "folder_withdraw",
            "folder_restore", "folder_declare");
        Response nested = given().body("{}").post(admin + "/folders/default/more");
        assertThat(nested.statusCode()).as("a path of three segments without a colon: " + nested.asString())
            .isEqualTo(404);
    }

    @Test
    void folders_named_after_words_of_the_surface_are_created_withdrawn_restored_and_declared() {
        String scope = "folder-words";
        String scopeId = DatabaseResource.scope(scope);
        for (String selector : List.of("folders", "exports", "attachments")) {
            String token = FolderCalls.declared(scope, selector);
            Response read = FolderCalls.read(scope, selector);
            assertThat(read.statusCode()).as(selector + ": " + read.asString()).isEqualTo(200);
            assertThat(read.jsonPath().getString("folder")).isEqualTo(selector);

            Response withdrawn = FolderCalls.withdraw(scope, selector, token);
            assertThat(withdrawn.statusCode()).as(selector + ": " + withdrawn.asString()).isEqualTo(200);
            assertThat(withdrawn.jsonPath().getBoolean("withdrawn")).isTrue();
            Response restored = FolderCalls.restore(scope, selector, FolderCalls.token(withdrawn));
            assertThat(restored.statusCode()).as(selector + ": " + restored.asString()).isEqualTo(200);
            assertThat(restored.jsonPath().getBoolean("withdrawn")).isFalse();
            Response declared = FolderCalls.declare(scope, selector, FolderCalls.token(restored),
                FolderCalls.declaration(selector, null, "{\"note\":{\"type\":\"text\"}}"));
            assertThat(declared.statusCode()).as(selector + ": " + declared.asString()).isEqualTo(200);
            assertThat(declared.jsonPath().getLong("schema_version")).isEqualTo(1);
            assertThat(FolderCalls.rows(scopeId, selector)).isEqualTo(1);
        }
    }

    @Test
    void the_restore_and_the_unprotect_of_a_document_keep_their_routes_in_folders_named_after_words_of_the_surface() {
        String scope = "folder-words-documents";
        String scopeId = DatabaseResource.scope(scope);
        String token = "2026-12-24T06:00:00Z";
        for (String folder : List.of("folders", "exports", "attachments")) {
            FolderCalls.seeded(DatabaseResource.TENANT, scopeId, folder, false, token);
            AdministrationCalls.seededIn(DatabaseResource.TENANT, scopeId, folder, "kept", token, "intro");
            String path = admin(scope) + "/" + folder + "/kept";

            Response stillProtected = SectionCalls.json().header("If-Match", "\"" + token + "\"")
                .post(path + "/intro:unprotect");
            assertThat(stillProtected.statusCode()).as(folder + ": an unprotect, decided by the state of the "
                + "document in the trash: " + stillProtected.asString()).isEqualTo(409);
            assertThat(stillProtected.jsonPath().getString("data.attempted")).isEqualTo("unprotect");
            Response restored = SectionCalls.json().header("If-Match", "\"" + token + "\"").post(path + ":restore");
            assertThat(restored.statusCode()).as(folder + ": a restore of the document: " + restored.asString())
                .isEqualTo(200);
            assertThat(restored.jsonPath().getString("address"))
                .isEqualTo("documents://" + scope + "/" + folder + "/kept");
            Response opened = SectionCalls.json().header("If-Match", "\"" + token + "\"")
                .post(path + "/intro:unprotect");
            assertThat(opened.statusCode()).as(folder + ": the unprotect of its section: " + opened.asString())
                .isEqualTo(200);
            assertThat(opened.jsonPath().getBoolean("fields.protected")).isFalse();
        }
    }

    @Test
    void the_routes_of_the_attachments_and_of_the_export_stay_what_they_are() {
        String admin = admin(DatabaseResource.VISIBLE);

        Response upload = given().contentType("text/plain").queryParam("unknown", "x").body("x")
            .post(admin + "/attachments");
        assertThat(upload.jsonPath().getString("data.attempted")).as("POST attachments is the upload: "
            + upload.asString()).isEqualTo("upload");
        Response export = given().contentType("application/json").queryParam("unknown", "x")
            .body("{}").post(admin + "/exports");
        assertThat(export.jsonPath().getString("data.attempted")).as("POST exports is the start of an export: "
            + export.asString()).isEqualTo("export");
        Response listing = given().queryParam("page_size", 0).get(admin + "/exports");
        assertThat(listing.jsonPath().getString("data.attempted")).as("GET exports is the listing: "
            + listing.asString()).isEqualTo("export_list");
        Response unreferenced = given().queryParam("page_size", 0).get(admin + "/attachments:unreferenced");
        assertThat(unreferenced.jsonPath().getString("data.attempted")).as("GET attachments:unreferenced is the "
            + "query of the unreferenced objects: " + unreferenced.asString()).isEqualTo("unreferenced");
        Response empty = given().contentType("application/json").body("{}").post(admin + "/trash:empty");
        assertThat(empty.jsonPath().getString("data.attempted")).as("trash:empty is the emptying: "
            + empty.asString()).isEqualTo("empty");
    }

    /** The answers of the two calls, released together, the success first. */
    private static List<Response> together(Supplier<Response> one, Supplier<Response> other) throws Exception {
        CyclicBarrier start = new CyclicBarrier(2);
        List<Future<Response>> running = new ArrayList<>();
        for (Supplier<Response> call : List.of(one, other)) {
            running.add(CALLERS.submit(() -> {
                start.await(10, TimeUnit.SECONDS);
                return call.get();
            }));
        }
        List<Response> answers = new ArrayList<>();
        for (Future<Response> answer : running) {
            answers.add(answer.get(30, TimeUnit.SECONDS));
        }
        answers.sort(Comparator.comparingInt(Response::statusCode));
        return answers;
    }

    private static String describe(List<Response> answers) {
        return answers.get(0).statusCode() + " " + answers.get(0).asString() + " / " + answers.get(1).statusCode()
            + " " + answers.get(1).asString();
    }

    /** That {@code answer} is the refusal {@code reason} with {@code status}, naming {@code call} as attempted. */
    static void refusedFolder(Response answer, String reason, int status, String call) {
        assertThat(answer.statusCode()).as(answer.asString()).isEqualTo(status);
        assertThat(answer.jsonPath().getString("reason")).as(answer.asString()).isEqualTo(reason);
        assertThat(answer.jsonPath().getString("data.attempted")).as(answer.asString()).isEqualTo(call);
    }

    /**
     * That {@code answer} is VERB_NOT_CARRIED with {@code Allow: allow}, naming
     * {@code calls} under accepts where the answer has a body ({@code HEAD} has
     * none: it names no call).
     */
    private static void notCarried(Response answer, String allow, String... calls) {
        assertThat(answer.statusCode()).as(answer.asString()).isEqualTo(405);
        assertThat(answer.header("Allow")).as(answer.asString()).isEqualTo(allow);
        if (calls.length > 0) {
            assertThat(answer.jsonPath().getString("reason")).isEqualTo("VERB_NOT_CARRIED");
            assertThat(answer.jsonPath().getList("data.accepts")).containsExactly((Object[]) calls);
        }
    }
}
