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
import ai.kumbuka.documents.repository.AttachmentRepository;
import ai.kumbuka.documents.repository.StoreSettings;
import ai.kumbuka.documents.repository.UnreadableAttachmentRepository;
import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusMock;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The fetch of an object of an archive whose store answers the opening and
 * fails the first read of its bytes (REA-0001 S13), against the running
 * service and PostgreSQL under the runtime role, the store installed in place
 * of the bean for each test alone: no byte has been written, so the answer is
 * the refusal {@code UNEXPECTED_FAILURE} in its envelope with its reference,
 * without a header of the object, and the bytes of the store are dropped and
 * closed. A {@code HEAD} on the path of the fetch never reaches the store: it
 * is refused with {@code Allow: GET} and opens no object, while a
 * {@code GET} on the same path opens one.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@WithTestResource(ObjectStoreResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
@OidcSecurity(claims = @Claim(key = "azp", value = WithoutRealm.CONSOLE))
class ExportFetchUnreadableIT {

    private static final String DIGEST = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";

    @Inject
    StoreSettings settings;

    @Test
    void a_first_read_that_fails_is_unexpected_failure_in_its_envelope_and_the_bytes_are_released() {
        String scope = "archive-unreadable";
        String scopeId = DatabaseResource.scope(scope);
        String done = "0b1c2d3e-4f50-4617-8899-aabbccdd6001";
        ExportCalls.seedEnded(DatabaseResource.TENANT, scopeId, done, "done", "2026-12-20T10:00:00Z", DIGEST);
        UnreadableAttachmentRepository unreadable = new UnreadableAttachmentRepository(settings);
        try {
            QuarkusMock.installMockForType(unreadable, AttachmentRepository.class);

            Response failed = ExportCalls.fetch(scope, done, "part-1.zip");

            AttachmentCalls.refused(failed, "UNEXPECTED_FAILURE", 500, "export_fetch");
            assertThat(failed.jsonPath().getString("data.reference")).isNotBlank();
            assertThat(failed.header("Content-Disposition")).as("no header of the object").isNull();
            assertThat(failed.header("Content-Type")).startsWith("application/json");
            assertThat(failed.asString()).doesNotContain("probe:", "Exception", "scope-");
            assertThat(unreadable.opened()).isEqualTo(1);
            assertThat(unreadable.aborts()).as("the connection to the store dropped").isEqualTo(1);
            assertThat(unreadable.closes()).as("the bytes closed").isPositive();
        } finally {
            unreadable.release();
        }
    }

    @Test
    void a_head_on_the_path_of_a_fetch_is_refused_and_never_opens_an_object() {
        String scope = "archive-head";
        String scopeId = DatabaseResource.scope(scope);
        String done = "0b1c2d3e-4f50-4617-8899-aabbccdd6002";
        ExportCalls.seedEnded(DatabaseResource.TENANT, scopeId, done, "done", "2026-12-20T10:00:00Z", DIGEST);
        UnreadableAttachmentRepository counting = new UnreadableAttachmentRepository(settings);
        try {
            QuarkusMock.installMockForType(counting, AttachmentRepository.class);

            for (String file : new String[] {"manifest.json", "part-1.zip"}) {
                Response head = given().head(ExportCalls.filePath(scope, done, file));
                assertThat(head.statusCode()).as(file).isEqualTo(405);
                assertThat(head.header("Allow")).isEqualTo("GET");
            }
            assertThat(counting.opened()).as("no GetObject for a HEAD").isZero();

            ExportCalls.fetch(scope, done, "manifest.json");
            assertThat(counting.opened()).as("a GET on the same path opens the object").isEqualTo(1);
        } finally {
            counting.release();
        }
    }
}
