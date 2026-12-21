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
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import io.restassured.response.Response;
import org.junit.jupiter.api.Test;

import java.util.List;

import static ai.kumbuka.documents.DatabaseResource.TENANT;
import static ai.kumbuka.documents.DatabaseResource.VISIBLE;
import static ai.kumbuka.documents.DatabaseResource.WRITER;
import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The guards of the emptying of the trash (REA-0001 S12), each observed red on
 * every build: the emptying is atomic -- a list with one live document deletes
 * none of them, and once that document lies in the trash the same list deletes
 * all --, and it deletes through the DELETE grant of V5 alone, revoked for one
 * call, under which it deletes nothing.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
@OidcSecurity(claims = @Claim(key = "azp", value = WithoutRealm.CONSOLE))
class EmptyGuardIT {

    private static final String FOLDER = "/api/" + VISIBLE + "/default";
    private static final String OWN = "documents://" + VISIBLE + "/default/";

    @Test
    void an_emptying_with_one_live_document_deletes_none_of_its_list() {
        trash(created("guard-empty-trashed"), "guard-empty-trashed");
        String live = created("guard-empty-live");

        Response refused = empty("guard-empty-trashed", "guard-empty-live");
        assertThat(refused.statusCode()).as(refused.asString()).isEqualTo(409);
        assertThat(refused.jsonPath().getString("reason")).isEqualTo("TRANSITION_REFUSED");
        assertThat(standing("guard-empty-trashed", "guard-empty-live")).as("none of the list is deleted")
            .isEqualTo(2);

        trash(live, "guard-empty-live");
        Response through = empty("guard-empty-trashed", "guard-empty-live");
        assertThat(through.statusCode())
            .as("RED STATE: the live document moved into the trash, the same list deletes all: " + through.asString())
            .isEqualTo(200);
        assertThat(standing("guard-empty-trashed", "guard-empty-live")).isZero();
    }

    @Test
    void the_emptying_deletes_through_the_delete_grant_alone() {
        trash(created("guard-empty-grant"), "guard-empty-grant");

        DatabaseResource.execute("REVOKE DELETE ON documents.document FROM " + DatabaseResource.RUNTIME);
        try {
            Response refused = empty("guard-empty-grant");
            assertThat(refused.statusCode()).as("RED STATE: without the DELETE grant the emptying deletes no "
                + "document: " + refused.asString()).isEqualTo(500);
            assertThat(refused.jsonPath().getString("reason")).isEqualTo("UNEXPECTED_FAILURE");
        } finally {
            DatabaseResource.execute("GRANT DELETE ON documents.document TO " + DatabaseResource.RUNTIME);
        }
        assertThat(standing("guard-empty-grant")).as("the refused emptying deleted nothing").isEqualTo(1);
        Response through = empty("guard-empty-grant");
        assertThat(through.statusCode()).as("the grant back, the same emptying goes through: " + through.asString())
            .isEqualTo(200);
        assertThat(standing("guard-empty-grant")).isZero();
    }

    /** Lays down a document and answers its conflict token. */
    private static String created(String document) {
        Response created = given().contentType("application/json").body("{\"slug\":\"" + document + "\",\"fields\":"
            + "{\"title\":\"t\",\"purpose\":\"p\",\"language\":\"en\"}}").post(FOLDER);
        assertThat(created.statusCode()).as(created.asString()).isEqualTo(201);
        return created.jsonPath().getString("conflict_token");
    }

    private static void trash(String token, String document) {
        Response trashed = given().header("If-Match", "\"" + token + "\"").post(FOLDER + "/" + document + ":trash");
        assertThat(trashed.statusCode()).as(trashed.asString()).isEqualTo(200);
    }

    private static Response empty(String... documents) {
        StringBuilder addresses = new StringBuilder();
        for (String document : documents) {
            addresses.append(addresses.isEmpty() ? "" : ",").append('"').append(OWN).append(document).append('"');
        }
        return given().contentType("application/json").body("{\"addresses\":[" + addresses + "]}")
            .post("/api/" + VISIBLE + "/admin/trash:empty");
    }

    /** How many of {@code documents} stand in the store. */
    private static long standing(String... documents) {
        return DatabaseResource.asRuntime(TENANT, WRITER, "SELECT count(*) FROM document WHERE folder = 'default' "
            + "AND slug IN ('" + String.join("', '", List.of(documents)) + "')");
    }
}
