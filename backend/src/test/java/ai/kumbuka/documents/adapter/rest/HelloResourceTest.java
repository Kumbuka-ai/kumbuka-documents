/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.adapter.rest;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;

import io.quarkus.test.junit.QuarkusTest;
import org.junit.jupiter.api.Test;

/**
 * The scaffold's surface and its health route, over HTTP against the started
 * application.
 */
@QuarkusTest
class HelloResourceTest {

    @Test
    void helloAnswersTheFixedBody() {
        given()
                .when().get("/api/hello")
                .then()
                .statusCode(200)
                .contentType("application/json")
                .body("service", equalTo("documents"))
                .body("edition", equalTo("community"));
    }

    @Test
    void healthReportsUp() {
        given()
                .when().get("/q/health")
                .then()
                .statusCode(200)
                .body("status", equalTo("UP"));
    }
}
