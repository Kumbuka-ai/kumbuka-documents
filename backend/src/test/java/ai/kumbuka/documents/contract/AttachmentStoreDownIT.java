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
import ai.kumbuka.documents.WithoutStore;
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

import static ai.kumbuka.documents.contract.AttachmentCalls.REDIRECT;
import static ai.kumbuka.documents.contract.AttachmentCalls.png;
import static ai.kumbuka.documents.contract.AttachmentCalls.refused;
import static ai.kumbuka.documents.contract.AttachmentCalls.uploaded;
import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * A store that cannot be reached (REA-0001 S11): the store is no part of the
 * readiness of the service, so {@code /q/health/ready} stays ready, and the
 * calls on the store alone fail, with the answer of a failure nobody foresaw,
 * its reference and nothing of the object, the store or its identity, and
 * the upload leaves no spool file behind. The query of the unreferenced
 * objects and the erasure, called from the console, fail alike once they
 * reach the store, so an erasure erases nothing, and the reference index
 * keeps its rows.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutStore.class)
class AttachmentStoreDownIT {

    private static final String SECRET_PLACEHOLDER = "change-me-documents-store";

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    void the_calls_on_the_store_fail_as_unexpected_and_tell_nothing_of_the_store() {
        Response upload = AttachmentCalls.leavingNoSpoolFile(() -> uploaded(DatabaseResource.VISIBLE,
            png("store down"), "image/png", "down.png"));
        Response delivery = given().get("/attachments/" + DatabaseResource.VISIBLE + "/image/" + "0".repeat(64));

        refused(upload, "UNEXPECTED_FAILURE", 500, "upload");
        refused(delivery, "UNEXPECTED_FAILURE", 500, "deliver");
        for (Response failed : new Response[] {upload, delivery}) {
            assertThat(failed.jsonPath().getString("data.reference")).as(failed.asString()).isNotBlank();
            assertThat(failed.asString()).doesNotContain(SECRET_PLACEHOLDER, WithoutStore.NOWHERE, "127.0.0.1",
                "down.png", "scope-");
            assertThat(failed.header(REDIRECT)).isNull();
        }
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    @OidcSecurity(claims = @Claim(key = "azp", value = WithoutRealm.CONSOLE))
    void the_query_and_the_erasure_fail_as_unexpected_once_they_reach_the_store() {
        String references = "SELECT count(*) FROM documents.attachment_reference";
        long before = DatabaseResource.asRuntime(DatabaseResource.TENANT, DatabaseResource.WRITER, references);

        Response listed = AttachmentCalls.unreferenced(DatabaseResource.VISIBLE, Map.of());
        Response erased = AttachmentCalls.erased(DatabaseResource.VISIBLE, "file", "0".repeat(64));

        refused(listed, "UNEXPECTED_FAILURE", 500, "unreferenced");
        refused(erased, "UNEXPECTED_FAILURE", 500, "erase");
        for (Response failed : List.of(listed, erased)) {
            assertThat(failed.jsonPath().getString("data.reference")).as(failed.asString()).isNotBlank();
            assertThat(failed.asString()).doesNotContain(SECRET_PLACEHOLDER, WithoutStore.NOWHERE, "127.0.0.1",
                "scope-");
        }
        assertThat(DatabaseResource.asRuntime(DatabaseResource.TENANT, DatabaseResource.WRITER, references))
            .isEqualTo(before);
    }

    @Test
    void the_service_stays_ready_without_its_store() {
        Response ready = given().get("/q/health/ready");

        assertThat(ready.statusCode()).as(ready.asString()).isEqualTo(200);
        assertThat(ready.jsonPath().getString("status")).isEqualTo("UP");
    }
}
