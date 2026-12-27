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

import static ai.kumbuka.documents.contract.AttachmentCalls.refused;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * A store the service cannot reach (REA-0001 S13): the fetch of an object of
 * the archive of a done job fails before its first byte with the answer of a
 * failure nobody foresaw, its reference and nothing of the store or its
 * identity, and so does the deletion of a job, whose row then stays as it
 * stood, so that a later deletion can go on; the listing, which reaches no
 * store, answers as ever.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutStore.class)
@TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
@OidcSecurity(claims = @Claim(key = "azp", value = WithoutRealm.CONSOLE))
class ExportArchiveStoreDownIT {

    private static final String SECRET_PLACEHOLDER = "change-me-documents-store";
    private static final String DIGEST = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";

    @Test
    void the_fetch_and_the_deletion_fail_as_unexpected_and_the_row_stays() {
        String scope = "archive-store-down";
        String scopeId = DatabaseResource.scope(scope);
        String done = "0b1c2d3e-4f50-4617-8899-aabbccdd4001";
        ExportCalls.seedEnded(DatabaseResource.TENANT, scopeId, done, "done", "2026-12-20T10:00:00Z", DIGEST);
        String row = ExportCalls.row(done);

        Response fetched = ExportCalls.fetch(scope, done, "manifest.json");
        Response deleted = ExportCalls.delete(scope, done);

        refused(fetched, "UNEXPECTED_FAILURE", 500, "export_fetch");
        refused(deleted, "UNEXPECTED_FAILURE", 500, "export_delete");
        for (Response failed : List.of(fetched, deleted)) {
            assertThat(failed.jsonPath().getString("data.reference")).as(failed.asString()).isNotBlank();
            assertThat(failed.asString()).doesNotContain(SECRET_PLACEHOLDER, WithoutStore.NOWHERE, "127.0.0.1",
                "scope-", "Exception");
            assertThat(failed.header("Content-Disposition")).isNull();
        }
        assertThat(ExportCalls.rows(done)).as("the row never goes before its objects").isEqualTo(1);
        assertThat(ExportCalls.row(done)).isEqualTo(row);

        Response listed = ExportCalls.list(scope, Map.of());
        assertThat(listed.statusCode()).as(listed.asString()).isEqualTo(200);
        assertThat(listed.jsonPath().getList("objects.job")).containsExactly(done);
    }
}
