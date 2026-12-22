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
import io.restassured.response.Response;
import org.junit.jupiter.api.Test;

import static ai.kumbuka.documents.DatabaseResource.TENANT;
import static ai.kumbuka.documents.DatabaseResource.VISIBLE;
import static ai.kumbuka.documents.DatabaseResource.WRITER;
import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The guards of the vocabulary of tags (ADR-0054 C3, C11 to C13, C20 to C22),
 * each observed red on every build: a token declared only in another scope --
 * one the caller sees, and one of another tenant -- carries no attachment in
 * the scope of the object, and the same attach goes through once the scope of
 * the object declares it; the vocabulary is read through the SELECT grant on
 * {@code platform.tag_access} alone, revoked for one call; a withdrawn token
 * takes no attachment, and the same attach goes through once the platform
 * declares it again. Each refusal leaves {@code tag_attachment} as it was.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
class TagVocabularyGuardIT {

    private static final String FOLDER = "/api/" + VISIBLE + "/default";

    @Test
    void the_vocabulary_of_another_scope_carries_no_tag() {
        created("guard-vocabulary-scope");
        DatabaseResource.declare(DatabaseResource.ARCHIVED_ID, "guard-elsewhere", "declared");
        DatabaseResource.declare(DatabaseResource.OTHER_TENANT, DatabaseResource.OTHER_ID, "guard-elsewhere",
            "declared");
        long before = attached("guard-vocabulary-scope");

        Response refused = attach("guard-vocabulary-scope", "guard-elsewhere");
        assertThat(refused.statusCode()).as("declared in another scope alone: " + refused.asString()).isEqualTo(422);
        assertThat(refused.jsonPath().getString("reason")).isEqualTo("VALUE_UNDECLARED");
        assertThat(attached("guard-vocabulary-scope")).as("the refusal attached nothing").isEqualTo(before);

        DatabaseResource.declare(DatabaseResource.VISIBLE_ID, "guard-elsewhere", "declared");
        Response through = attach("guard-vocabulary-scope", "guard-elsewhere");
        assertThat(through.statusCode()).as("RED STATE: declared in the scope of the object, the same attach goes "
            + "through: " + through.asString()).isEqualTo(200);
        assertThat(attached("guard-vocabulary-scope")).isEqualTo(before + 1);
    }

    @Test
    void the_vocabulary_is_read_through_the_select_grant_on_tag_access_alone() {
        created("guard-vocabulary-grant");
        DatabaseResource.declare(DatabaseResource.VISIBLE_ID, "guard-granted", "declared");

        DatabaseResource.execute("REVOKE SELECT ON platform.tag_access FROM " + DatabaseResource.RUNTIME);
        try {
            Response refused = attach("guard-vocabulary-grant", "guard-granted");
            assertThat(refused.statusCode()).as("RED STATE: without the SELECT grant on platform.tag_access no "
                + "token is admitted: " + refused.asString()).isEqualTo(500);
            assertThat(refused.jsonPath().getString("reason")).isEqualTo("UNEXPECTED_FAILURE");
        } finally {
            DatabaseResource.execute("GRANT SELECT ON platform.tag_access TO " + DatabaseResource.RUNTIME);
        }
        assertThat(attached("guard-vocabulary-grant")).as("the failed attach attached nothing").isZero();
        Response through = attach("guard-vocabulary-grant", "guard-granted");
        assertThat(through.statusCode()).as("the grant back, the same attach goes through: " + through.asString())
            .isEqualTo(200);
        assertThat(attached("guard-vocabulary-grant")).isEqualTo(1);
    }

    @Test
    void a_withdrawn_token_takes_no_attachment() {
        created("guard-vocabulary-withdrawn");
        DatabaseResource.declare(DatabaseResource.VISIBLE_ID, "guard-withdrawn", "withdrawn");

        Response refused = attach("guard-vocabulary-withdrawn", "guard-withdrawn");
        assertThat(refused.statusCode()).as(refused.asString()).isEqualTo(422);
        assertThat(refused.jsonPath().getString("reason")).isEqualTo("VALUE_WITHDRAWN");
        assertThat(attached("guard-vocabulary-withdrawn")).as("the refusal attached nothing").isZero();

        DatabaseResource.declare(DatabaseResource.VISIBLE_ID, "guard-withdrawn", "declared");
        Response through = attach("guard-vocabulary-withdrawn", "guard-withdrawn");
        assertThat(through.statusCode()).as("RED STATE: declared again, the same attach goes through: "
            + through.asString()).isEqualTo(200);
        assertThat(attached("guard-vocabulary-withdrawn")).isEqualTo(1);
    }

    private static void created(String slug) {
        Response created = given().contentType("application/json").body("{\"slug\":\"" + slug + "\",\"fields\":"
            + "{\"title\":\"t\",\"purpose\":\"p\",\"language\":\"en\"}}").post(FOLDER);
        assertThat(created.statusCode()).as(created.asString()).isEqualTo(201);
    }

    private static Response attach(String slug, String token) {
        return given().contentType("application/json").body("{\"tag\":\"" + token + "\"}")
            .post(FOLDER + "/" + slug + ":tag_attach");
    }

    /** The attachments of the document {@code slug} as the runtime role reads them. */
    private static long attached(String slug) {
        return DatabaseResource.asRuntime(TENANT, WRITER, "SELECT count(*) FROM tag_attachment t JOIN document d ON "
            + "d.id = t.document_id WHERE d.slug = '" + slug + "' AND d.scope_id = '" + DatabaseResource.VISIBLE_ID
            + "'");
    }
}
