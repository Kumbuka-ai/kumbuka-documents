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

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static ai.kumbuka.documents.contract.AttachmentCalls.bucket;
import static ai.kumbuka.documents.contract.AttachmentCalls.paths;
import static ai.kumbuka.documents.contract.AttachmentCalls.pdf;
import static ai.kumbuka.documents.contract.AttachmentCalls.png;
import static ai.kumbuka.documents.contract.AttachmentCalls.sha256;
import static ai.kumbuka.documents.contract.AttachmentCalls.unreferenced;
import static ai.kumbuka.documents.contract.AttachmentCalls.uploaded;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The query of the unreferenced objects of the attachment store (REA-0001
 * S11), against the running service, PostgreSQL under the runtime role and
 * SeaweedFS behind its S3 API with the service's identity, called from the
 * console without a delegated identity: of one referenced and two
 * unreferenced objects it shows exactly the two, each with its path, kind,
 * digest, size and the time the store lists; pages of one object run over
 * both kinds, files before images, each object once; an object under
 * {@code export/} and a key outside the form of an object never appear; a
 * scope without a bucket answers an empty last page and lays none down; an
 * object a section of a document in the trash names counts as referenced
 * until the trash is emptied; and the same bytes in two scopes, named in one
 * of them, are referenced there and unreferenced in the other, whose answer
 * names nothing of the first. Each scope is the test's own; the expected
 * order is the order of the digests, computed here.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@WithTestResource(ObjectStoreResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
@OidcSecurity(claims = @Claim(key = "azp", value = WithoutRealm.CONSOLE))
class UnreferencedAttachmentsIT {

    @Test
    void of_one_referenced_and_two_unreferenced_objects_exactly_the_two_are_shown_with_their_values() {
        String scope = "unref-values";
        String scopeId = DatabaseResource.scope(scope);
        byte[] first = pdf("unreferenced first");
        byte[] named = png("unreferenced named");
        byte[] second = pdf("unreferenced second");
        Instant before = Instant.now().minusSeconds(2);
        for (Map.Entry<byte[], String> object : List.of(Map.entry(first, "application/pdf"),
                Map.entry(named, "image/png"), Map.entry(second, "application/pdf"))) {
            Response upload = uploaded(scope, object.getKey(), object.getValue());
            assertThat(upload.statusCode()).as(upload.asString()).isEqualTo(201);
        }
        ExpandCalls.document(scope, "guide");
        ExpandCalls.section(scope, "guide", "intro", "The plan: ![plan](/attachments/" + scope + "/image/"
            + sha256(named) + ").");

        Response page = unreferenced(scope, Map.of());

        assertThat(page.statusCode()).as(page.asString()).isEqualTo(200);
        assertThat(page.jsonPath().getMap("").keySet()).as("a last page: objects alone, no next_cursor (C9.2)")
            .containsExactly("objects");
        List<Map<String, Object>> objects = page.jsonPath().getList("objects");
        List<byte[]> expected = new ArrayList<>(List.of(first, second));
        expected.sort((left, right) -> sha256(left).compareTo(sha256(right)));
        assertThat(objects).hasSize(2);
        for (int at = 0; at < 2; at++) {
            byte[] bytes = expected.get(at);
            Map<String, Object> object = objects.get(at);
            assertThat(object.keySet()).containsExactlyInAnyOrder("path", "kind", "sha256", "size", "last_modified");
            assertThat(object).containsEntry("path", "/attachments/" + scope + "/file/" + sha256(bytes))
                .containsEntry("kind", "file").containsEntry("sha256", sha256(bytes))
                .containsEntry("size", bytes.length);
            String lastModified = (String) object.get("last_modified");
            assertThat(lastModified).as("ISO 8601 in UTC").endsWith("Z");
            Instant listed = Instant.parse(lastModified);
            assertThat(listed).isBetween(before, Instant.now().plusSeconds(2));
            Instant headed = ObjectStoreResource.head(bucket(scopeId), "file/" + sha256(bytes)).orElseThrow()
                .lastModified();
            assertThat(Duration.between(headed, listed).abs()).as("the time the store keeps for the object")
                .isLessThanOrEqualTo(Duration.ofSeconds(1));
        }
    }

    @Test
    void pages_of_one_object_run_over_both_kinds_files_first_each_object_once() {
        String scope = "unref-pages";
        DatabaseResource.scope(scope);
        List<String> files = new ArrayList<>();
        List<String> images = new ArrayList<>();
        for (String unique : List.of("pages one", "pages two")) {
            assertThat(uploaded(scope, pdf(unique), "application/pdf").statusCode()).isEqualTo(201);
            assertThat(uploaded(scope, png(unique), "image/png").statusCode()).isEqualTo(201);
            files.add("/attachments/" + scope + "/file/" + sha256(pdf(unique)));
            images.add("/attachments/" + scope + "/image/" + sha256(png(unique)));
        }
        files.sort(String::compareTo);
        images.sort(String::compareTo);
        List<String> expected = new ArrayList<>(files);
        expected.addAll(images);

        List<String> shown = new ArrayList<>();
        String after = null;
        int calls = 0;
        do {
            Response page = after == null ? unreferenced(scope, Map.of("page_size", 1))
                : unreferenced(scope, Map.of("page_size", 1, "after", after));
            List<String> paths = paths(page);
            assertThat(paths).as(page.asString()).hasSizeLessThanOrEqualTo(1);
            shown.addAll(paths);
            after = page.jsonPath().getString("next_cursor");
            calls++;
        } while (after != null && calls < 10);

        assertThat(shown).containsExactlyElementsOf(expected);
        assertThat(calls).as("four objects, a page each, and at most one empty last page").isBetween(4, 5);
    }

    @Test
    void an_object_under_export_and_a_key_outside_the_form_never_appear_and_a_scope_without_a_bucket_lays_none() {
        String scope = "unref-export";
        String scopeId = DatabaseResource.scope(scope);
        byte[] bytes = pdf("unreferenced export");
        assertThat(uploaded(scope, bytes, "application/pdf").statusCode()).isEqualTo(201);
        byte[] archive = "an archive".getBytes(StandardCharsets.US_ASCII);
        ObjectStoreResource.lay(bucket(scopeId), "export/" + sha256(archive), archive, "application/zip");
        ObjectStoreResource.lay(bucket(scopeId), "export/archive.zip", archive, "application/zip");
        ObjectStoreResource.lay(bucket(scopeId), "file/not-a-digest", archive, "text/plain");
        ObjectStoreResource.lay(bucket(scopeId), "image/" + sha256(archive) + "/name.png", archive, "image/png");

        assertThat(paths(unreferenced(scope, Map.of()))).containsExactly("/attachments/" + scope + "/file/"
            + sha256(bytes));

        String empty = "unref-no-bucket";
        String emptyId = DatabaseResource.scope(empty);
        Response none = unreferenced(empty, Map.of());
        assertThat(paths(none)).isEmpty();
        assertThat(none.jsonPath().getMap("").keySet()).containsExactly("objects");
        assertThat(ObjectStoreResource.stands(bucket(emptyId))).as("the query lays no bucket down").isFalse();
    }

    @Test
    void an_object_named_by_a_section_of_a_document_in_the_trash_is_referenced_until_the_trash_is_emptied() {
        String scope = "unref-trash";
        String scopeId = DatabaseResource.scope(scope);
        byte[] bytes = pdf("unreferenced trash");
        String path = "/attachments/" + scope + "/file/" + sha256(bytes);
        assertThat(uploaded(scope, bytes, "application/pdf").statusCode()).isEqualTo(201);
        ExpandCalls.document(scope, "held");
        ExpandCalls.section(scope, "held", "intro", "See ![the file](" + path + ").");
        DatabaseResource.asMigratorInTenant("UPDATE documents.document SET existence = 'trashed', trashed_by = '"
            + DatabaseResource.WRITER + "', trashed_at = updated_at WHERE scope_id = '" + scopeId
            + "' AND slug = 'held'");

        assertThat(paths(unreferenced(scope, Map.of()))).as("a document in the trash names its objects").isEmpty();

        MoveCalls.Answer emptied = AdministrationCalls.emptyIn(scope, Map.of("addresses",
            List.of("documents://" + scope + "/default/held")));
        assertThat(emptied.status()).as(emptied.raw()).isEqualTo(200);
        assertThat(paths(unreferenced(scope, Map.of()))).as("the emptying took its references")
            .containsExactly(path);
    }

    @Test
    void the_same_bytes_in_two_scopes_named_in_one_are_unreferenced_in_the_other_alone() {
        String left = "unref-left";
        String right = "unref-right";
        DatabaseResource.scope(left);
        DatabaseResource.scope(right);
        byte[] bytes = pdf("unreferenced twice");
        assertThat(uploaded(left, bytes, "application/pdf").statusCode()).isEqualTo(201);
        assertThat(uploaded(right, bytes, "application/pdf").statusCode()).isEqualTo(201);
        ExpandCalls.document(left, "naming");
        ExpandCalls.section(left, "naming", "intro", "See ![it](/attachments/" + left + "/file/" + sha256(bytes)
            + ").");

        Response named = unreferenced(left, Map.of());
        Response unnamed = unreferenced(right, Map.of());

        assertThat(paths(named)).as("named in its own scope").isEmpty();
        assertThat(paths(unnamed)).as("the reference of the other scope does not count here")
            .containsExactly("/attachments/" + right + "/file/" + sha256(bytes));
        assertThat(unnamed.asString()).doesNotContain(left);
    }
}
