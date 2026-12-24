/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.contract;

import ai.kumbuka.documents.DatabaseResource;
import ai.kumbuka.documents.ObjectStoreResource;
import ai.kumbuka.documents.WithoutRealm;
import ai.kumbuka.documents.platform.CallerPermissions;
import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import io.restassured.response.Response;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static ai.kumbuka.documents.contract.AttachmentCalls.bucket;
import static ai.kumbuka.documents.contract.AttachmentCalls.delivered;
import static ai.kumbuka.documents.contract.AttachmentCalls.erasePath;
import static ai.kumbuka.documents.contract.AttachmentCalls.erased;
import static ai.kumbuka.documents.contract.AttachmentCalls.paths;
import static ai.kumbuka.documents.contract.AttachmentCalls.pdf;
import static ai.kumbuka.documents.contract.AttachmentCalls.refused;
import static ai.kumbuka.documents.contract.AttachmentCalls.sha256;
import static ai.kumbuka.documents.contract.AttachmentCalls.unreferenced;
import static ai.kumbuka.documents.contract.AttachmentCalls.uploaded;
import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The erasure of an object of the attachment store (REA-0001 S11, A3),
 * against the running service, PostgreSQL under the runtime role and
 * SeaweedFS behind its S3 API with the service's identity, called from the
 * console without a delegated identity: an object that sections name is
 * refused with {@code ATTACHMENT_REFERENCED}, naming every one of them once,
 * a section of a document in the trash among them, in the order of their
 * code points, and stays in the store; an object no section names is erased,
 * the one alone, its bucket stays, its delivery answers {@code NOT_FOUND}
 * afterwards and the same bytes upload anew with {@code 201}; a conflict
 * token and an idempotency key it is sent are not read; and the same bytes in
 * two scopes, named in one, are erased in the other alone, whose answers name
 * nothing of the first. The expected addresses are written here.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@WithTestResource(ObjectStoreResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
@OidcSecurity(claims = @Claim(key = "azp", value = WithoutRealm.CONSOLE))
class AttachmentEraseIT {

    @Test
    void an_object_sections_name_is_refused_naming_each_once_in_code_point_order_and_stays_in_the_store() {
        String scope = "erase-named";
        String scopeId = DatabaseResource.scope(scope);
        byte[] bytes = pdf("erase named");
        String key = "file/" + sha256(bytes);
        assertThat(uploaded(scope, bytes, "application/pdf").statusCode()).isEqualTo(201);
        String body = "See ![it](/attachments/" + scope + "/" + key + ") and ![again](/attachments/" + scope + "/"
            + key + ").";
        for (String document : List.of("b", "b-c", "a")) {
            ExpandCalls.document(scope, document);
            ExpandCalls.section(scope, document, "x", body);
        }
        ExpandCalls.section(scope, "a", "y", body);
        ExpandCalls.document(scope, "trashed");
        ExpandCalls.section(scope, "trashed", "x", body);
        DatabaseResource.asMigratorInTenant("UPDATE documents.document SET existence = 'trashed', trashed_by = '"
            + DatabaseResource.WRITER + "', trashed_at = updated_at WHERE scope_id = '" + scopeId
            + "' AND slug = 'trashed'");
        ExpandCalls.document(scope, "silent");
        ExpandCalls.section(scope, "silent", "x", "Names nothing.");

        Response refusal = erased(scope, "file", sha256(bytes));

        refused(refusal, "ATTACHMENT_REFERENCED", 409, "erase");
        assertThat(refusal.jsonPath().getList("data.addresses")).containsExactly(
            "documents://erase-named/default/a/x", "documents://erase-named/default/a/y",
            "documents://erase-named/default/b-c/x", "documents://erase-named/default/b/x",
            "documents://erase-named/default/trashed/x");
        assertThat(refusal.jsonPath().getMap("data").keySet()).containsExactlyInAnyOrder("attempted", "addresses");
        assertThat(refusal.jsonPath().getString("message")).as("the message names no address")
            .doesNotContain("documents://").doesNotContain("erase-named");
        assertThat(ObjectStoreResource.keys(bucket(scopeId))).containsExactly(key);
    }

    @Test
    void an_object_no_section_names_is_erased_alone_and_its_bytes_upload_anew() {
        String scope = "erase-free";
        String scopeId = DatabaseResource.scope(scope);
        byte[] gone = pdf("erase gone");
        byte[] kept = pdf("erase kept");
        assertThat(uploaded(scope, gone, "application/pdf").statusCode()).isEqualTo(201);
        assertThat(uploaded(scope, kept, "application/pdf").statusCode()).isEqualTo(201);
        assertThat(delivered(scope, "file", sha256(gone)).statusCode()).as("delivered before").isEqualTo(200);

        Response erasure = given().header("If-Match", "\"2026-01-01T00:00:00Z\"").header("Idempotency-Key", "erase-key")
            .post(erasePath(scope, "file", sha256(gone)));

        assertThat(erasure.statusCode()).as(erasure.asString()).isEqualTo(200);
        assertThat(erasure.jsonPath().getMap("")).containsExactlyInAnyOrderEntriesOf(Map.of(
            "path", "/attachments/erase-free/file/" + sha256(gone), "kind", "file", "sha256", sha256(gone)));
        assertThat(ObjectStoreResource.keys(bucket(scopeId))).containsExactly("file/" + sha256(kept));
        refused(delivered(scope, "file", sha256(gone)), "NOT_FOUND", 404, null);
        assertThat(erased(scope, "file", sha256(gone)).statusCode()).as("erased once, then absent").isEqualTo(404);

        Response again = uploaded(scope, gone, "application/pdf", "again.pdf");
        assertThat(again.statusCode()).as("the same bytes are laid down anew: " + again.asString()).isEqualTo(201);
        assertThat(ObjectStoreResource.head(bucket(scopeId), "file/" + sha256(gone)).orElseThrow().metadata())
            .as("with the metadata of the new upload").containsEntry("file-name", "again.pdf");
    }

    @Test
    void the_bucket_stays_once_its_last_object_is_erased() {
        String scope = "erase-last";
        String scopeId = DatabaseResource.scope(scope);
        byte[] bytes = pdf("erase last");
        assertThat(uploaded(scope, bytes, "application/pdf").statusCode()).isEqualTo(201);

        assertThat(erased(scope, "file", sha256(bytes)).statusCode()).isEqualTo(200);

        assertThat(ObjectStoreResource.keys(bucket(scopeId))).isEmpty();
        assertThat(ObjectStoreResource.stands(bucket(scopeId))).as("the bucket stays, empty").isTrue();
    }

    @Test
    void the_same_bytes_in_two_scopes_named_in_one_are_erased_in_the_other_alone() {
        String left = "erase-left";
        String right = "erase-right";
        String leftId = DatabaseResource.scope(left);
        String rightId = DatabaseResource.scope(right);
        byte[] bytes = pdf("erase twice");
        String key = "file/" + sha256(bytes);
        assertThat(uploaded(left, bytes, "application/pdf").statusCode()).isEqualTo(201);
        assertThat(uploaded(right, bytes, "application/pdf").statusCode()).isEqualTo(201);
        ExpandCalls.document(left, "naming");
        ExpandCalls.section(left, "naming", "intro", "See ![it](/attachments/" + left + "/" + key + ").");

        Response unnamed = erased(right, "file", sha256(bytes));
        Response named = erased(left, "file", sha256(bytes));

        assertThat(unnamed.statusCode()).as(unnamed.asString()).isEqualTo(200);
        assertThat(unnamed.asString()).doesNotContain(left);
        assertThat(ObjectStoreResource.keys(bucket(rightId))).doesNotContain(key);
        refused(named, "ATTACHMENT_REFERENCED", 409, "erase");
        assertThat(named.jsonPath().getList("data.addresses")).containsExactly(
            "documents://erase-left/default/naming/intro");
        assertThat(ObjectStoreResource.keys(bucket(leftId))).containsExactly(key);
        assertThat(paths(unreferenced(right, Map.of()))).isEmpty();
    }
}
