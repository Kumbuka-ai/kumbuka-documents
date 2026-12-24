/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.architecture;

import ai.kumbuka.documents.DatabaseResource;
import ai.kumbuka.documents.WithoutRealm;
import ai.kumbuka.documents.platform.CallerPermissions;
import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import io.quarkus.test.security.TestSecurity;
import io.restassured.path.json.JsonPath;
import io.restassured.response.Response;
import org.junit.jupiter.api.Test;

import java.util.List;

import static ai.kumbuka.documents.DatabaseResource.OTHER_MEMBER;
import static ai.kumbuka.documents.DatabaseResource.OTHER_TENANT;
import static ai.kumbuka.documents.DatabaseResource.PRIVATE_ID;
import static ai.kumbuka.documents.DatabaseResource.TENANT;
import static ai.kumbuka.documents.DatabaseResource.WRITER;
import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The guard of a filter on {@code creator} (the concept of
 * the documents, section 6), observed red on every build: a query that finds
 * the objects a subject laid down finds no document and no section of a scope
 * the caller does not see, and none of another tenant, although the same
 * subject is their {@code creator} there. The filter adds no reach of its
 * own: it is part of the statement of the page, which is bound to the one
 * scope read, and the tenant is bound by the ORM and the tenant policy. The
 * database keeps none of the foreign rows out of a read of the runtime role
 * by the scope, so the red state first shows that the runtime role reads
 * them, bound to the subject and the tenant, and then that the same document
 * comes into the page once it stands in the scope or the tenant read, and its
 * section, laid down again with it there, into the page of sections; each is
 * taken back. A move takes the section of the document off, as the foreign
 * key of a section on its document and its scope asks, so the red state of
 * the page of sections lays the section down anew where the document stands.
 * The same filter on the scope the caller does not see answers no page but
 * {@code NOT_FOUND}, for documents and for sections. The guard reads on
 * {@code GET}.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
class CreatorFilterGuardIT {

    private static final String SCOPE = "guard-creator";
    private static final String FILTER = "creator eq 'probe-writer'";

    @Test
    void a_filter_on_creator_finds_no_object_of_an_unseen_scope_or_another_tenant_with_the_same_creator() {
        String scopeId = DatabaseResource.scope(SCOPE);
        seeded(TENANT, scopeId, "guard-creator-own");
        seeded(TENANT, PRIVATE_ID, "guard-creator-private");
        seeded(OTHER_TENANT, scopeId, "guard-creator-tenant");
        try {
            assertThat(DatabaseResource.asRuntime(TENANT, WRITER, "SELECT count(*) FROM document WHERE scope_id = '"
                + PRIVATE_ID + "' AND creator = 'probe-writer'")).as("RED STATE: the runtime role, bound to the "
                + "tenant and the writer, reads the document the writer laid down in a scope the writer does not "
                + "see; no policy keeps it out of a read").isEqualTo(1L);
            assertThat(DatabaseResource.asRuntime(TENANT, WRITER, "SELECT count(*) FROM section WHERE scope_id = '"
                + PRIVATE_ID + "' AND creator = 'probe-writer'")).as("RED STATE: and its section").isEqualTo(1L);
            assertThat(DatabaseResource.asRuntime(OTHER_TENANT, OTHER_MEMBER, "SELECT count(*) FROM document WHERE "
                + "scope_id = '" + scopeId + "' AND creator = 'probe-writer'")).as("RED STATE: and bound to the "
                + "other tenant, the document of that tenant in the scope read, with the same creator; the binding "
                + "of the tenant alone keeps it out").isEqualTo(1L);

            assertThat(documents()).as("the scope read gives its own document alone")
                .containsExactly("guard-creator-own");
            assertThat(sections(FILTER)).as("and its own section alone").containsExactly("guard-creator-own/intro");
            assertThat(sections("document/creator eq 'probe-writer'")).as("through its document as well")
                .containsExactly("guard-creator-own/intro");

            moveDocument("scope_id = '" + PRIVATE_ID + "'", "scope_id = '" + scopeId + "'", "guard-creator-private");
            try {
                assertThat(documents()).as("RED STATE: the same document in the scope read comes into the page")
                    .containsExactly("guard-creator-own", "guard-creator-private");
                seeded(TENANT, scopeId, "guard-creator-private");
                assertThat(sections(FILTER)).as("RED STATE: and its section, laid down again with it in the scope "
                    + "read, comes into the page of sections")
                    .containsExactlyInAnyOrder("guard-creator-own/intro", "guard-creator-private/intro");
            } finally {
                moveDocument("scope_id = '" + scopeId + "'", "scope_id = '" + PRIVATE_ID + "'",
                    "guard-creator-private");
            }
            moveDocument("tenant_id = '" + OTHER_TENANT + "'", "tenant_id = '" + TENANT + "'",
                "guard-creator-tenant");
            try {
                assertThat(documents()).as("RED STATE: the document of the other tenant, moved into the tenant of "
                    + "the call, comes into the page").containsExactly("guard-creator-own", "guard-creator-tenant");
                seeded(TENANT, scopeId, "guard-creator-tenant");
                assertThat(sections(FILTER)).as("RED STATE: and its section, laid down again with it in the tenant "
                    + "of the call, comes into the page of sections")
                    .containsExactlyInAnyOrder("guard-creator-own/intro", "guard-creator-tenant/intro");
            } finally {
                moveDocument("tenant_id = '" + TENANT + "'", "tenant_id = '" + OTHER_TENANT + "'",
                    "guard-creator-tenant");
            }
            assertThat(documents()).as("moved back, the page holds its own document again")
                .containsExactly("guard-creator-own");
            assertThat(sections(FILTER)).as("and the page of sections its own section")
                .containsExactly("guard-creator-own/intro");
            for (String target : List.of("document", "section")) {
                Response unseen = given().queryParam("target", target).queryParam("filter", FILTER)
                    .get("/api/" + DatabaseResource.PRIVATE + "/*");
                assertThat(unseen.statusCode()).as(target + ": the scope the writer does not see answers no page: "
                    + unseen.asString()).isEqualTo(404);
            }
        } finally {
            DatabaseResource.execute("DELETE FROM documents.document WHERE slug IN ('guard-creator-private', "
                + "'guard-creator-tenant')");
        }
    }

