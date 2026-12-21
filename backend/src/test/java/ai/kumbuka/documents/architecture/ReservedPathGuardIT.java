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
import ai.kumbuka.documents.domain.CallFacts;
import ai.kumbuka.documents.platform.CallFactsSource;
import ai.kumbuka.documents.platform.CallerPermissions;
import ai.kumbuka.documents.platform.CommunityCallFacts;
import io.quarkus.security.runtime.QuarkusSecurityIdentity;
import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusMock;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.ClaimType;
import io.quarkus.test.security.oidc.OidcSecurity;
import io.restassured.response.Response;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static ai.kumbuka.documents.DatabaseResource.TENANT;
import static ai.kumbuka.documents.DatabaseResource.VISIBLE;
import static ai.kumbuka.documents.DatabaseResource.WRITER;
import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The guard of the reserved path (REA-0001 S9; ADR-0050 C21; ADR-0053 C5, C6),
 * observed red on every build: a restore by the owner, from the console, with
 * a token that carries {@code act} is refused with {@code ACTOR_DELEGATED} and
 * restores nothing, the facts of the call read through the community
 * edition's implementation from the claims the bearer path hands on. Then the
 * source of the facts is replaced, for this test alone, by one that reads the
 * client of the token and not its actor -- the very defect the guard exists
 * for -- and the same call with the same token restores the document.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
class ReservedPathGuardIT {

    private static final String FOLDER = "/api/" + VISIBLE + "/default";

    @Test
    @TestSecurity(user = WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    @OidcSecurity(claims = {@Claim(key = "azp", value = WithoutRealm.CONSOLE),
        @Claim(key = "act", value = "{\"sub\":\"probe-agent\"}", type = ClaimType.JSON_OBJECT)})
    void a_token_with_an_actor_restores_nothing() {
        String token = trashed("guard-reserved");

        Response refused = restore("guard-reserved", token);
        assertThat(refused.statusCode()).as(refused.asString()).isEqualTo(403);
        assertThat(refused.jsonPath().getString("reason")).isEqualTo("ACTOR_DELEGATED");
        assertThat(existence("guard-reserved")).as("the refused restore restored nothing").isEqualTo("trashed");

        QuarkusMock.installMockForType(new BlindToTheActor(), CallFactsSource.class);
        Response through = restore("guard-reserved", token);
        assertThat(through.statusCode())
            .as("RED STATE: a source of the facts that does not read act, and the same restore with the same token "
                + "goes through: " + through.asString())
            .isEqualTo(200);
        assertThat(existence("guard-reserved")).isEqualTo("live");
    }

    /**
     * A source of the facts that names the console and never an actor: the
     * defect the guard exists for, installed for one test in place of the
     * community edition's bean, which it extends, as the mock of a bean must.
     */
    private static final class BlindToTheActor extends CommunityCallFacts {

        BlindToTheActor() {
            super(QuarkusSecurityIdentity.builder().setAnonymous(true).build(), WithoutRealm.CONSOLE);
        }

        @Override
        public Optional<CallFacts> facts() {
            return Optional.of(new CallFacts(false, true));
        }
    }

    /** Lays down a document, moves it into the trash, and answers its token there. */
    private static String trashed(String document) {
        Response created = given().contentType("application/json").body("{\"slug\":\"" + document + "\",\"fields\":"
            + "{\"title\":\"t\",\"purpose\":\"p\",\"language\":\"en\"}}").post(FOLDER);
        assertThat(created.statusCode()).as(created.asString()).isEqualTo(201);
        Response trashed = given().header("If-Match", "\"" + created.jsonPath().getString("conflict_token") + "\"")
            .post(FOLDER + "/" + document + ":trash");
        assertThat(trashed.statusCode()).as(trashed.asString()).isEqualTo(200);
        return trashed.jsonPath().getString("conflict_token");
    }

    private static Response restore(String document, String token) {
        return given().header("If-Match", "\"" + token + "\"")
            .post("/api/" + VISIBLE + "/admin/default/" + document + ":restore");
    }

    /** The existence the store holds for {@code document}. */
    private static String existence(String document) {
        String stored = DatabaseResource.textAsRuntime(TENANT, WRITER, "SELECT existence FROM document WHERE slug = '"
            + document + "'");
        assertThat(stored).as("the document " + document + " in the store").isNotEmpty();
        return stored;
    }
}
