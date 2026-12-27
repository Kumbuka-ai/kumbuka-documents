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
import ai.kumbuka.documents.repository.BreakingAttachmentRepository;
import ai.kumbuka.documents.repository.StoreSettings;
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

import java.nio.charset.StandardCharsets;
import java.util.List;

import static ai.kumbuka.documents.contract.ExportCalls.bucket;
import static ai.kumbuka.documents.contract.ExportCalls.delete;
import static ai.kumbuka.documents.contract.ExportCalls.ended;
import static ai.kumbuka.documents.contract.ExportCalls.jobKeys;
import static ai.kumbuka.documents.contract.ExportCalls.key;
import static ai.kumbuka.documents.contract.ExportCalls.rows;
import static ai.kumbuka.documents.contract.ExportCalls.started;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * A store that breaks off in the middle of the deletion of an archive
 * (REA-0001 S13), against the running service, PostgreSQL under the runtime
 * role and SeaweedFS: the second of the four objects of a done job -- its
 * manifest, its part and two objects a run left beside them -- fails to be
 * deleted, as a store that goes away would fail it. The deletion answers
 * {@code UNEXPECTED_FAILURE}, the row of the job stays as it stood, with the
 * objects not yet deleted; a second deletion, with the store whole again,
 * deletes what is left and then the row. The failing request is brought about
 * by a store installed in place of the bean for this test alone, which fails
 * its second bounded deletion and sends every other request to SeaweedFS.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@WithTestResource(ObjectStoreResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
@OidcSecurity(claims = @Claim(key = "azp", value = WithoutRealm.CONSOLE))
class ExportDeleteInterruptedIT {

    @Inject
    StoreSettings settings;

    @Test
    void a_deletion_the_store_breaks_off_keeps_the_row_and_a_second_one_deletes_what_is_left_and_the_row() {
        String scope = "archive-delete-interrupted";
        String scopeId = DatabaseResource.scope(scope);
        ExportCalls.seedDocument(DatabaseResource.TENANT, scopeId, ExportCalls.live("interrupted"));
        String job = started(scope, "{}");
        assertThat(ended(scope, job).jsonPath().getString("state")).isEqualTo("done");
        for (String left : List.of("left-1", "left-2")) {
            ObjectStoreResource.lay(bucket(scopeId), key(job, left), left.getBytes(StandardCharsets.UTF_8),
                "application/octet-stream");
        }
        assertThat(jobKeys(scopeId, job)).hasSize(4);
        String row = ExportCalls.row(job);
        BreakingAttachmentRepository breaking = new BreakingAttachmentRepository(settings, 2);
        try {
            QuarkusMock.installMockForType(breaking, AttachmentRepository.class);

            Response broken = delete(scope, job);

            AttachmentCalls.refused(broken, "UNEXPECTED_FAILURE", 500, "export_delete");
            assertThat(broken.jsonPath().getString("data.reference")).isNotBlank();
            assertThat(breaking.deletions()).as("no request after the failing one").isEqualTo(2);
            assertThat(rows(job)).as("the row stays while objects of the job stand").isEqualTo(1);
            assertThat(ExportCalls.row(job)).isEqualTo(row);
            assertThat(jobKeys(scopeId, job)).as("the first object went, the other three stand").hasSize(3);

            Response finished = delete(scope, job);

            assertThat(finished.statusCode()).as(finished.asString()).isEqualTo(200);
            assertThat(finished.jsonPath().getString("job")).isEqualTo(job);
            assertThat(jobKeys(scopeId, job)).isEmpty();
            assertThat(rows(job)).isZero();
        } finally {
            breaking.release();
        }
    }
}
