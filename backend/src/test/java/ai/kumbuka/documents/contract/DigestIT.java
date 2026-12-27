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

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static ai.kumbuka.documents.contract.DigestCalls.created;
import static ai.kumbuka.documents.contract.DigestCalls.digest;
import static ai.kumbuka.documents.contract.DigestCalls.page;
import static ai.kumbuka.documents.contract.DigestCalls.slugs;
import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The catalogue of a scope ({@code digest}, REA-0001 S8) on REST and on MCP,
 * against the running service and PostgreSQL under the real roles (C22.3):
 * the members of its answer and of each entry, the folders with and without
 * their settings row, the empty scope, the trash, the visibility of the scope
 * and the roles of the caller, and the documents of other scopes and tenants,
 * which neither the page nor its rest names. Each test reads a scope of its
 * own, laid down for it, so that every document and every count of the
 * catalogue is the test's.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
class DigestIT {

    private static final List<String> MEMBERS = List.of("scope", "folders", "documents", "remaining");
    private static final List<String> ENTRY = List.of("address", "fields", "conflict_token", "next");
    private static final List<String> FIELDS = List.of("title", "purpose", "tags");

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    void the_first_page_carries_exactly_its_members_and_is_the_same_on_rest_and_on_mcp() {
        String scope = "digest-shape";
        String scopeId = DatabaseResource.scope(scope);
        created(scope, "beta", "Explains beta.");
        String alpha = created(scope, "alpha", "Explains alpha.").getString("address");
        DatabaseResource.declare(scopeId, "zeta", "declared");
        DatabaseResource.declare(scopeId, "eta", "declared");
        for (String tag : List.of("zeta", "eta")) {
            Response tagged = SectionCalls.json().body("{\"tag\":\"" + tag + "\"}")
                .post("/api/" + scope + "/default/alpha:tag_attach");
            assertThat(tagged.statusCode()).as(tagged.asString()).isEqualTo(200);
        }
        Response read = given().queryParam("include", "meta").get("/api/" + scope + "/default/alpha");
        assertThat(read.statusCode()).as(read.asString()).isEqualTo(200);

        Response rest = given().header("Kumbuka-Surface", "assistant").post("/api/" + scope + ":digest");
        assertThat(rest.statusCode()).as(rest.asString()).isEqualTo(200);
        MoveCalls.Answer mcp = digest(Surface.MCP, scope);
        assertThat(mcp.refused()).as(mcp.raw()).isFalse();
        assertThat(mcp.body().getMap("$")).as("the same answer on both surfaces")
            .isEqualTo(rest.jsonPath().getMap("$"));

        JsonPath page = rest.jsonPath();
        assertThat(page.getMap("$").keySet()).as("the members of a first page that is the last too: " + rest.asString())
            .containsExactlyInAnyOrderElementsOf(MEMBERS);
        assertThat(page.getString("scope")).as("the name of the scope, no address").isEqualTo(scope);
        assertThat(page.getList("folders")).containsExactly(Map.of("folder", "default", "withdrawn", false));
        assertThat(page.getLong("remaining")).isZero();
        assertThat(slugs(page)).containsExactly("alpha", "beta");
        for (int entry = 0; entry < 2; entry++) {
            assertThat(page.getMap("documents[" + entry + "]").keySet()).as("a listing entry (C6.1)")
                .containsExactlyInAnyOrderElementsOf(ENTRY);
            assertThat(page.getMap("documents[" + entry + "].fields").keySet()).as("title, purpose and tags alone")
                .containsExactlyElementsOf(FIELDS);
            assertThat(page.getList("documents[" + entry + "].next.call")).containsExactly("documents_read");
        }
        assertThat(page.getString("documents[0].address")).isEqualTo(alpha);
        assertThat(page.getString("documents[0].conflict_token"))
            .isEqualTo(read.jsonPath().getString("conflict_token"));
        assertThat(page.getString("documents[0].fields.title")).isEqualTo("Title of alpha");
        assertThat(page.getString("documents[0].fields.purpose")).isEqualTo("Explains alpha.");
        assertThat(page.getList("documents[0].fields.tags")).as("the tags in byte order")
            .containsExactly("eta", "zeta");
        assertThat(page.getList("documents[1].fields.tags")).as("no tag: an empty list").isEmpty();
        assertThat(DigestCalls.digest(Surface.REST, scope).body().getList("documents[0].next.call"))
            .as("the REST name of the read").containsExactly("read");

        MoveCalls.Answer byAddress = MoveCalls.mcp("documents_read", Map.of("address", alpha, "include", "meta"));
        assertThat(byAddress.refused()).as("read takes the address of an entry unchanged (C6.4): " + byAddress.raw())
            .isFalse();
        assertThat(byAddress.body().getString("fields.language")).as("the read shows the other fields")
            .isEqualTo("en");
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    void the_folders_show_the_rows_of_the_scope_read_and_no_row_of_another_scope_or_tenant() {
        String scope = "digest-folders";
        String scopeId = DatabaseResource.scope(scope);
        String besideId = DatabaseResource.scope("digest-folders-beside");
        created(scope, "kept", "Explains kept.");
        DigestCalls.folderRow(DatabaseResource.TENANT, besideId, "default", "Beside", "The default of another scope.");
        DigestCalls.folderRow(DatabaseResource.OTHER_TENANT, DatabaseResource.OTHER_ID, "default", "Other tenant",
            "The default of another tenant.");
        DigestCalls.folderRow(DatabaseResource.TENANT, scopeId, "reports", "Reports", "A folder the scope declared.");
        DigestCalls.folderRow(DatabaseResource.TENANT, besideId, "minutes", "Minutes", "A folder of another scope.");
        DigestCalls.folderRow(DatabaseResource.OTHER_TENANT, DatabaseResource.OTHER_ID, "notes", "Notes",
            "A folder of another tenant.");
        Map<String, Object> reports = Map.of("folder", "reports", "title", "Reports", "purpose",
            "A folder the scope declared.", "withdrawn", false);
        try {
            for (Surface surface : Surface.values()) {
                assertThat(page(surface, scope, Optional.empty(), Optional.empty()).getList("folders"))
                    .as(surface + ": default without a row of its own, the folder the scope declared, and no row "
                        + "of another scope or tenant").containsExactly(Map.of("folder", "default", "withdrawn", false),
                        reports);
            }

            DigestCalls.folderRow(DatabaseResource.TENANT, scopeId, "default", "Handbook", "What the team agreed on.");
            for (Surface surface : Surface.values()) {
                assertThat(page(surface, scope, Optional.empty(), Optional.empty()).getList("folders"))
                    .as(surface + ": the title and the purpose of the row of default, which is no second folder")
                    .containsExactly(Map.of("folder", "default", "title", "Handbook", "purpose",
                        "What the team agreed on.", "withdrawn", false), reports);
            }
            JsonPath later = page(Surface.REST, scope, Optional.of(1), Optional.of(DigestCalls.cursor(
                DatabaseResource.TENANT, scope, "a")));
            assertThat(later.getMap("$")).as("a page after the first names no folder").doesNotContainKey("folders");
            assertThat(slugs(later)).containsExactly("kept");
        } finally {
            DigestCalls.noFolderRow(DatabaseResource.OTHER_ID, "default");
            DigestCalls.noFolderRow(DatabaseResource.OTHER_ID, "notes");
            DigestCalls.noFolderRow(besideId, "default");
            DigestCalls.noFolderRow(besideId, "minutes");
        }
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    void an_empty_scope_names_its_one_folder_and_no_document() {
        String scope = "digest-empty";
        DatabaseResource.scope(scope);
        for (Surface surface : Surface.values()) {
            JsonPath page = page(surface, scope, Optional.empty(), Optional.empty());
            assertThat(page.getMap("$").keySet()).as(surface + ": no cursor on the last page")
                .containsExactlyInAnyOrderElementsOf(MEMBERS);
            assertThat(page.getList("folders")).containsExactly(Map.of("folder", "default", "withdrawn", false));
            assertThat(page.getList("documents")).isEmpty();
            assertThat(page.getLong("remaining")).isZero();
        }
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    @OidcSecurity(claims = @Claim(key = "azp", value = WithoutRealm.CONSOLE))
    void a_document_in_the_trash_is_neither_listed_nor_counted_and_a_restore_brings_it_back() {
        String scope = "digest-trash";
        DatabaseResource.scope(scope);
        DigestCalls.created(scope, List.of("entry-a", "entry-b", "entry-c"));
        DigestCalls.trashed(scope, "entry-b");

        for (Surface surface : Surface.values()) {
            JsonPath first = page(surface, scope, Optional.of(1), Optional.empty());
            assertThat(slugs(first)).containsExactly("entry-a");
            assertThat(first.getLong("remaining")).as(surface + ": the trashed document is not counted").isEqualTo(1);
            assertThat(DigestCalls.walk(surface, scope, List.of(200)).stream().flatMap(page -> slugs(page).stream()))
                .containsExactly("entry-a", "entry-c");
        }

        Response read = given().queryParam("include", "meta").get("/api/" + scope + "/default/entry-b");
        MoveCalls.Answer restored = AdministrationCalls.restoreIn(scope, "entry-b",
            read.jsonPath().getString("conflict_token"), null);
        assertThat(restored.status()).as(restored.raw()).isEqualTo(200);

        JsonPath first = page(Surface.REST, scope, Optional.of(1), Optional.empty());
        assertThat(first.getLong("remaining")).as("restored, it counts again").isEqualTo(2);
        assertThat(DigestCalls.walk(Surface.MCP, scope, List.of(200)).stream()
            .flatMap(page -> slugs(page).stream())).containsExactly("entry-a", "entry-b", "entry-c");
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    void a_scope_the_caller_does_not_see_and_one_that_does_not_exist_answer_the_same_not_found() {
        MoveCalls.Answer absent = digest(Surface.REST, "digest-nowhere");
        for (String scope : List.of(DatabaseResource.PRIVATE, DatabaseResource.OTHER)) {
            MoveCalls.Answer hidden = digest(Surface.REST, scope);
            MoveCalls.refused(Surface.REST, hidden, "NOT_FOUND", 404);
            assertThat(hidden.raw()).as(scope + ": NOT_FOUND is the same for every cause (C8.4)")
                .isEqualTo(absent.raw());
            MoveCalls.Answer tool = digest(Surface.MCP, scope);
            MoveCalls.refused(Surface.MCP, tool, "NOT_FOUND", 404);
            assertThat(tool.body().getMap("$")).isEqualTo(digest(Surface.MCP, "digest-nowhere").body().getMap("$"));
        }
        MoveCalls.refused(Surface.REST, absent, "NOT_FOUND", 404);
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.FOREIGN_ROLE,
        augmentors = CallerPermissions.class)
    void a_caller_without_a_role_of_the_service_sees_no_scope() {
        String scopeId = DatabaseResource.scope("digest-roleless");
        DigestCalls.seeded(DatabaseResource.TENANT, scopeId, "seeded");
        for (Surface surface : Surface.values()) {
            MoveCalls.refused(surface, digest(surface, "digest-roleless"), "NOT_FOUND", 404);
        }
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.READER,
        augmentors = CallerPermissions.class)
    void a_reader_reads_the_catalogue() {
        String scopeId = DatabaseResource.scope("digest-reader");
        DigestCalls.seeded(DatabaseResource.TENANT, scopeId, "seeded");
        for (Surface surface : Surface.values()) {
            JsonPath page = page(surface, "digest-reader", Optional.empty(), Optional.empty());
            assertThat(slugs(page)).as(surface + ": documents.content.read reads the catalogue")
                .containsExactly("seeded");
            assertThat(page.getString("documents[0].fields.purpose")).isEqualTo("Laid down past the verbs.");
        }
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    void a_locked_scope_is_read_as_any_other() {
        String scope = "digest-locked";
        String scopeId = DatabaseResource.scope(scope);
        created(scope, "frozen", "Stays readable.");
        DatabaseResource.execute("UPDATE platform.scope SET locked = true WHERE id = '" + scopeId + "'");
        for (Surface surface : Surface.values()) {
            assertThat(slugs(page(surface, scope, Optional.empty(), Optional.empty()))).as(surface.name())
                .containsExactly("frozen");
        }
        for (String other : List.of(DatabaseResource.LOCKED, DatabaseResource.ARCHIVED)) {
            assertThat(digest(Surface.REST, other).status()).as(other).isEqualTo(200);
        }
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    void the_documents_of_another_scope_and_of_another_tenant_are_neither_listed_nor_counted() {
        String scope = "digest-alone";
        DatabaseResource.scope(scope);
        String besideId = DatabaseResource.scope("digest-alone-beside");
        DigestCalls.created(scope, List.of("own-a", "own-b"));
        DigestCalls.seeded(DatabaseResource.TENANT, besideId, "own-ab");
        DigestCalls.seeded(DatabaseResource.TENANT, DatabaseResource.PRIVATE_ID, "own-ac");
        DigestCalls.seeded(DatabaseResource.OTHER_TENANT, DatabaseResource.OTHER_ID, "own-ad");
        try {
            for (Surface surface : Surface.values()) {
                JsonPath first = page(surface, scope, Optional.of(1), Optional.empty());
                assertThat(slugs(first)).containsExactly("own-a");
                assertThat(first.getLong("remaining")).as(surface + ": the rest counts the scope's own alone")
                    .isEqualTo(1);
                JsonPath second = page(surface, scope, Optional.of(1), Optional.of(first.getString("next_cursor")));
                assertThat(slugs(second)).as("the slugs of other scopes between the two are not listed")
                    .containsExactly("own-b");
                assertThat(second.getLong("remaining")).isZero();
            }
        } finally {
            DigestCalls.unseeded(DatabaseResource.PRIVATE_ID, "own-ac");
            DigestCalls.unseeded(DatabaseResource.OTHER_ID, "own-ad");
        }
    }
}
