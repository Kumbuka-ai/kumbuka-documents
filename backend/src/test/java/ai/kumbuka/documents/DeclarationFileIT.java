/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents;

import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import io.quarkus.test.security.TestSecurity;
import io.restassured.response.Response;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Writes what the running application serves as its declaration and its tool
 * list into {@code target/declaration.json} and {@code target/tools.json}, the
 * files the probes of the declaration read after the integration tests
 * (kumbuka-guards, the execution {@code kumbuka-guards-declaration}).
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = "declaration-reader")
class DeclarationFileIT {

    @Test
    void the_declaration_and_the_tool_list_are_written_as_served() throws IOException {
        Response declaration = given().get("/api/declaration");
        assertThat(declaration.statusCode()).as(declaration.asString()).isEqualTo(200);
        String version = declaration.jsonPath().getString("version");
        assertThat(declaration.header("ETag")).as("the entity tag is the version (C5.1)")
            .isEqualTo("\"" + version + "\"");

        Response tools = given().contentType("application/json")
            .body("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}").post("/mcp");
        assertThat(tools.statusCode()).as(tools.asString()).isEqualTo(200);
        assertThat(tools.jsonPath().getList("result.tools.name")).as("one tool per call of the declaration")
            .isEqualTo(declaration.jsonPath().getList("calls.identity"));

        Path target = Path.of("target");
        Files.createDirectories(target);
        Files.write(target.resolve("declaration.json"), declaration.asByteArray());
        Files.write(target.resolve("tools.json"), tools.asByteArray());
    }
}
