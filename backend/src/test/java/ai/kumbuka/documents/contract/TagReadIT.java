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

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The member {@code tags} under {@code fields} of every answer that shows a
 * document or a section (ADR-0054 C9), against the running service and
 * PostgreSQL under the real roles (C22.3): the tokens of the object itself,
 * sorted by their bytes, {@code []} where it carries none, never absent -- on
 * read with {@code include=meta} and {@code include=body}, on the answers of
 * create, edit, write, remove, curate, protect, trash, restore and unprotect,
 * on the objects of query whose selection names {@code tags} ({@code select=*}
 * or a list with {@code tags}; another selection names {@code tags} under
 * {@code omitted} of the object), on the object of {@code CONFLICT_TOKEN_STALE}, and
 * on the document and every row of {@code include=outline} and
 * {@code include=fulldocument}. The read of the edges keeps its fields. The
 * tokens are attached in the reverse of their order, so that the order of the
 * answer is the service's. A change of the tags between two pages of an
 * outline leaves the cursor good: the token of the document stands.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
class TagReadIT {

    private static final String FIRST = "read-tag-a";
    private static final String SECOND = "read-tag-b";
    private static final List<String> BOTH = List.of(FIRST, SECOND);
    private static final int HARD_BOUND = 65_536;

    /** Declares the two tokens and attaches them to {@code path}, the second first. */
    private static void tagged(String path) {
        TagCalls.declared(FIRST, SECOND);
        TagCalls.tagged(Surface.REST, TagCalls.attach(Surface.REST, path, SECOND), List.of(SECOND));
        TagCalls.tagged(Surface.MCP, TagCalls.attach(Surface.MCP, path, FIRST), BOTH);
    }

