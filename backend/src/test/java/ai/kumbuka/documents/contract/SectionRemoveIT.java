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
import io.restassured.path.json.JsonPath;
import io.restassured.response.Response;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static ai.kumbuka.documents.contract.SectionCalls.address;
import static ai.kumbuka.documents.contract.SectionCalls.count;
import static ai.kumbuka.documents.contract.SectionCalls.document;
import static ai.kumbuka.documents.contract.SectionCalls.freeze;
import static ai.kumbuka.documents.contract.SectionCalls.head;
import static ai.kumbuka.documents.contract.SectionCalls.laid;
import static ai.kumbuka.documents.contract.SectionCalls.mcp;
import static ai.kumbuka.documents.contract.SectionCalls.read;
import static ai.kumbuka.documents.contract.SectionCalls.remove;
import static ai.kumbuka.documents.contract.SectionCalls.trash;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The remove of a section on REST and on MCP, against the running service and
 * PostgreSQL under the real roles, with the platform's read contract staged
 * (C22.3; REA-0001 S12, the sections concept, section 13): the section is
 * deleted at once with the rows that hang on it -- its tag attachments,
 * which the test attaches through {@code tag_attach}, and its edges and its
 * attachment references, which it lays down as the superuser, since no call
 * of this step writes them on their own -- its address is free
 * for a new section, and the document moves its time and its token and not
 * its version; the conflict token of the section; and the locks of the trash,
 * the archive and the protection, which the tests set as the migrator bound
 * to the tenant, past the verbs that set them.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
class SectionRemoveIT {

    @Test
    void a_remove_deletes_the_section_and_its_rows_frees_its_address_and_touches_the_document_but_not_its_version() {
        document("remove-gone");
        String token = laid("remove-gone", "intro", "Intro", "Body").getString("conflict_token");
        laid("remove-gone", "usage", "Usage", "Kept.");
        hang("remove-gone", "intro");
        assertThat(attached("remove-gone", "intro")).as("tag, edge and reference hang on the section").isEqualTo(3);
        JsonPath before = head("remove-gone");

        Response removed = remove("remove-gone", "intro", token);

        assertThat(removed.statusCode()).as(removed.asString()).isEqualTo(200);
        JsonPath after = removed.jsonPath();
        assertThat(after.getString("address")).as("the answer is the document")
            .isEqualTo("documents://" + SectionCalls.SCOPE + "/default/remove-gone");
        assertThat(after.getLong("fields.version")).as("the version of the document stays").isEqualTo(1);
        assertThat(after.getString("fields.updated_at")).as("the time of the document moves")
            .isNotEqualTo(before.getString("fields.updated_at"));
        assertThat(after.getString("conflict_token")).as("the token of the document moves")
            .isNotEqualTo(before.getString("conflict_token"));
        assertThat(removed.header("ETag")).isEqualTo("\"" + after.getString("conflict_token") + "\"");
        assertThat(head("remove-gone").getString("conflict_token")).isEqualTo(after.getString("conflict_token"));

        assertThat(read("remove-gone", "intro", "meta").statusCode()).as("the section is gone").isEqualTo(404);
        assertThat(count("SELECT count(*) FROM section s JOIN document d ON d.id = s.document_id WHERE d.slug = "
            + "'remove-gone' AND s.slug = 'intro'")).as("its row is deleted").isZero();
        assertThat(count("SELECT count(*) FROM tag_attachment WHERE token = 'remove-gone-tag'")).isZero();
        assertThat(count("SELECT count(*) FROM edge WHERE target_address = 'documents://remove-gone-edge'")).isZero();
        assertThat(count("SELECT count(*) FROM attachment_reference WHERE sha256 = '" + "b".repeat(64) + "'"))
            .isZero();
        assertThat(read("remove-gone", "usage", "meta").statusCode()).as("the other section stays").isEqualTo(200);

        JsonPath again = laid("remove-gone", "intro", "Intro again", "New body.");
        assertThat(again.getLong("fields.version")).as("the address is free for a new section").isEqualTo(1);
        assertThat(again.getLong("fields.ordinal")).as("appended after the section that stayed").isEqualTo(3);
    }

