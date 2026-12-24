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
import ai.kumbuka.documents.UnreachableStoreResource;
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

import static ai.kumbuka.documents.contract.ExportCalls.bucket;
import static ai.kumbuka.documents.contract.ExportCalls.ended;
import static ai.kumbuka.documents.contract.ExportCalls.started;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * A store the service cannot reach (REA-0001 S13): the start of an export is
 * answered as every start is, and its run fails, the job {@code failed} with
 * the fixed error {@code UNEXPECTED_FAILURE} and nothing of the exception, the
 * store or its identity in its answer, and no key laid down in the bucket of
 * the scope -- which the test reads in the store the service cannot reach, so
 * that the empty bucket follows from the store being out of reach and says
 * nothing about the deletion of what a run laid down before it failed, which
 * {@code ExportRunnerModuleTest} observes. The scope then takes the next
 * start, which fails alike.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@WithTestResource(UnreachableStoreResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
@OidcSecurity(claims = @Claim(key = "azp", value = WithoutRealm.CONSOLE))
class ExportStoreDownIT {

    @Test
    void a_run_that_cannot_reach_the_store_fails_with_the_fixed_error_and_lays_no_key_down() {
        String scope = "export-store-down";
        String scopeId = DatabaseResource.scope(scope);
        ExportCalls.seedDocument(DatabaseResource.TENANT, scopeId, ExportCalls.live("down"));
        Response upload = AttachmentCalls.uploaded(scope, AttachmentCalls.pdf("store down"), "application/pdf");
        assertThat(upload.statusCode()).as("the service does not reach the store: " + upload.asString())
            .isEqualTo(500);

        String job = started(scope, "{}");
        Response failed = ended(scope, job);

        assertThat(failed.jsonPath().getString("state")).as(failed.asString()).isEqualTo("failed");
        assertThat(failed.jsonPath().getString("error")).isEqualTo("UNEXPECTED_FAILURE");
        assertThat(failed.jsonPath().getMap("$")).doesNotContainKey("archive_digest");
        assertThat(failed.asString()).doesNotContain(WithoutStore.NOWHERE, "127.0.0.1", "scope-", "Exception");
        assertThat(ObjectStoreResource.keys(bucket(scopeId))).as("no key in the bucket of the scope").isEmpty();

        String next = started(scope, "{}");
        assertThat(ended(scope, next).jsonPath().getString("error")).as("the scope takes the next start")
            .isEqualTo("UNEXPECTED_FAILURE");
    }
}