    @Test
    void read_and_the_answers_of_the_writing_calls_carry_the_tags_of_the_object() {
        for (Surface surface : Surface.values()) {
            String document = "read-tags-" + surface.name().toLowerCase();
            MoveCalls.Answer created = MoveCalls.create(surface, document);
            assertThat(created.refused()).as(created.raw()).isFalse();
            assertThat(created.body().getList("fields.tags")).as("create: " + created.raw()).isEmpty();
            String sectionToken = SectionCalls.laid(document, "intro", "Intro", "Body.").getString("conflict_token");
            SectionCalls.laid(document, "bare", "Bare", "Body.");
            tagged(document);
            tagged(document + "/intro");

            assertThat(MoveCalls.read(surface, document, "meta", Optional.empty()).body().getList("fields.tags"))
                .as("read meta of the document").containsExactlyElementsOf(BOTH);
            assertThat(MoveCalls.read(surface, document + "/intro", "meta", Optional.empty()).body()
                .getList("fields.tags")).as("read meta of the section").containsExactlyElementsOf(BOTH);
            assertThat(MoveCalls.read(surface, document + "/intro", "body", Optional.empty()).body()
                .getList("fields.tags")).as("read body of the section").containsExactlyElementsOf(BOTH);
            assertThat(MoveCalls.read(surface, document + "/bare", "meta", Optional.empty()).body()
                .getList("fields.tags")).as("a section without a tag reads []").isEmpty();
            MoveCalls.Answer refs = MoveCalls.read(surface, document, "refs", Optional.empty());
            assertThat(refs.body().getMap("fields")).as("refs keeps its fields: " + refs.raw())
                .containsOnlyKeys("edges", "remaining");

            String token = SectionCalls.head(document).getString("conflict_token");
            MoveCalls.Answer edited = LifecycleCalls.answered(surface, MoveCalls.edit(surface, document, token,
                Map.of("title", "Edited")));
            assertThat(edited.body().getList("fields.tags")).as("edit").containsExactlyElementsOf(BOTH);
            MoveCalls.Answer stale = MoveCalls.edit(surface, document, token, Map.of("title", "Stale"));
            MoveCalls.refused(surface, stale, "CONFLICT_TOKEN_STALE", 412);
            assertThat(stale.body().getList("data.fields.tags")).as("the document of a stale token")
                .containsExactlyElementsOf(BOTH);

            MoveCalls.Answer written = LifecycleCalls.answered(surface, MoveCalls.write(surface,
                document + "/intro", sectionToken, Map.of("body", "Written.")));
            assertThat(written.body().getList("fields.tags")).as("write in place").containsExactlyElementsOf(BOTH);
            MoveCalls.Answer staleSection = MoveCalls.write(surface, document + "/intro", sectionToken,
                Map.of("body", "Stale."));
            MoveCalls.refused(surface, staleSection, "CONFLICT_TOKEN_STALE", 412);
            assertThat(staleSection.body().getList("data.fields.tags")).as("the section of a stale token")
                .containsExactlyElementsOf(BOTH);
            MoveCalls.Answer laid = MoveCalls.write(surface, document + "/new", null, Map.of("title", "New",
                "body", "New."));
            assertThat(laid.refused()).as(laid.raw()).isFalse();
            assertThat(laid.body().getList("fields.tags")).as("write on a free address").isEmpty();

            MoveCalls.Answer curated = LifecycleCalls.answered(surface, LifecycleCalls.curate(surface,
                document + "/intro", written.body().getString("conflict_token"), Map.of("availability",
                    "inactive")));
            assertThat(curated.body().getList("fields.tags")).as("curate").containsExactlyElementsOf(BOTH);
            MoveCalls.Answer guarded = LifecycleCalls.answered(surface, LifecycleCalls.protect(surface,
                document + "/intro", curated.body().getString("conflict_token")));
            assertThat(guarded.body().getList("fields.tags")).as("protect").containsExactlyElementsOf(BOTH);

            MoveCalls.Answer removed = LifecycleCalls.answered(surface, MoveCalls.remove(surface, document + "/new",
                laid.body().getString("conflict_token")));
            assertThat(removed.body().getList("fields.tags")).as("remove answers the document")
                .containsExactlyElementsOf(BOTH);
            MoveCalls.Answer trashed = LifecycleCalls.answered(surface, LifecycleCalls.trash(surface, document,
                removed.body().getString("conflict_token")));
            assertThat(trashed.body().getList("fields.tags")).as("trash").containsExactlyElementsOf(BOTH);
            assertThat(SectionCalls.head(document).getList("fields.tags")).as("a document in the trash reads its "
                + "tags").containsExactlyElementsOf(BOTH);
        }
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER,
        augmentors = CallerPermissions.class)
    @OidcSecurity(claims = @Claim(key = "azp", value = WithoutRealm.CONSOLE))
    void restore_and_unprotect_answer_with_the_tags_of_the_object() {
        SectionCalls.document("read-tags-admin");
        tagged("read-tags-admin");
        String laid = SectionCalls.laid("read-tags-admin", "intro", "Intro", "Body.").getString("conflict_token");
        tagged("read-tags-admin/intro");
        String token = LifecycleCalls.answered(Surface.REST, LifecycleCalls.protect(Surface.REST,
            "read-tags-admin/intro", laid)).body().getString("conflict_token");
        MoveCalls.Answer unprotected = AdministrationCalls.unprotect("read-tags-admin/intro", token, null);
        assertThat(unprotected.status()).as(unprotected.raw()).isEqualTo(200);
        assertThat(unprotected.body().getList("fields.tags")).as("unprotect").containsExactlyElementsOf(BOTH);
        String trashed = LifecycleCalls.answered(Surface.REST, LifecycleCalls.trash(Surface.REST, "read-tags-admin",
            SectionCalls.head("read-tags-admin").getString("conflict_token"))).body().getString("conflict_token");
        MoveCalls.Answer restored = AdministrationCalls.restore("read-tags-admin", trashed, null);
        assertThat(restored.status()).as(restored.raw()).isEqualTo(200);
        assertThat(restored.body().getList("fields.tags")).as("restore").containsExactlyElementsOf(BOTH);
    }