    @Test
    void a_remove_on_mcp_answers_the_document_and_the_section_reads_as_gone_on_rest() {
        document("remove-tool");
        String token = laid("remove-tool", "intro", "Intro", "Body").getString("conflict_token");

        Response removed = mcp("documents_remove", Map.of("address", address("remove-tool", "intro"),
            "conflict_token", token));

        assertThat(removed.jsonPath().getBoolean("result.isError")).as(removed.asString()).isFalse();
        assertThat(removed.jsonPath().getString("result.structuredContent.address"))
            .isEqualTo("documents://" + SectionCalls.SCOPE + "/default/remove-tool");
        assertThat(removed.jsonPath().getList("result.structuredContent.next.call")).containsExactly("documents_read");
        assertThat(read("remove-tool", "intro", "meta").statusCode()).isEqualTo(404);
    }

    @Test
    void a_remove_needs_the_token_of_the_section_and_a_stale_one_removes_nothing() {
        document("remove-token");
        String read = laid("remove-token", "intro", "Intro", "Body").getString("conflict_token");
        Response written = SectionCalls.write("remove-token", "intro", read, Map.of("body", "Changed"));
        assertThat(written.statusCode()).as(written.asString()).isEqualTo(200);

        Response tokenless = remove("remove-token", "intro", null);
        assertThat(tokenless.statusCode()).as(tokenless.asString()).isEqualTo(428);
        assertThat(tokenless.jsonPath().getString("reason")).isEqualTo("CONFLICT_TOKEN_MISSING");
        Response tool = mcp("documents_remove", Map.of("address", address("remove-token", "intro")));
        assertThat(tool.jsonPath().getString("result.structuredContent.reason")).isEqualTo("CONFLICT_TOKEN_MISSING");

        Response stale = remove("remove-token", "intro", read);
        assertThat(stale.statusCode()).as(stale.asString()).isEqualTo(412);
        assertThat(stale.jsonPath().getString("reason")).isEqualTo("CONFLICT_TOKEN_STALE");
        assertThat(stale.jsonPath().getString("data.attempted")).isEqualTo("remove");
        assertThat(stale.jsonPath().getString("data.address")).isEqualTo(address("remove-token", "intro"));
        assertThat(stale.jsonPath().getString("data.conflict_token"))
            .isEqualTo(written.jsonPath().getString("conflict_token"));
        assertThat(read("remove-token", "intro", "meta").statusCode()).as("nothing removed").isEqualTo(200);

        Response absent = remove("remove-token", "absent", read);
        assertThat(absent.statusCode()).as(absent.asString()).isEqualTo(404);
    }

    @Test
    void a_trashed_document_an_archived_and_a_protected_section_take_no_remove() {
        document("remove-frozen");
        String token = laid("remove-frozen", "intro", "Intro", "Body").getString("conflict_token");

        freeze("remove-frozen", "intro", "availability = 'archived'");
        refusedTransition(remove("remove-frozen", "intro", token));
        freeze("remove-frozen", "intro", "availability = 'active', protected = true");
        refusedTransition(remove("remove-frozen", "intro", token));
        Response tool = mcp("documents_remove", Map.of("address", address("remove-frozen", "intro"),
            "conflict_token", token));
        assertThat(tool.jsonPath().getString("result.structuredContent.reason")).isEqualTo("TRANSITION_REFUSED");
        freeze("remove-frozen", "intro", "protected = false");
        trash("remove-frozen");
        refusedTransition(remove("remove-frozen", "intro", token));

        assertThat(count("SELECT count(*) FROM section s JOIN document d ON d.id = s.document_id WHERE d.slug = "
            + "'remove-frozen'")).as("nothing removed").isEqualTo(1);
    }

