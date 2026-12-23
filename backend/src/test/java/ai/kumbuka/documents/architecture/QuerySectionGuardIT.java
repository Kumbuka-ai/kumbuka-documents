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
 * The guard of the query of sections (REA-0001 S8, S9), observed red on every
 * build: a page and a count of the target {@code section} over every folder of
 * the scope ({@code *}), with a filter on {@code document/...}, on the tags of
 * the section and of its document and on {@code derived_summary_state}, take
 * no section of another scope, and no section, no tag and no machine field of
 * another tenant. The database keeps none of them out of a read of the runtime role
 * by the scope -- the tenant policies bind the tenant, and the restrictive
 * policies {@code *_scope_visible} hold for writes alone --, so it is the
 * binding of the statement of the page and of the count to the scope read
 * that does, and the binding of the tenant by the ORM and the tenant policy.
 * The red state shows both halves: the runtime role reads the section of a
 * scope the writer does not see and, bound to the other tenant, the section
 * of that tenant that names the scope read; the same section laid down in the
 * scope read comes into the page and the count, and is taken out again; and a
 * tag and a machine field of another tenant on a section of the scope read,
 * which change nothing, change the page once they are moved into the tenant
 * of the call, and are moved back. A tag, a machine field or a section of
 * another scope cannot hang on an object of the scope read at all: their
 * foreign keys name the scope of their owner (V3, V6), so the scope bound in
 * the subqueries and in the join is a second hold no row can test, and this
 * guard shows no red state for it.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
class QuerySectionGuardIT {

    private static final String SCOPE = "guard-query-sections";
    private static final String TAG = "guard:section";
    private static final String DOCUMENT_TAG = "guard:document";
    private static final String FILTER = "document/slug in ('guard-sections-own', 'guard-sections-private', "
        + "'guard-sections-tenant') and tags/any(t: t eq '" + TAG + "') and document/tags/any(t: t eq '"
        + DOCUMENT_TAG + "') and derived_summary_state eq 'present' and document/derived_summary_state eq 'present'";

    @Test
    void a_page_and_a_count_of_sections_take_no_section_of_another_scope_or_tenant() {
        String scopeId = DatabaseResource.scope(SCOPE);
        seeded(TENANT, scopeId, "guard-sections-own");
        seeded(TENANT, PRIVATE_ID, "guard-sections-private");
        seeded(OTHER_TENANT, scopeId, "guard-sections-tenant");
        try {
            assertThat(DatabaseResource.asRuntime(TENANT, WRITER, "SELECT count(*) FROM section s JOIN document d ON "
                + "d.id = s.document_id WHERE s.scope_id = '" + PRIVATE_ID + "' AND d.slug = 'guard-sections-private'"))
                .as("RED STATE: the runtime role, bound to the tenant and the writer, reads the section of a scope "
                    + "the writer does not see; no policy keeps it out of a read").isEqualTo(1L);
            assertThat(DatabaseResource.asRuntime(OTHER_TENANT, OTHER_MEMBER, "SELECT count(*) FROM section s JOIN "
                + "machine_field f ON f.section_id = s.id WHERE s.scope_id = '" + scopeId + "'"))
                .as("RED STATE: and bound to the other tenant, the section and the machine field of that tenant "
                    + "that name the scope read; the binding of the tenant alone keeps them out").isEqualTo(1L);

            JsonPath kept = page(FILTER);
            assertThat(documents(kept)).as("the scope read gives its own section alone").containsExactly(
                "guard-sections-own");
            assertThat(kept.getLong("count")).as("and counts it alone").isEqualTo(1L);

            DatabaseResource.execute("DELETE FROM documents.document WHERE slug = 'guard-sections-private'");
            seeded(TENANT, scopeId, "guard-sections-private");
            try {
                JsonPath leaked = page(FILTER);
                assertThat(documents(leaked)).as("RED STATE: the same section in the scope read comes into the page: "
                    + leaked.prettify()).containsExactly("guard-sections-own", "guard-sections-private");
                assertThat(leaked.getLong("count")).as("RED STATE: and into the count").isEqualTo(2L);
            } finally {
                DatabaseResource.execute("DELETE FROM documents.document WHERE slug = 'guard-sections-private'");
                seeded(TENANT, PRIVATE_ID, "guard-sections-private");
            }
            JsonPath back = page(FILTER);
            assertThat(documents(back)).as("taken out again, the page holds its own section again")
                .containsExactly("guard-sections-own");
            assertThat(back.getLong("count")).isEqualTo(1L);
        } finally {
            DatabaseResource.execute("DELETE FROM documents.document WHERE slug IN ('guard-sections-private', "
                + "'guard-sections-tenant')");
        }
    }

