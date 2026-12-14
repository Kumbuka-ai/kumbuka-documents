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
import ai.kumbuka.documents.surface.RefusalCode;
import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import io.quarkus.test.security.TestSecurity;
import io.restassured.response.Response;
import org.junit.jupiter.api.Test;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The marked test of C8.8: every code of the catalogue that a call of the
 * service can raise is raised on the wire, each with the marked value
 * {@link #MARK} in what the call sends, and no answer gives the value back
 * (DEC-0043 R18). Against the running service and PostgreSQL under the real
 * roles (C22.3); the caller is carried by {@code @TestSecurity}.
 *
 * <p>The service carries no call on an object yet, so only the codes of its
 * reserved paths and of the routes it does not carry are raised here; the
 * codes of the calls on an object are declared in the guard profile as raised
 * by no call, and come into this test with the first object.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
class RefusalMarkIT {

    static final String MARK = "marked7f3a";

    @Test
    @TestSecurity(user = "mark-caller")
    void no_refusal_gives_the_marked_value_back() {
        refused(RefusalCode.ADDRESS_MALFORMED, given().get("/api/declaration/" + MARK));
        refused(RefusalCode.VERB_NOT_CARRIED, given().contentType("application/json").body(MARK)
            .put("/api/declaration"));
        refused(RefusalCode.NOT_FOUND, given().header("Kumbuka-Request-Id", MARK).get("/api/" + MARK + "/x/1"));
    }

    /** That {@code answer} is the refusal {@code code} and gives the marked value back nowhere. */
    private static void refused(RefusalCode code, Response answer) {
        String body = answer.asString();
        assertThat(answer.statusCode()).as(body).isEqualTo(code.status());
        assertThat(answer.jsonPath().getString("reason")).as(body).isEqualTo(code.name());
        assertThat(body).as("the answer to %s", code).doesNotContain(MARK);
        assertThat(answer.headers().toString()).as("the headers of the answer to %s", code).doesNotContain(MARK);
    }
}