    @Test
    void the_objects_of_query_carry_their_tags_where_the_selection_names_them() {
        SectionCalls.document("read-tags-listed-a");
        SectionCalls.document("read-tags-listed-b");
        tagged("read-tags-listed-b");
        Response page = given().queryParam("target", "document").queryParam("page_size", 5)
            .queryParam("sort", "created_at").queryParam("direction", "desc").queryParam("select", "*")
            .get(SectionCalls.FOLDER);
        assertThat(page.statusCode()).as(page.asString()).isEqualTo(200);
        JsonPath listed = page.jsonPath();
        assertThat(listed.getList("objects.findAll { it.fields.tags == null }")).as("no object without tags")
            .isEmpty();
        assertThat(listed.getList("objects.find { it.address == '" + MoveCalls.address("read-tags-listed-a")
            + "' }.fields.tags")).isEmpty();
        assertThat(listed.getList("objects.find { it.address == '" + MoveCalls.address("read-tags-listed-b")
            + "' }.fields.tags")).containsExactlyElementsOf(BOTH);
        MoveCalls.Answer tool = MoveCalls.mcp("documents_query", Map.of("scope", SectionCalls.SCOPE, "folder",
            "default", "target", "document", "page_size", 5, "sort", "created_at", "direction", "desc", "select",
            "tags"));
        assertThat(tool.body().getList("objects.find { it.address == '" + MoveCalls.address("read-tags-listed-b")
            + "' }.fields.tags")).containsExactlyElementsOf(BOTH);
    }

    @Test
    void the_outline_and_the_full_document_carry_the_tags_of_the_document_and_of_every_row() {
        SectionCalls.document("read-tags-outline");
        SectionCalls.laid("read-tags-outline", "one", "One", "Body.");
        SectionCalls.laid("read-tags-outline", "two", "Two", "Body.");
        tagged("read-tags-outline");
        tagged("read-tags-outline/two");
        for (Surface surface : Surface.values()) {
            for (String include : List.of("outline", "fulldocument")) {
                JsonPath page = OutlineCalls.page(surface, "read-tags-outline", include, Optional.empty());
                assertThat(page.getList("fields.tags")).as(include + " document").containsExactlyElementsOf(BOTH);
                assertThat(page.getList("fields.sections.slug")).containsExactly("one", "two");
                assertThat(page.getList("fields.sections[0].tags")).as(include + " row without").isEmpty();
                assertThat(page.getList("fields.sections[1].tags")).as(include + " row with")
                    .containsExactlyElementsOf(BOTH);
            }
        }
    }

    @Test
    void a_tag_attached_between_two_pages_of_the_full_document_leaves_the_cursor_good() {
        SectionCalls.document("read-tags-cursor");
        for (int i = 0; i < 5; i++) {
            SectionCalls.laid("read-tags-cursor", "big-" + i, "Big " + i, "x".repeat(HARD_BOUND));
        }
        for (Surface surface : Surface.values()) {
            JsonPath first = OutlineCalls.page(surface, "read-tags-cursor", "fulldocument", Optional.empty());
            String cursor = first.getString("fields.next_cursor");
            assertThat(cursor).as("a second page follows").isNotEmpty();
            String token = surface == Surface.REST ? FIRST : SECOND;
            TagCalls.declared(token);
            TagCalls.tagged(surface, TagCalls.attach(surface, "read-tags-cursor", token), List.of(token));
            TagCalls.tagged(surface, TagCalls.attach(surface, "read-tags-cursor/big-4", token), List.of(token));

            JsonPath second = OutlineCalls.page(surface, "read-tags-cursor", "fulldocument", Optional.of(cursor));
            assertThat(second.getList("fields.sections.slug")).as("the cursor stays good").containsExactly("big-4");
            assertThat(second.getList("fields.tags")).as("the document reads its tag").contains(token);
            assertThat(second.getList("fields.sections[0].tags")).contains(token);
            TagCalls.tagged(surface, TagCalls.detach(surface, "read-tags-cursor", token), List.of());
            TagCalls.tagged(surface, TagCalls.detach(surface, "read-tags-cursor/big-4", token), List.of());
            assertThat(OutlineCalls.page(surface, "read-tags-cursor", "fulldocument", Optional.of(cursor))
                .getList("fields.sections.slug")).as("a detach leaves it good too").containsExactly("big-4");
        }
    }
}
