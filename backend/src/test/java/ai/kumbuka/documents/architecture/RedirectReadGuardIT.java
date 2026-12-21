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

import static ai.kumbuka.documents.DatabaseResource.LOCKED_ID;
import static ai.kumbuka.documents.DatabaseResource.TENANT;
import static ai.kumbuka.documents.DatabaseResource.VISIBLE;
import static ai.kumbuka.documents.DatabaseResource.VISIBLE_ID;
import static ai.kumbuka.documents.DatabaseResource.WRITER;
import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The guards of the redirect (REA-0001 S4, A1; the concept of sections,
 * declarations and edges, section 13): the read of a former address reads the
 * redirects of the scope it addresses and of no other, so that a redirect of
 * another scope of the same tenant, which the writer sees and which no policy
 * hides on a read, is never followed; and a free address a redirect holds is
 * never laid down. Each guard is observed red on every build: the redirect is
 * moved into the scope read, or taken away, for the one call, the same call
 * then answers what the guard keeps out, and the redirect is put back.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
class RedirectReadGuardIT {

    private static final String FOLDER = "/api/" + VISIBLE + "/default/";

    @Test
    void a_redirect_of_another_scope_of_the_tenant_is_never_read() {
        String former = "default/guard-moved-scope";
        DatabaseResource.execute(redirect(LOCKED_ID, former, "default/guard-there"));
        assertThat(read("guard-moved-scope").statusCode()).isEqualTo(404);

        DatabaseResource.execute(rescope(former, LOCKED_ID, VISIBLE_ID));
        try {
            Response followed = read("guard-moved-scope");
            assertThat(followed.statusCode()).as("RED STATE: the same redirect in the scope read is followed: "
                + followed.asString()).isEqualTo(308);
        } finally {
            DatabaseResource.execute(rescope(former, VISIBLE_ID, LOCKED_ID));
        }
        assertThat(read("guard-moved-scope").statusCode()).isEqualTo(404);
    }

    @Test
    void a_free_address_a_redirect_holds_is_never_laid_down() {
        Response created = given().contentType("application/json").body("{\"slug\":\"guard-held\",\"fields\":{"
            + "\"title\":\"t\",\"purpose\":\"p\",\"language\":\"en\"}}").post("/api/" + VISIBLE + "/default");
        assertThat(created.statusCode()).as(created.asString()).isEqualTo(201);
        String former = "default/guard-held/gone";
        DatabaseResource.execute(redirect(VISIBLE_ID, former, "default/guard-held/kept"));
        Response refused = write("guard-held/gone");
        assertThat(refused.statusCode()).as(refused.asString()).isEqualTo(409);
        assertThat(refused.jsonPath().getString("reason")).isEqualTo("ADDRESS_MOVED");

        DatabaseResource.execute(rescope(former, VISIBLE_ID, LOCKED_ID));
        try {
            Response laid = write("guard-held/gone");
            assertThat(laid.statusCode()).as("RED STATE: the redirect taken out of the scope, the same write lays "
                + "the section down: " + laid.asString()).isEqualTo(201);
        } finally {
            DatabaseResource.execute(rescope(former, LOCKED_ID, VISIBLE_ID));
        }
    }

    private static Response read(String document) {
        return given().redirects().follow(false).queryParam("include", "meta").get(FOLDER + document);
    }

    private static Response write(String section) {
        return given().contentType("application/json").body("{\"fields\":{\"title\":\"t\",\"body\":\"b\"}}")
            .put(FOLDER + section);
    }

    private static String redirect(String scopeId, String former, String current) {
        return "INSERT INTO documents.redirect (id, tenant_id, scope_id, former_address, current_address, created_at, "
            + "updated_at) VALUES (gen_random_uuid(), '" + TENANT + "', '" + scopeId + "', '" + former + "', '"
            + current + "', now(), now())";
    }

    private static String rescope(String former, String from, String to) {
        return "UPDATE documents.redirect SET scope_id = '" + to + "' WHERE former_address = '" + former
            + "' AND scope_id = '" + from + "'";
    }
}