    @Test
    void a_tag_and_a_machine_field_of_another_tenant_on_a_section_change_no_result_and_no_state() {
        String scopeId = DatabaseResource.scope("guard-query-sections-all");
        DatabaseResource.execute("INSERT INTO documents.document (id, tenant_id, scope_id, folder, slug, title, "
            + "purpose, language, existence, version, conflict_token, created_at, updated_at) VALUES "
            + "(gen_random_uuid(), '" + TENANT + "', '" + scopeId + "', 'default', 'guard-sections-all', 't', 'p', "
            + "'en', 'live', 1, now(), now(), now()) ON CONFLICT DO NOTHING",
            "INSERT INTO documents.section (id, tenant_id, scope_id, document_id, slug, ordinal, title, body, "
                + "language_effective, availability, protected, existence, version, conflict_token, created_at, "
                + "updated_at) SELECT gen_random_uuid(), d.tenant_id, d.scope_id, d.id, 'intro', 1, 't', 'b', 'en', "
                + "'active', false, 'live', 1, now(), now(), now() FROM documents.document d WHERE d.scope_id = '"
                + scopeId + "' AND d.slug = 'guard-sections-all' AND NOT EXISTS (SELECT 1 FROM documents.section x "
                + "WHERE x.document_id = d.id)",
            "INSERT INTO documents.tag_attachment (id, tenant_id, scope_id, document_id, section_id, token, "
                + "created_at) SELECT gen_random_uuid(), '" + OTHER_TENANT + "', s.scope_id, NULL, s.id, "
                + "'guard:foreign', now() FROM documents.section s WHERE s.scope_id = '" + scopeId + "' ON CONFLICT "
                + "DO NOTHING",
            "INSERT INTO documents.machine_field (id, tenant_id, scope_id, document_id, section_id, name, value, "
                + "written_by, model, node, witnessed, input_version, written_at) SELECT gen_random_uuid(), '"
                + OTHER_TENANT + "', s.scope_id, NULL, s.id, 'summary', '\"foreign\"'::jsonb, 'other', 'm', NULL, "
                + "false, 1, now() FROM documents.section s WHERE s.scope_id = '" + scopeId + "' ON CONFLICT DO NOTHING");
        String path = "/api/guard-query-sections-all/*";
        try {
            assertThat(DatabaseResource.asRuntime(OTHER_TENANT, OTHER_MEMBER, "SELECT count(*) FROM tag_attachment "
                + "WHERE scope_id = '" + scopeId + "' AND token = 'guard:foreign'") + DatabaseResource.asRuntime(
                    OTHER_TENANT, OTHER_MEMBER, "SELECT count(*) FROM machine_field WHERE scope_id = '" + scopeId + "'"))
                .as("RED STATE: bound to the other tenant, the runtime role reads its tag and its machine field on the "
                    + "section of the scope read").isEqualTo(2L);
            JsonPath all = sections(path, "tags/all(t: t eq '" + TAG + "') and derived_summary_state eq 'absent'");
            assertThat(all.getList("objects.address")).as("the tag and the machine field of the other tenant change "
                + "nothing").hasSize(1);
            assertThat(all.getString("objects[0].fields.derived_summary_state")).isEqualTo("absent");
            assertThat(all.getList("objects[0].fields.tags")).isEmpty();
            assertThat(all.getLong("count")).isEqualTo(1L);
            assertThat(sections(path, "tags/any(t: t eq 'guard:foreign') or derived_summary_state eq 'present'")
                .getList("objects")).as("nor are they found").isEmpty();

            DatabaseResource.execute("UPDATE documents.tag_attachment SET tenant_id = '" + TENANT + "' WHERE scope_id "
                + "= '" + scopeId + "'", "UPDATE documents.machine_field SET tenant_id = '" + TENANT + "' WHERE "
                + "scope_id = '" + scopeId + "'");
            try {
                JsonPath leaked = sections(path, "tags/all(t: t eq '" + TAG + "') and derived_summary_state eq "
                    + "'absent'");
                assertThat(leaked.getList("objects")).as("RED STATE: the same tag and machine field in the tenant of "
                    + "the call leave the section out: " + leaked.prettify()).isEmpty();
                JsonPath found = sections(path, "derived_summary_state eq 'present'");
                assertThat(found.getString("objects[0].fields.derived_summary_state"))
                    .as("RED STATE: and the machine field makes its summary present").isEqualTo("present");
            } finally {
                DatabaseResource.execute("UPDATE documents.tag_attachment SET tenant_id = '" + OTHER_TENANT
                    + "' WHERE scope_id = '" + scopeId + "'", "UPDATE documents.machine_field SET tenant_id = '"
                    + OTHER_TENANT + "' WHERE scope_id = '" + scopeId + "'");
            }
            assertThat(sections(path, "tags/all(t: t eq '" + TAG + "') and derived_summary_state eq 'absent'")
                .getList("objects")).as("moved back, the section is found again").hasSize(1);
        } finally {
            DatabaseResource.execute("DELETE FROM documents.document WHERE slug = 'guard-sections-all'");
        }
    }

