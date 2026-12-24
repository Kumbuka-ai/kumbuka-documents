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
import io.restassured.specification.RequestSpecification;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Who laid a document or a section down and who changed it last, against
 * PostgreSQL under the runtime role, verb by verb, with two subjects of the
 * bound tenant who both see the scope of the class: A, the writer, and B, the
 * second member. The identity of a call is fixed per test method, so where B
 * changes an object, A's laying-down is the row as A's create leaves it --
 * laid down past every policy with {@code creator} and {@code contributor}
 * naming A at {@link #LAID} --, and the create by A itself is a case of its
 * own, over REST.
 *
 * <p>Where a call moves {@code updated_at}, the answer and the row name A as
 * {@code creator} and B as {@code contributor}, and the time of the row lies
 * after {@link #LAID}: an edit with effect, a write that lays a section down
 * (the section B's on both, the document B's as contributor), a write in place
 * of the body or of the title alone (the section alone), a remove, a curate, a
 * protect, a trash, and restore and unprotect on the administration surface.
 * Where it does not, the row names A as both and its time stays: an edit, a
 * write, a curate and a protect without effect, an unprotect of a section that
 * is not protected, a new order (on the sections; the document moves),
 * the repetition of an idempotency key, derive, tag_attach and tag_detach. A
 * row of before V7 takes B as its contributor on its next change and keeps no
 * creator, which its answer then lacks. Create, edit and write refuse either
 * member under {@code fields} with {@code ARGUMENT_UNKNOWN}.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
class CreatorContributorIT {

    private static final String SCOPE = "creator-contributor";
    private static final String FOLDER = "/api/" + SCOPE + "/default";
    private static final String A = "probe-writer";
    private static final String B = "probe-second";
    private static final String LAID = "2026-12-14T06:00:00Z";
    private static final String TAG = "team:creator";
    private static final Map<String, String> BY_A = Map.of("creator", "'" + A + "'", "contributor", "'" + A + "'");

    private static String scopeId;

    @BeforeEach
    void theScope() {
        scopeId = DatabaseResource.scope(SCOPE);
        DatabaseResource.declare(scopeId, TAG, "declared");
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    void a_create_and_a_write_that_lays_a_section_down_name_their_caller_creator_and_contributor() {
        Response created = SectionCalls.json().body(SectionCalls.text(Map.of("slug", "created", "fields",
            Map.of("title", "T", "purpose", "P", "language", "en")))).post(FOLDER);
        assertThat(created.statusCode()).as(created.asString()).isEqualTo(201);
        assertThat(created.jsonPath().getString("fields.creator")).isEqualTo(A);
        assertThat(created.jsonPath().getString("fields.contributor")).isEqualTo(A);
        assertThat(documentRow("created")).as("the row under the runtime role").isEqualTo(A + "|" + A + "|true");

        Response laid = write("created/intro", null, Map.of("title", "Intro", "body", "Body."));
        assertThat(laid.statusCode()).as(laid.asString()).isEqualTo(201);
        assertThat(laid.jsonPath().getString("fields.creator")).isEqualTo(A);
        assertThat(laid.jsonPath().getString("fields.contributor")).isEqualTo(A);
        assertThat(sectionRow("created", "intro")).isEqualTo(A + "|" + A + "|true");
    }

    @Test
    @TestSecurity(user = DatabaseResource.SECOND, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    void an_edit_with_effect_makes_its_caller_the_contributor_and_one_without_effect_moves_nothing() {
        document("edited");
        JsonPath edited = answered(edit("edited", LAID, Map.of("title", "Another title")));
        assertThat(edited.getString("fields.creator")).isEqualTo(A);
        assertThat(edited.getString("fields.contributor")).isEqualTo(B);
        assertThat(documentRow("edited")).isEqualTo(A + "|" + B + "|true");

        document("unedited");
        JsonPath unedited = answered(edit("unedited", LAID, Map.of("title", "Title of unedited")));
        assertThat(unedited.getString("fields.contributor")).isEqualTo(A);
        assertThat(documentRow("unedited")).as("an edit without effect").isEqualTo(A + "|" + A + "|false");
    }

    @Test
    @TestSecurity(user = DatabaseResource.SECOND, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    void a_new_order_makes_the_caller_contributor_of_the_document_and_of_no_section() {
        document("ordered");
        section("ordered", "one", BY_A);
        section("ordered", "two", BY_A);

        JsonPath ordered = answered(edit("ordered", LAID, Map.of("order", List.of("two", "one"))));

        assertThat(ordered.getString("fields.contributor")).isEqualTo(B);
        assertThat(documentRow("ordered")).isEqualTo(A + "|" + B + "|true");
        assertThat(sectionRow("ordered", "one")).as("a section placed anew").isEqualTo(A + "|" + A + "|false");
        assertThat(sectionRow("ordered", "two")).as("a section placed anew").isEqualTo(A + "|" + A + "|false");
    }

    @Test
    @TestSecurity(user = DatabaseResource.SECOND, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    void a_write_that_lays_a_section_down_makes_the_caller_its_creator_and_the_contributor_of_the_document() {
        document("laying");

        Response laid = write("laying/fresh", null, Map.of("title", "Fresh", "body", "Fresh body."));

        assertThat(laid.statusCode()).as(laid.asString()).isEqualTo(201);
        assertThat(laid.jsonPath().getString("fields.creator")).isEqualTo(B);
        assertThat(laid.jsonPath().getString("fields.contributor")).isEqualTo(B);
        assertThat(sectionRow("laying", "fresh")).isEqualTo(B + "|" + B + "|true");
        assertThat(documentRow("laying")).as("the creator of the document stays").isEqualTo(A + "|" + B + "|true");
    }

    @Test
    @TestSecurity(user = DatabaseResource.SECOND, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    void a_write_in_place_with_effect_moves_the_section_alone_and_one_without_effect_moves_nothing() {
        document("in-place");
        section("in-place", "intro", BY_A);
        Response written = write("in-place/intro", LAID, Map.of("body", "Another body."));
        assertThat(written.statusCode()).as(written.asString()).isEqualTo(200);
        assertThat(written.jsonPath().getString("fields.creator")).isEqualTo(A);
        assertThat(written.jsonPath().getString("fields.contributor")).isEqualTo(B);
        assertThat(sectionRow("in-place", "intro")).isEqualTo(A + "|" + B + "|true");
        assertThat(documentRow("in-place")).as("the document is untouched").isEqualTo(A + "|" + A + "|false");

        document("unwritten");
        section("unwritten", "intro", BY_A);
        Response same = write("unwritten/intro", LAID, Map.of("title", "Title of intro", "body", "Body of intro."));
        assertThat(same.statusCode()).as(same.asString()).isEqualTo(200);
        assertThat(same.jsonPath().getString("fields.contributor")).isEqualTo(A);
        assertThat(sectionRow("unwritten", "intro")).as("a write without effect").isEqualTo(A + "|" + A + "|false");
    }

    @Test
    @TestSecurity(user = DatabaseResource.SECOND, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    void a_write_in_place_of_the_title_alone_moves_the_section_and_not_the_document() {
        document("retitled");
        section("retitled", "intro", BY_A);
        Response written = write("retitled/intro", LAID, Map.of("title", "Another title"));
        assertThat(written.statusCode()).as(written.asString()).isEqualTo(200);
        assertThat(written.jsonPath().getString("fields.creator")).isEqualTo(A);
        assertThat(written.jsonPath().getString("fields.contributor")).isEqualTo(B);
        assertThat(sectionRow("retitled", "intro")).as("the title alone").isEqualTo(A + "|" + B + "|true");
        assertThat(documentRow("retitled")).as("the document is untouched").isEqualTo(A + "|" + A + "|false");
    }

    @Test
    @TestSecurity(user = DatabaseResource.SECOND, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    void a_remove_makes_the_caller_contributor_of_the_document() {
        document("removing");
        section("removing", "intro", BY_A);

        JsonPath removed = answered(SectionCalls.json().header("If-Match", "\"" + LAID + "\"")
            .post(FOLDER + "/removing/intro:remove"));

        assertThat(removed.getString("fields.creator")).isEqualTo(A);
        assertThat(removed.getString("fields.contributor")).isEqualTo(B);
        assertThat(documentRow("removing")).isEqualTo(A + "|" + B + "|true");
    }

    @Test
    @TestSecurity(user = DatabaseResource.SECOND, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    void a_curate_with_effect_makes_the_caller_contributor_and_one_without_effect_moves_nothing() {
        document("curated");
        section("curated", "intro", BY_A);
        JsonPath curated = answered(lifecycle("curated/intro:curate", Map.of("fields",
            Map.of("availability", "inactive"))));
        assertThat(curated.getString("fields.creator")).isEqualTo(A);
        assertThat(curated.getString("fields.contributor")).isEqualTo(B);
        assertThat(sectionRow("curated", "intro")).isEqualTo(A + "|" + B + "|true");

        document("uncurated");
        section("uncurated", "intro", BY_A);
        answered(lifecycle("uncurated/intro:curate", Map.of("fields", Map.of("availability", "active"))));
        assertThat(sectionRow("uncurated", "intro")).as("a curate without effect").isEqualTo(A + "|" + A + "|false");
    }

    @Test
    @TestSecurity(user = DatabaseResource.SECOND, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    void a_protect_makes_the_caller_contributor_and_one_of_a_protected_section_moves_nothing() {
        document("protecting");
        section("protecting", "intro", BY_A);
        JsonPath guarded = answered(lifecycle("protecting/intro:protect", null));
        assertThat(guarded.getString("fields.creator")).isEqualTo(A);
        assertThat(guarded.getString("fields.contributor")).isEqualTo(B);
        assertThat(sectionRow("protecting", "intro")).isEqualTo(A + "|" + B + "|true");

        document("reprotecting");
        section("reprotecting", "intro", Map.of("creator", "'" + A + "'", "contributor", "'" + A + "'",
            "protected", "true"));
        answered(lifecycle("reprotecting/intro:protect", null));
        assertThat(sectionRow("reprotecting", "intro")).as("a protect of a protected section")
            .isEqualTo(A + "|" + A + "|false");
    }

    @Test
    @TestSecurity(user = DatabaseResource.SECOND, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    void a_trash_makes_the_caller_contributor_and_trashed_by() {
        document("trashing");

        JsonPath trashed = answered(lifecycle("trashing:trash", null));

        assertThat(trashed.getString("fields.creator")).isEqualTo(A);
        assertThat(trashed.getString("fields.contributor")).isEqualTo(B);
        assertThat(trashed.getString("fields.trashed_by")).isEqualTo(B);
        assertThat(documentRow("trashing")).isEqualTo(A + "|" + B + "|true");
    }

    @Test
    @TestSecurity(user = DatabaseResource.SECOND, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    @OidcSecurity(claims = @Claim(key = "azp", value = WithoutRealm.CONSOLE))
    void a_restore_and_an_unprotect_on_the_administration_surface_make_the_caller_contributor() {
        QueryCalls.seeded(scopeId, "default", "restoring", Map.of("creator", "'" + A + "'", "contributor",
            "'" + A + "'", "existence", "'trashed'", "trashed_by", "'" + A + "'", "trashed_at", "'" + LAID + "'"),
            List.of());
        MoveCalls.Answer restored = AdministrationCalls.restoreIn(SCOPE, "restoring", LAID, null);
        assertThat(restored.status()).as(restored.raw()).isEqualTo(200);
        assertThat(restored.body().getString("fields.creator")).isEqualTo(A);
        assertThat(restored.body().getString("fields.contributor")).isEqualTo(B);
        assertThat(documentRow("restoring")).isEqualTo(A + "|" + B + "|true");

        document("unprotecting");
        section("unprotecting", "intro", Map.of("creator", "'" + A + "'", "contributor", "'" + A + "'",
            "protected", "true"));
        MoveCalls.Answer lifted = AdministrationCalls.unprotectIn(SCOPE, "unprotecting/intro", LAID, null);
        assertThat(lifted.status()).as(lifted.raw()).isEqualTo(200);
        assertThat(lifted.body().getString("fields.creator")).isEqualTo(A);
        assertThat(lifted.body().getString("fields.contributor")).isEqualTo(B);
        assertThat(sectionRow("unprotecting", "intro")).isEqualTo(A + "|" + B + "|true");
    }

    @Test
    @TestSecurity(user = DatabaseResource.SECOND, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    @OidcSecurity(claims = @Claim(key = "azp", value = WithoutRealm.CONSOLE))
    void an_unprotect_of_a_section_that_is_not_protected_moves_nothing() {
        document("unguarded");
        section("unguarded", "intro", BY_A);
        MoveCalls.Answer lifted = AdministrationCalls.unprotectIn(SCOPE, "unguarded/intro", LAID, null);
        assertThat(lifted.status()).as(lifted.raw()).isEqualTo(200);
        assertThat(lifted.body().getString("fields.creator")).isEqualTo(A);
        assertThat(lifted.body().getString("fields.contributor")).isEqualTo(A);
        assertThat(sectionRow("unguarded", "intro")).as("an unprotect without effect")
            .isEqualTo(A + "|" + A + "|false");
    }

    @Test
    @TestSecurity(user = DatabaseResource.SECOND, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    void the_repetition_of_an_idempotency_key_writes_no_contributor() {
        document("repeated");
        Response first = SectionCalls.json().header("If-Match", "\"" + LAID + "\"")
            .header("Idempotency-Key", "creator-repeat-1").body(SectionCalls.text(Map.of("fields",
                Map.of("title", "Repeated title")))).patch(FOLDER + "/repeated");
        assertThat(first.statusCode()).as(first.asString()).isEqualTo(200);
        assertThat(first.jsonPath().getString("fields.contributor")).isEqualTo(B);
        DatabaseResource.asMigratorInTenant("UPDATE documents.document SET contributor = '" + A + "' WHERE scope_id = '"
            + scopeId + "' AND slug = 'repeated'");
        String before = storedTime("repeated");

        Response repeated = SectionCalls.json().header("If-Match", "\"" + LAID + "\"")
            .header("Idempotency-Key", "creator-repeat-1").body(SectionCalls.text(Map.of("fields",
                Map.of("title", "Repeated title")))).patch(FOLDER + "/repeated");

        assertThat(repeated.statusCode()).as(repeated.asString()).isEqualTo(200);
        assertThat(repeated.jsonPath().getString("conflict_token")).as("the first answer")
            .isEqualTo(first.jsonPath().getString("conflict_token"));
        assertThat(documentRow("repeated")).as("the repetition wrote no contributor").startsWith(A + "|" + A + "|");
        assertThat(storedTime("repeated")).as("nor a time").isEqualTo(before);
    }

    @Test
    @TestSecurity(user = DatabaseResource.SECOND, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    void derive_tag_attach_and_tag_detach_move_no_contributor() {
        document("untouched");
        section("untouched", "intro", BY_A);
        for (String path : List.of("untouched", "untouched/intro")) {
            MoveCalls.Answer derived = DeriveCalls.call(Surface.REST, SCOPE, path,
                DeriveCalls.sent(DeriveCalls.fields("summary", "A summary of the guide."), 1));
            assertThat(DeriveCalls.derived(Surface.REST, derived).getString("fields.contributor")).as(path)
                .isEqualTo(A);
            for (String verb : List.of("tag_attach", "tag_detach")) {
                MoveCalls.Answer tagged = TagCalls.call(Surface.REST, verb, SCOPE, path, TAG);
                assertThat(tagged.status()).as(tagged.raw()).isEqualTo(200);
                assertThat(tagged.body().getString("fields.contributor")).as(verb + " " + path).isEqualTo(A);
            }
        }
        assertThat(documentRow("untouched")).isEqualTo(A + "|" + A + "|false");
        assertThat(sectionRow("untouched", "intro")).isEqualTo(A + "|" + A + "|false");
    }

    @Test
    @TestSecurity(user = DatabaseResource.SECOND, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    void a_row_of_before_v7_takes_a_contributor_on_its_next_change_and_keeps_no_creator() {
        document("earlier", Map.of());
        Response read = SectionCalls.json().queryParam("include", "meta").get(FOLDER + "/earlier");
        assertThat(read.statusCode()).as(read.asString()).isEqualTo(200);
        assertThat(read.jsonPath().getMap("fields")).as("neither member without a value (C7.2)")
            .doesNotContainKeys("creator", "contributor");

        JsonPath edited = answered(edit("earlier", LAID, Map.of("title", "Changed later")));

        assertThat(edited.getMap("fields")).doesNotContainKey("creator");
        assertThat(edited.getString("fields.contributor")).isEqualTo(B);
        assertThat(documentRow("earlier")).isEqualTo("-|" + B + "|true");
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    void creator_and_contributor_are_no_argument_of_a_writing_call() {
        Response create = SectionCalls.json().body(SectionCalls.text(Map.of("slug", "argued-create", "fields",
            Map.of("title", "T", "purpose", "P", "language", "en", "creator", B)))).post(FOLDER);
        MoveCalls.Answer refusedCreate = MoveCalls.rest(create);
        MoveCalls.refused(Surface.REST, refusedCreate, "ARGUMENT_UNKNOWN", 400);
        assertThat(refusedCreate.body().getList("data.accepts")).as(refusedCreate.raw())
            .doesNotContain("fields.creator", "fields.contributor");
        assertThat(DatabaseResource.asRuntime(DatabaseResource.TENANT, A, "SELECT count(*) FROM document WHERE "
            + "scope_id = '" + scopeId + "' AND slug = 'argued-create'")).as("nothing laid down").isZero();
        Response createContributor = SectionCalls.json().body(SectionCalls.text(Map.of("slug", "argued-create",
            "fields", Map.of("title", "T", "purpose", "P", "language", "en", "contributor", B)))).post(FOLDER);
        MoveCalls.refused(Surface.REST, MoveCalls.rest(createContributor), "ARGUMENT_UNKNOWN", 400);
        assertThat(DatabaseResource.asRuntime(DatabaseResource.TENANT, A, "SELECT count(*) FROM document WHERE "
            + "scope_id = '" + scopeId + "' AND slug = 'argued-create'")).as("nothing laid down").isZero();

        document("argued");
        for (String member : List.of("creator", "contributor")) {
            MoveCalls.refused(Surface.REST, MoveCalls.rest(edit("argued", LAID, Map.of(member, B))),
                "ARGUMENT_UNKNOWN", 400);
        }
        section("argued", "intro", BY_A);
        for (String member : List.of("creator", "contributor")) {
            MoveCalls.refused(Surface.REST, MoveCalls.rest(write("argued/intro", LAID, Map.of(member, B))),
                "ARGUMENT_UNKNOWN", 400);
        }
        assertThat(documentRow("argued")).isEqualTo(A + "|" + A + "|false");
        assertThat(sectionRow("argued", "intro")).isEqualTo(A + "|" + A + "|false");
    }

    /** Lays down, past every policy, the document {@code slug} as A's create leaves it, at {@link #LAID}. */
    private static void document(String slug) {
        document(slug, BY_A);
    }

    private static void document(String slug, Map<String, String> columns) {
        QueryCalls.seeded(scopeId, "default", slug, columns, List.of());
    }

    /** Lays down, past every policy, the section {@code section} of {@code document} with {@code columns}. */
    private static void section(String document, String section, Map<String, String> columns) {
        QueryCalls.seededSection(scopeId, "default", document, section, columns, List.of());
    }

    private static Response edit(String document, String token, Map<String, Object> fields) {
        return SectionCalls.json().header("If-Match", "\"" + token + "\"")
            .body(SectionCalls.text(Map.of("fields", fields))).patch(FOLDER + "/" + document);
    }

    private static Response write(String path, String token, Map<String, Object> fields) {
        RequestSpecification call = SectionCalls.json().body(SectionCalls.text(Map.of("fields", fields)));
        if (token != null) {
            call = call.header("If-Match", "\"" + token + "\"");
        }
        return call.put(FOLDER + "/" + path);
    }

    /** A call {@code POST .../{path}} under the token {@link #LAID}, with {@code body} where given. */
    private static Response lifecycle(String path, Map<String, Object> body) {
        RequestSpecification call = SectionCalls.json().header("If-Match", "\"" + LAID + "\"");
        if (body != null) {
            call = call.body(SectionCalls.text(body));
        }
        return call.post(FOLDER + "/" + path);
    }

    /** The body of an answer 200. */
    private static JsonPath answered(Response answer) {
        assertThat(answer.statusCode()).as(answer.asString()).isEqualTo(200);
        return answer.jsonPath();
    }

    /**
     * {@code creator|contributor|moved} of the document {@code slug} as the
     * runtime role reads it, {@code -} for an empty column, {@code moved}
     * whether its time lies after {@link #LAID}.
     */
    private static String documentRow(String slug) {
        return DatabaseResource.textAsRuntime(DatabaseResource.TENANT, B, "SELECT coalesce(creator, '-') || '|' || "
            + "coalesce(contributor, '-') || '|' || (updated_at > timestamptz '" + LAID + "') FROM document WHERE "
            + "scope_id = '" + scopeId + "' AND folder = 'default' AND slug = '" + slug + "'");
    }

    /** {@code creator|contributor|moved} of the section {@code section} of {@code document}, as above. */
    private static String sectionRow(String document, String section) {
        return DatabaseResource.textAsRuntime(DatabaseResource.TENANT, B, "SELECT coalesce(s.creator, '-') || '|' || "
            + "coalesce(s.contributor, '-') || '|' || (s.updated_at > timestamptz '" + LAID + "') FROM section s "
            + "JOIN document d ON d.id = s.document_id WHERE d.scope_id = '" + scopeId + "' AND d.folder = 'default' "
            + "AND d.slug = '" + document + "' AND s.slug = '" + section + "'");
    }

    /** The time of the document {@code slug} as the runtime role reads it, as text. */
    private static String storedTime(String slug) {
        return DatabaseResource.textAsRuntime(DatabaseResource.TENANT, B, "SELECT updated_at::text FROM document "
            + "WHERE scope_id = '" + scopeId + "' AND slug = '" + slug + "'");
    }
}