    @Test
    void the_section_path_carries_read_write_remove_curate_and_protect_and_a_remove_takes_no_fields() {
        document("remove-routes");
        String token = laid("remove-routes", "intro", "Intro", "Body").getString("conflict_token");
        String path = SectionCalls.FOLDER + "/remove-routes/intro";

        for (Response refused : new Response[] {SectionCalls.json().delete(path), SectionCalls.json().post(path),
                SectionCalls.json().post(path + ":trash"), SectionCalls.json().get(path + ":remove")}) {
            assertThat(refused.statusCode()).as(refused.asString()).isEqualTo(405);
            assertThat(refused.header("Allow")).isEqualTo("GET, PUT, POST");
        }
        Response body = SectionCalls.json().header("If-Match", "\"" + token + "\"")
            .body(SectionCalls.text(Map.of("fields", Map.of("title", "t")))).post(path + ":remove");
        assertThat(body.statusCode()).as("a remove takes no fields: " + body.asString()).isEqualTo(400);
        assertThat(body.jsonPath().getString("reason")).isEqualTo("ARGUMENT_UNKNOWN");
        Response document = mcp("documents_remove", Map.of("address", "documents://" + SectionCalls.SCOPE
            + "/default/remove-routes", "conflict_token", token));
        assertThat(document.jsonPath().getString("result.structuredContent.reason")).isEqualTo("ADDRESS_TRUNCATED");
        assertThat(read("remove-routes", "intro", "meta").statusCode()).as("nothing removed").isEqualTo(200);
    }

    private static void refusedTransition(Response refused) {
        assertThat(refused.statusCode()).as(refused.asString()).isEqualTo(409);
        assertThat(refused.jsonPath().getString("reason")).isEqualTo("TRANSITION_REFUSED");
        assertThat(refused.jsonPath().getString("data.attempted")).isEqualTo("remove");
    }

    /**
     * Hangs a tag attachment, an edge and an attachment reference on a
     * section: the tag through the verb {@code tag_attach}, the edge and the
     * reference as the superuser.
     */
    private static void hang(String document, String section) {
        String owner = " FROM documents.section s JOIN documents.document d ON d.id = s.document_id WHERE d.slug = '"
            + document + "' AND d.folder = 'default' AND s.slug = '" + section + "'";
        TagCalls.declared(document + "-tag");
        TagCalls.tagged(OutlineCalls.Surface.REST, TagCalls.attach(OutlineCalls.Surface.REST,
            document + "/" + section, document + "-tag"), List.of(document + "-tag"));
        DatabaseResource.execute(
            "INSERT INTO documents.edge (id, tenant_id, scope_id, section_id, origin, target_address, target_scope, "
                + "state, created_at) SELECT gen_random_uuid(), s.tenant_id, s.scope_id, s.id, 'prose', "
                + "'documents://" + document + "-edge', 'probe-documents', 'unresolved', s.created_at" + owner,
            "INSERT INTO documents.attachment_reference (id, tenant_id, scope_id, section_id, kind, sha256, "
                + "created_at) SELECT gen_random_uuid(), s.tenant_id, s.scope_id, s.id, 'image', '"
                + "b".repeat(64) + "', s.created_at" + owner);
    }

    /** The rows that hang on a section: its tag attachments, edges and attachment references. */
    private static long attached(String document, String section) {
        String owned = " IN (SELECT s.id FROM section s JOIN document d ON d.id = s.document_id WHERE d.slug = '"
            + document + "' AND s.slug = '" + section + "')";
        return count("SELECT (SELECT count(*) FROM tag_attachment WHERE section_id" + owned + ") + (SELECT count(*) "
            + "FROM edge WHERE section_id" + owned + ") + (SELECT count(*) FROM attachment_reference WHERE section_id"
            + owned + ")");
    }
}