    /**
     * Lays down, past every policy, in the scope {@code scopeId} of
     * {@code tenant}, the live document {@code slug} tagged
     * {@value #DOCUMENT_TAG} with the section {@code intro} tagged
     * {@value #TAG}, each with a machine summary derived from its version.
     */
    private static void seeded(String tenant, String scopeId, String slug) {
        String document = "(SELECT d.id FROM documents.document d WHERE d.tenant_id = '" + tenant + "' AND d.scope_id = '"
            + scopeId + "' AND d.slug = '" + slug + "')";
        String section = "(SELECT s.id FROM documents.section s WHERE s.document_id = " + document + ")";
        String machine = "INSERT INTO documents.machine_field (id, tenant_id, scope_id, document_id, section_id, name, "
            + "value, written_by, model, node, witnessed, input_version, written_at) VALUES (gen_random_uuid(), '"
            + tenant + "', '" + scopeId + "', ";
        DatabaseResource.execute("INSERT INTO documents.document (id, tenant_id, scope_id, folder, slug, title, "
            + "purpose, language, existence, version, conflict_token, created_at, updated_at) VALUES "
            + "(gen_random_uuid(), '" + tenant + "', '" + scopeId + "', 'default', '" + slug + "', 't', 'p', 'en', "
            + "'live', 1, now(), now(), now()) ON CONFLICT DO NOTHING",
            "INSERT INTO documents.section (id, tenant_id, scope_id, document_id, slug, ordinal, title, body, "
                + "language_effective, availability, protected, existence, version, conflict_token, created_at, "
                + "updated_at) SELECT gen_random_uuid(), '" + tenant + "', '" + scopeId + "', " + document
                + ", 'intro', 1, 't', 'b', 'en', 'active', false, 'live', 1, now(), now(), now() WHERE NOT EXISTS ("
                + "SELECT 1 FROM documents.section x WHERE x.document_id = " + document + ")",
            "INSERT INTO documents.tag_attachment (id, tenant_id, scope_id, document_id, section_id, token, created_at) "
                + "VALUES (gen_random_uuid(), '" + tenant + "', '" + scopeId + "', " + document + ", NULL, '"
                + DOCUMENT_TAG + "', now()) ON CONFLICT DO NOTHING",
            "INSERT INTO documents.tag_attachment (id, tenant_id, scope_id, document_id, section_id, token, created_at) "
                + "VALUES (gen_random_uuid(), '" + tenant + "', '" + scopeId + "', NULL, " + section + ", '" + TAG
                + "', now()) ON CONFLICT DO NOTHING",
            machine + document + ", NULL, 'summary', '\"d\"'::jsonb, 'w', 'm', NULL, false, 1, now()) ON CONFLICT "
                + "DO NOTHING",
            machine + "NULL, " + section + ", 'summary', '\"s\"'::jsonb, 'w', 'm', NULL, false, 1, now()) ON CONFLICT "
                + "DO NOTHING");
    }

    private static JsonPath page(String filter) {
        return sections("/api/" + SCOPE + "/*", filter);
    }

    private static JsonPath sections(String path, String filter) {
        Response answer = given().queryParam("target", "section").queryParam("filter", filter)
            .queryParam("select", "*").queryParam("count", true).get(path);
        assertThat(answer.statusCode()).as(answer.asString()).isEqualTo(200);
        return answer.jsonPath();
    }

    /** The slugs of the documents of the sections of {@code page}, in its order. */
    private static List<String> documents(JsonPath page) {
        List<String> addresses = page.getList("objects.address");
        return addresses.stream().map(address -> address.split("/")[address.split("/").length - 2]).toList();
    }
}
