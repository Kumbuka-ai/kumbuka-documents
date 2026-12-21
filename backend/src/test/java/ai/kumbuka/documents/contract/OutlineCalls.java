/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.contract;

import io.restassured.path.json.JsonPath;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The reads of the outline and the full document the contract tests make, on
 * REST and on MCP alike, in the scope every member sees and its folder
 * default, and the walk over every page of a document. It holds no test.
 */
final class OutlineCalls {

    /** The surface a call goes over. */
    enum Surface { REST, MCP }

    /**
     * One answer of a read, as either surface answers it: the object answer
     * where the call succeeded, the envelope where it was refused.
     *
     * @param status   the HTTP status on REST; 200 for every MCP answer
     * @param refused  whether the call was refused
     * @param body     the object answer or the envelope
     * @param raw      the whole answer, as it came over the wire
     */
    record Answer(int status, boolean refused, JsonPath body, String raw) {

        /** The reason of a refusal. */
        String reason() {
            return body.getString("reason");
        }

        /** The offenders a refusal names. */
        List<String> offenders() {
            return body.getList("data.offenders");
        }
    }

    /** The most pages a walk reads before it fails. */
    static final int MOST_PAGES = 100;

    private OutlineCalls() {
    }

    /** A read of the document {@code document} with {@code include}, after {@code after} where given. */
    static Answer read(Surface surface, String document, String include, Optional<String> after) {
        return readIn(surface, SectionCalls.SCOPE, "default", document, include, after);
    }

    /**
     * A read of the document {@code document} in {@code folder} of {@code scope} with {@code include}, after
     * {@code after} where given.
     */
    static Answer readIn(Surface surface, String scope, String folder, String document, String include,
                         Optional<String> after) {
        return readPath(surface, scope + "/" + folder + "/" + document, Optional.of(include), after);
    }

    /**
     * A read of the section {@code section} of {@code document} with {@code include}, after {@code after} where
     * given.
     */
    static Answer readSection(Surface surface, String document, String section, String include,
                              Optional<String> after) {
        return readPath(surface, SectionCalls.SCOPE + "/default/" + document + "/" + section, Optional.of(include),
            after);
    }

    /** A read of the document {@code document} that sends no {@code include}. */
    static Answer readWithoutInclude(Surface surface, String document) {
        return readPath(surface, SectionCalls.SCOPE + "/default/" + document, Optional.empty(), Optional.empty());
    }

    /** A read of the address {@code documents://<path>}, with {@code include} and {@code after} where given. */
    private static Answer readPath(Surface surface, String path, Optional<String> include,
                                   Optional<String> after) {
        if (surface == Surface.REST) {
            RequestSpecification call = given();
            include.ifPresent(value -> call.queryParam("include", value));
            after.ifPresent(cursor -> call.queryParam("after", cursor));
            Response answer = call.get("/api/" + path);
            return new Answer(answer.statusCode(), answer.statusCode() != 200, answer.jsonPath(), answer.asString());
        }
        Map<String, Object> arguments = new LinkedHashMap<>();
        arguments.put("address", "documents://" + path);
        include.ifPresent(value -> arguments.put("include", value));
        after.ifPresent(cursor -> arguments.put("after", cursor));
        Response answer = SectionCalls.mcp("documents_read", arguments);
        assertThat(answer.statusCode()).as(answer.asString()).isEqualTo(200);
        JsonPath result = answer.jsonPath();
        return new Answer(200, result.getBoolean("result.isError"),
            new JsonPath(SectionCalls.text(result.getMap("result.structuredContent"))), answer.asString());
    }

    /** A page that was answered and not refused. */
    static JsonPath page(Surface surface, String document, String include, Optional<String> after) {
        Answer answer = read(surface, document, include, after);
        assertThat(answer.refused()).as(answer.raw()).isFalse();
        return answer.body();
    }

    /**
     * Every page of the view {@code include} of {@code document}, walked from the first by its cursors. The walk
     * stops at {@value #MOST_PAGES} pages, against a cursor that never ends, and fails loudly where a cursor
     * stands after that page.
     */
    static List<JsonPath> walk(Surface surface, String document, String include) {
        List<JsonPath> pages = new ArrayList<>();
        Optional<String> after = Optional.empty();
        do {
            JsonPath page = page(surface, document, include, after);
            pages.add(page);
            after = Optional.ofNullable(page.getString("fields.next_cursor"));
        } while (after.isPresent() && pages.size() < MOST_PAGES);
        assertThat(after).as("the walk of " + document + " ends within " + MOST_PAGES + " pages").isEmpty();
        return pages;
    }

    /** The size of {@code text} in bytes of UTF-8. */
    static long bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8).length;
    }
}
