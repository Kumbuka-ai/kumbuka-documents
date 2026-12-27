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
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The folders a scope declares, as the existing calls meet them (REA-0002 S1),
 * against the running service and PostgreSQL under the real roles (C22.3): a
 * declared folder takes documents as {@code default} does, and the create of
 * its first document sets {@code first_document_at}, which nothing changes
 * afterwards; a withdrawn folder takes no new document
 * ({@code SELECTOR_WITHDRAWN}, before the permission), while every other call
 * on its documents stays as it was; a folder the scope has not declared stays
 * {@code SELECTOR_UNDECLARED}; the catalogue names every folder, withdrawn or
 * not, and the documents of all of them; a query takes a withdrawn folder and
 * {@code *}; a create waits for a withdrawal of its folder under way and
 * lays nothing down once it committed; and a folder of one scope or tenant is
 * no folder of another.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
class FolderDocumentsIT {

    private static final int ROUNDS = 6;
    private static final ExecutorService CALLERS = Executors.newFixedThreadPool(2);

    @AfterAll
    static void stopTheCallers() {
        CALLERS.shutdownNow();
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    @OidcSecurity(claims = @Claim(key = "azp", value = WithoutRealm.CONSOLE))
    void the_first_document_of_a_folder_sets_its_time_and_nothing_changes_it_afterwards() {
        String scope = "folder-first";
        String scopeId = DatabaseResource.scope(scope);
        String token = FolderCalls.declared(scope, "reports");
        assertThat(FolderCalls.firstDocumentAt(scopeId, "reports")).as("no document yet").isEqualTo("-");

        Response first = FolderCalls.document(scope, "reports", "january");
        assertThat(first.jsonPath().getString("address")).isEqualTo("documents://" + scope + "/reports/january");
        String set = FolderCalls.firstDocumentAt(scopeId, "reports");
        assertThat(set).as("the create of the first document set the time").isNotEqualTo("-");
        assertThat(Instant.parse(set + "Z")).as("the time of the first document")
            .isEqualTo(Instant.parse(first.jsonPath().getString("fields.created_at")));
        Response read = FolderCalls.read(scope, "reports");
        assertThat(FolderCalls.token(read)).as("a document laid down moves neither the time nor the token of the "
            + "folder").isEqualTo(token);

        FolderCalls.document(scope, "reports", "february");
        assertThat(FolderCalls.firstDocumentAt(scopeId, "reports")).as("a second create leaves it").isEqualTo(set);

        for (String slug : List.of("january", "february")) {
            Response standing = given().queryParam("include", "meta").get("/api/" + scope + "/reports/" + slug);
            Response trashed = SectionCalls.json().header("If-Match", "\"" + standing.jsonPath()
                .getString("conflict_token") + "\"").post("/api/" + scope + "/reports/" + slug + ":trash");
            assertThat(trashed.statusCode()).as(trashed.asString()).isEqualTo(200);
        }
        Response emptied = SectionCalls.json().body(SectionCalls.text(Map.of("addresses", List.of(
            "documents://" + scope + "/reports/january", "documents://" + scope + "/reports/february"))))
            .post("/api/" + scope + "/admin/trash:empty");
        assertThat(emptied.statusCode()).as(emptied.asString()).isEqualTo(200);
        assertThat(DatabaseResource.countPastPolicies("SELECT count(*) FROM documents.document WHERE scope_id = '"
            + scopeId + "' AND folder = 'reports'")).as("the folder is empty again").isZero();
        assertThat(FolderCalls.firstDocumentAt(scopeId, "reports")).as("trash and empty leave the time")
            .isEqualTo(set);
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    @OidcSecurity(claims = @Claim(key = "azp", value = WithoutRealm.CONSOLE))
    void a_withdrawn_folder_takes_no_new_document_and_every_other_call_on_its_documents_stays() {
        String scope = "folder-withdrawn";
        String scopeId = DatabaseResource.scope(scope);
        String token = FolderCalls.declared(scope, "archive");
        FolderCalls.document(scope, "archive", "kept");
        FolderCalls.document(scope, "archive", "binned");
        Response withdrawn = FolderCalls.withdraw(scope, "archive", token);
        assertThat(withdrawn.statusCode()).as(withdrawn.asString()).isEqualTo(200);

        Response refused = FolderCalls.documentIn(scope, "archive", "fresh");
        assertThat(refused.statusCode()).as(refused.asString()).isEqualTo(422);
        assertThat(refused.jsonPath().getString("reason")).isEqualTo("SELECTOR_WITHDRAWN");
        assertThat(refused.jsonPath().getString("data.attempted")).isEqualTo("create");
        Response undeclared = FolderCalls.documentIn(scope, "nowhere", "fresh");
        assertThat(undeclared.statusCode()).as(undeclared.asString()).isEqualTo(422);
        assertThat(undeclared.jsonPath().getString("reason")).isEqualTo("SELECTOR_UNDECLARED");
        assertThat(DatabaseResource.countPastPolicies("SELECT count(*) FROM documents.document WHERE scope_id = '"
            + scopeId + "' AND slug = 'fresh'")).as("neither refusal laid a document down").isZero();

        String path = "/api/" + scope + "/archive/kept";
        Response read = given().queryParam("include", "meta").get(path);
        assertThat(read.statusCode()).as("read: " + read.asString()).isEqualTo(200);
        Response edited = SectionCalls.json().header("If-Match", "\"" + read.jsonPath().getString("conflict_token")
            + "\"").body(SectionCalls.text(Map.of("fields", Map.of("title", "Kept, edited")))).patch(path);
        assertThat(edited.statusCode()).as("edit: " + edited.asString()).isEqualTo(200);
        Response written = SectionCalls.json().body(SectionCalls.text(Map.of("fields", Map.of("title", "Intro",
            "body", "Written after the withdrawal.")))).put(path + "/intro");
        assertThat(written.statusCode()).as("write: " + written.asString()).isEqualTo(201);
        JsonPath listed = QueryCalls.page(QueryCalls.Way.GET, scope, "archive", Map.of());
        assertThat(QueryCalls.paths(listed)).as("query of the withdrawn folder").containsExactlyInAnyOrder(
            "archive/kept", "archive/binned");
        Response binned = given().queryParam("include", "meta").get("/api/" + scope + "/archive/binned");
        Response trashed = SectionCalls.json().header("If-Match", "\"" + binned.jsonPath().getString("conflict_token")
            + "\"").post("/api/" + scope + "/archive/binned:trash");
        assertThat(trashed.statusCode()).as("trash: " + trashed.asString()).isEqualTo(200);
        Response restoredDocument = SectionCalls.json().header("If-Match", "\"" + trashed.jsonPath()
            .getString("conflict_token") + "\"").post("/api/" + scope + "/admin/archive/binned:restore");
        assertThat(restoredDocument.statusCode()).as("restore of a document: " + restoredDocument.asString())
            .isEqualTo(200);

        Response restored = FolderCalls.restore(scope, "archive", FolderCalls.token(withdrawn));
        assertThat(restored.statusCode()).as(restored.asString()).isEqualTo(200);
        Response fresh = FolderCalls.documentIn(scope, "archive", "fresh");
        assertThat(fresh.statusCode()).as("after the restore the folder takes a document again: " + fresh.asString())
            .isEqualTo(201);
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    @OidcSecurity(claims = @Claim(key = "azp", value = WithoutRealm.CONSOLE))
    void the_calls_on_sections_tags_and_derived_fields_stay_in_a_withdrawn_folder() {
        String scope = "folder-withdrawn-sections";
        String scopeId = DatabaseResource.scope(scope);
        DatabaseResource.declare(scopeId, "topic", "declared");
        String token = FolderCalls.declared(scope, "archive");
        FolderCalls.document(scope, "archive", "kept");
        String path = "/api/" + scope + "/archive/kept";
        Response laid = SectionCalls.json().body(SectionCalls.text(Map.of("fields", Map.of("title", "Intro",
            "body", "Written before the withdrawal.")))).put(path + "/intro");
        assertThat(laid.statusCode()).as(laid.asString()).isEqualTo(201);
        assertThat(FolderCalls.withdraw(scope, "archive", token).statusCode()).isEqualTo(200);

        Response derived = SectionCalls.json().body(SectionCalls.text(Map.of("fields", Map.of("summary",
            "The intro."), "model", "probe-model", "input_version", 1))).post(path + "/intro:derive");
        assertThat(derived.statusCode()).as("derive: " + derived.asString()).isEqualTo(200);
        Response attached = SectionCalls.json().body("{\"tag\":\"topic\"}").post(path + ":tag_attach");
        assertThat(attached.statusCode()).as("tag_attach: " + attached.asString()).isEqualTo(200);
        Response detached = SectionCalls.json().body("{\"tag\":\"topic\"}").post(path + ":tag_detach");
        assertThat(detached.statusCode()).as("tag_detach: " + detached.asString()).isEqualTo(200);
        Response curated = SectionCalls.json().header("If-Match", "\"" + laid.jsonPath().getString("conflict_token")
            + "\"").body(SectionCalls.text(Map.of("fields", Map.of("availability", "inactive"))))
            .post(path + "/intro:curate");
        assertThat(curated.statusCode()).as("curate: " + curated.asString()).isEqualTo(200);
        Response protectedSection = SectionCalls.json().header("If-Match", "\"" + curated.jsonPath()
            .getString("conflict_token") + "\"").post(path + "/intro:protect");
        assertThat(protectedSection.statusCode()).as("protect: " + protectedSection.asString()).isEqualTo(200);
        Response unprotected = SectionCalls.json().header("If-Match", "\"" + protectedSection.jsonPath()
            .getString("conflict_token") + "\"").post("/api/" + scope + "/admin/archive/kept/intro:unprotect");
        assertThat(unprotected.statusCode()).as("unprotect: " + unprotected.asString()).isEqualTo(200);
        Response removed = SectionCalls.json().header("If-Match", "\"" + unprotected.jsonPath()
            .getString("conflict_token") + "\"").post(path + "/intro:remove");
        assertThat(removed.statusCode()).as("remove: " + removed.asString()).isEqualTo(200);
        assertThat(FolderCalls.read(scope, "archive").jsonPath().getBoolean("withdrawn"))
            .as("the folder stays withdrawn throughout").isTrue();
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.READER, augmentors = CallerPermissions.class)
    void a_reader_learns_a_withdrawn_or_undeclared_folder_before_the_permission() {
        String scope = "folder-reader";
        String scopeId = DatabaseResource.scope(scope);
        FolderCalls.seeded(DatabaseResource.TENANT, scopeId, "closed", true, "2026-12-24T06:00:00Z");
        FolderCalls.seeded(DatabaseResource.TENANT, scopeId, "open", false, "2026-12-24T06:00:00Z");

        Response withdrawn = FolderCalls.documentIn(scope, "closed", "fresh");
        assertThat(withdrawn.statusCode()).as(withdrawn.asString()).isEqualTo(422);
        assertThat(withdrawn.jsonPath().getString("reason")).isEqualTo("SELECTOR_WITHDRAWN");
        Response undeclared = FolderCalls.documentIn(scope, "nowhere", "fresh");
        assertThat(undeclared.jsonPath().getString("reason")).as(undeclared.asString())
            .isEqualTo("SELECTOR_UNDECLARED");
        Response open = FolderCalls.documentIn(scope, "open", "fresh");
        assertThat(open.statusCode()).as("an open folder: the permission decides: " + open.asString())
            .isEqualTo(403);
        assertThat(open.jsonPath().getString("reason")).isEqualTo("SCOPE_READ_ONLY");
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    @OidcSecurity(claims = @Claim(key = "azp", value = WithoutRealm.CONSOLE))
    void the_catalogue_names_every_folder_by_selector_and_the_documents_of_all_of_them() {
        String scope = "folder-catalogue";
        DatabaseResource.scope(scope);
        FolderCalls.declared(scope, "minutes");
        String token = FolderCalls.declared(scope, "archive");
        FolderCalls.document(scope, "default", "guide");
        FolderCalls.document(scope, "minutes", "march");
        FolderCalls.document(scope, "archive", "old");
        assertThat(FolderCalls.withdraw(scope, "archive", token).statusCode()).isEqualTo(200);

        for (Surface surface : Surface.values()) {
            JsonPath page = DigestCalls.page(surface, scope, Optional.empty(), Optional.empty());
            assertThat(page.getList("folders")).as(surface + ": by selector ascending, withdrawn ones named")
                .containsExactly(
                    Map.of("folder", "archive", "title", "Title of archive", "purpose", "What archive holds.",
                        "withdrawn", true),
                    Map.of("folder", "default", "withdrawn", false),
                    Map.of("folder", "minutes", "title", "Title of minutes", "purpose", "What minutes holds.",
                        "withdrawn", false));
            assertThat(page.getList("documents.address")).as(surface + ": the documents of every folder")
                .containsExactly("documents://" + scope + "/archive/old", "documents://" + scope + "/default/guide",
                    "documents://" + scope + "/minutes/march");
        }
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    @OidcSecurity(claims = @Claim(key = "azp", value = WithoutRealm.CONSOLE))
    void a_query_takes_a_withdrawn_folder_and_every_folder() {
        String scope = "folder-query";
        DatabaseResource.scope(scope);
        String token = FolderCalls.declared(scope, "archive");
        FolderCalls.document(scope, "archive", "old");
        FolderCalls.document(scope, "default", "guide");
        assertThat(FolderCalls.withdraw(scope, "archive", token).statusCode()).isEqualTo(200);

        for (QueryCalls.Way way : QueryCalls.Way.values()) {
            assertThat(QueryCalls.paths(QueryCalls.page(way, scope, "archive", Map.of())))
                .as(way + ": the withdrawn folder").containsExactly("archive/old");
            assertThat(QueryCalls.paths(QueryCalls.page(way, scope, "*", Map.of())))
                .as(way + ": every folder").containsExactlyInAnyOrder("archive/old", "default/guide");
            MoveCalls.Answer undeclared = QueryCalls.query(way, scope, "nowhere", Map.of());
            assertThat(undeclared.reason()).as(way + ": " + undeclared.raw()).isEqualTo("SELECTOR_UNDECLARED");
        }
    }

    /**
     * A withdrawal under way, held open: the connection of the test takes the
     * row lock of the folder and changes the row as folder_withdraw does
     * ({@code FolderRepository.lock}, then the update of {@code withdrawn},
     * the time and the token), and commits only once the create is seen
     * waiting. A withdrawal of the service cannot be held open between its
     * lock and its commit, so its statements stand in for it here.
     */
    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    @OidcSecurity(claims = @Claim(key = "azp", value = WithoutRealm.CONSOLE))
    void a_create_waits_for_a_withdrawal_under_way_and_lays_nothing_down_once_it_committed() throws Exception {
        String scope = "folder-serialised";
        String scopeId = DatabaseResource.scope(scope);
        FolderCalls.declared(scope, "held");

        try (Connection withdrawal = DatabaseResource.openAsRuntime(DatabaseResource.TENANT,
                DatabaseResource.WRITER)) {
            try (Statement statement = withdrawal.createStatement()) {
                statement.execute("SELECT 1 FROM folder WHERE scope_id = '" + scopeId + "' AND selector = 'held' "
                    + "FOR UPDATE");
                statement.execute("UPDATE folder SET withdrawn = true, updated_at = now(), conflict_token = now() "
                    + "WHERE scope_id = '" + scopeId + "' AND selector = 'held'");
            }
            Future<Response> create = CALLERS.submit(() -> FolderCalls.documentIn(scope, "held", "late"));
            assertThatThrownBy(() -> create.get(2, TimeUnit.SECONDS))
                .as("the create waits for the lock of the folder row the withdrawal holds")
                .isInstanceOf(TimeoutException.class);
            withdrawal.commit();

            Response answered = create.get(30, TimeUnit.SECONDS);
            assertThat(answered.statusCode()).as("the create reads the folder withdrawn: " + answered.asString())
                .isEqualTo(422);
            assertThat(answered.jsonPath().getString("reason")).isEqualTo("SELECTOR_WITHDRAWN");
        } catch (SQLException e) {
            throw new IllegalStateException(e.getMessage(), e);
        }
        assertThat(DatabaseResource.countPastPolicies("SELECT count(*) FROM documents.document WHERE scope_id = '"
            + scopeId + "' AND folder = 'held'")).as("no document after the withdrawal committed").isZero();
    }

    /**
     * Released together, the withdrawal always succeeds, and the create either
     * lays its document down, at a time no later than the withdrawal, or is
     * {@code SELECTOR_WITHDRAWN} and lays nothing down; never a failure nobody
     * foresaw. The times alone do not prove the order of the commits -- the
     * create reads its time before it waits for the lock --, so that the
     * create waits for a withdrawal under way is proved by
     * {@link #a_create_waits_for_a_withdrawal_under_way_and_lays_nothing_down_once_it_committed}.
     */
    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    @OidcSecurity(claims = @Claim(key = "azp", value = WithoutRealm.CONSOLE))
    void a_create_and_a_withdrawal_at_the_same_moment_end_in_one_of_the_two_orders() throws Exception {
        String scope = "folder-race-withdraw";
        String scopeId = DatabaseResource.scope(scope);
        for (int round = 0; round < ROUNDS; round++) {
            String selector = "race-" + round;
            String token = FolderCalls.declared(scope, selector);
            CyclicBarrier start = new CyclicBarrier(2);
            Future<Response> create = CALLERS.submit(() -> {
                start.await(10, TimeUnit.SECONDS);
                return FolderCalls.documentIn(scope, selector, "racer");
            });
            Future<Response> withdraw = CALLERS.submit(() -> {
                start.await(10, TimeUnit.SECONDS);
                return FolderCalls.withdraw(scope, selector, token);
            });
            Response created = create.get(30, TimeUnit.SECONDS);
            Response withdrawn = withdraw.get(30, TimeUnit.SECONDS);

            assertThat(withdrawn.statusCode()).as("the withdrawal: " + withdrawn.asString()).isEqualTo(200);
            Instant withdrawnAt = Instant.parse(withdrawn.jsonPath().getString("updated_at"));
            long documents = DatabaseResource.countPastPolicies("SELECT count(*) FROM documents.document WHERE "
                + "scope_id = '" + scopeId + "' AND folder = '" + selector + "'");
            if (created.statusCode() == 201) {
                assertThat(documents).isEqualTo(1);
                assertThat(Instant.parse(created.jsonPath().getString("fields.created_at")))
                    .as("the document arose before the withdrawal").isBeforeOrEqualTo(withdrawnAt);
            } else {
                assertThat(created.statusCode()).as("the create: " + created.asString()).isEqualTo(422);
                assertThat(created.jsonPath().getString("reason")).isEqualTo("SELECTOR_WITHDRAWN");
                assertThat(documents).as("no document after the withdrawal").isZero();
            }
        }
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    @OidcSecurity(claims = @Claim(key = "azp", value = WithoutRealm.CONSOLE))
    void a_folder_of_one_scope_or_tenant_is_no_folder_of_another() {
        String one = "folder-apart-one";
        String other = "folder-apart-other";
        String oneId = DatabaseResource.scope(one);
        String otherId = DatabaseResource.scope(other);
        FolderCalls.declared(one, "shared");
        String own = FolderCalls.declared(one, "only");
        FolderCalls.declared(other, "shared");
        FolderCalls.seeded(DatabaseResource.OTHER_TENANT, DatabaseResource.OTHER_ID, "only", false,
            "2026-12-24T06:00:00Z");
        try {
            apart(one, other, oneId, otherId, own);
        } finally {
            DatabaseResource.execute("DELETE FROM documents.folder WHERE scope_id = '" + DatabaseResource.OTHER_ID
                + "' AND selector = 'only'");
        }
    }

    /**
     * That the folder {@code only} of the scope {@code one}, under the token
     * {@code own}, is no folder of the scope {@code other} nor of the other
     * tenant, which carries a folder of that selector too.
     */
    private static void apart(String one, String other, String oneId, String otherId, String own) {

        Response read = FolderCalls.read(other, "only");
        assertThat(read.statusCode()).as("a folder of one scope is not read in another: " + read.asString())
            .isEqualTo(404);
        Response withdrawn = FolderCalls.withdraw(other, "only", own);
        assertThat(withdrawn.statusCode()).as("nor withdrawn there: " + withdrawn.asString()).isEqualTo(404);
        Response created = FolderCalls.documentIn(other, "only", "stray");
        assertThat(created.jsonPath().getString("reason")).as("nor does it take a document there: "
            + created.asString()).isEqualTo("SELECTOR_UNDECLARED");
        assertThat(DigestCalls.page(Surface.REST, other, Optional.empty(), Optional.empty()).getList("folders.folder"))
            .as("nor is it in the catalogue of the other scope").containsExactly("default", "shared");
        Response foreign = FolderCalls.read(DatabaseResource.OTHER, "only");
        assertThat(foreign.statusCode()).as("the scope of the other tenant is not seen: " + foreign.asString())
            .isEqualTo(404);

        assertThat(FolderCalls.row(oneId, "only")).as("the folder of the first scope is untouched")
            .startsWith("false|");
        assertThat(FolderCalls.rows(otherId, "only")).isZero();
        assertThat(FolderCalls.withdraw(one, "only", own).statusCode()).as("and is withdrawn in its own scope")
            .isEqualTo(200);
        assertThat(FolderCalls.read(other, "shared").jsonPath().getBoolean("withdrawn"))
            .as("the folder of the same selector in the other scope stays open").isFalse();
        assertThat(DatabaseResource.countPastPolicies("SELECT count(*) FROM documents.folder WHERE scope_id = '"
            + DatabaseResource.OTHER_ID + "' AND selector = 'only' AND NOT withdrawn"))
            .as("and the folder of the other tenant stays open").isEqualTo(1);
    }
}