    /**
     * Lays down, past every policy, the live document {@code slug} in the
     * scope {@code scopeId} of {@code tenant} and its one section
     * {@code intro}, both with the writer as {@code creator} and
     * {@code contributor}.
     */
    private static void seeded(String tenant, String scopeId, String slug) {
        DatabaseResource.execute("INSERT INTO documents.document (id, tenant_id, scope_id, folder, slug, title, "
            + "purpose, language, existence, version, conflict_token, created_at, updated_at, creator, contributor) "
            + "VALUES (gen_random_uuid(), '" + tenant + "', '" + scopeId + "', 'default', '" + slug + "', 't', 'p', "
            + "'en', 'live', 1, now(), now(), now(), 'probe-writer', 'probe-writer') ON CONFLICT DO NOTHING",
            "INSERT INTO documents.section (id, tenant_id, scope_id, document_id, slug, ordinal, title, body, "
                + "language_effective, availability, protected, existence, version, conflict_token, created_at, "
                + "updated_at, creator, contributor) SELECT gen_random_uuid(), d.tenant_id, d.scope_id, d.id, "
                + "'intro', 1, 't', 'b', 'en', 'active', false, 'live', 1, now(), now(), now(), 'probe-writer', "
                + "'probe-writer' FROM documents.document d WHERE d.tenant_id = '" + tenant + "' AND d.scope_id = '"
                + scopeId + "' AND d.slug = '" + slug + "' AND NOT EXISTS (SELECT 1 FROM documents.section x WHERE "
                + "x.document_id = d.id)");
    }

    /**
     * Moves the document {@code slug} where {@code from} holds so that
     * {@code to} holds, past every policy. Its section is taken off first, as
     * the foreign key of a section on its document and its scope asks, and is
     * laid down again by the caller where it needs one.
     */
    private static void moveDocument(String from, String to, String slug) {
        DatabaseResource.execute("DELETE FROM documents.section WHERE document_id IN (SELECT id FROM "
                + "documents.document WHERE " + from + " AND slug = '" + slug + "')",
            "UPDATE documents.document SET " + to + " WHERE " + from + " AND slug = '" + slug
                + "'");
    }

    /** The slugs of the documents of {@value #SCOPE} over every folder that {@value #FILTER} finds. */
    private static List<String> documents() {
        Response answer = given().queryParam("target", "document").queryParam("filter", FILTER)
            .get("/api/" + SCOPE + "/*");
        assertThat(answer.statusCode()).as(answer.asString()).isEqualTo(200);
        return paths(answer.jsonPath());
    }

    /** The paths of the sections of {@value #SCOPE} over every folder that {@code filter} finds. */
    private static List<String> sections(String filter) {
        Response answer = given().queryParam("target", "section").queryParam("filter", filter)
            .get("/api/" + SCOPE + "/*");
        assertThat(answer.statusCode()).as(answer.asString()).isEqualTo(200);
        return paths(answer.jsonPath());
    }

    private static List<String> paths(JsonPath page) {
        String prefix = "documents://" + SCOPE + "/default/";
        List<String> addresses = page.getList("objects.address");
        return addresses.stream().map(address -> address.substring(prefix.length())).toList();
    }
}
