/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.contract;

import ai.kumbuka.documents.DatabaseResource;
import ai.kumbuka.documents.contract.OutlineCalls.Surface;
import io.restassured.path.json.JsonPath;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The calls the contract tests of the values of declared fields make, on REST
 * and on MCP: a create, an edit, a write of a section and a raise with
 * {@code values} sent as the JSON text the test writes, so that a number
 * travels with the literal the test chose and never through a writer that
 * reformats it; a read of a document or a section with {@code include=meta};
 * the folder of a scope declared with a schema version; and the rows of the
 * store as the migrator counts them. Every helper that
 * needs a call to succeed fails loudly where it is refused; it holds no test.
 */
final class ValueCalls {

    /** The fields of every create of these tests. */
    static final String FIELDS = "{\"title\":\"Title\",\"purpose\":\"Purpose\",\"language\":\"en\"}";

    private ValueCalls() {
    }

    /** A create of {@code slug} in {@code folder} of {@code scope} with {@code values}, a JSON text, or none. */
    static MoveCalls.Answer create(Surface surface, String scope, String folder, String slug, String values) {
        return create(surface, scope, folder, slug, values, null);
    }

    /** A create as {@link #create(Surface, String, String, String, String)} makes it, with {@code key} where given. */
    static MoveCalls.Answer create(Surface surface, String scope, String folder, String slug, String values,
                                   String key) {
        String valued = values == null ? "" : ",\"values\":" + values;
        if (surface == Surface.REST) {
            RequestSpecification call = given().contentType("application/json").redirects().follow(false);
            if (key != null) {
                call = call.header("Idempotency-Key", key);
            }
            return MoveCalls.rest(call.body("{\"slug\":\"" + slug + "\",\"fields\":" + FIELDS + valued + "}")
                .post("/api/" + scope + "/" + folder));
        }
        return mcp("documents_create", "{\"scope\":\"" + scope + "\",\"folder\":\"" + folder + "\",\"slug\":\""
            + slug + "\",\"fields\":" + FIELDS + valued + (key == null ? "" : ",\"idempotency_key\":\"" + key + "\"")
            + "}");
    }

    /** A create that must succeed; answers its answer. */
    static MoveCalls.Answer created(Surface surface, String scope, String folder, String slug, String values) {
        MoveCalls.Answer answer = create(surface, scope, folder, slug, values);
        assertThat(answer.refused()).as("the document is laid down: " + answer.raw()).isFalse();
        return answer;
    }

    /**
     * An edit of {@code slug} in {@code folder} of {@code scope} under
     * {@code token}, with {@code fields} and {@code values}, each a JSON text
     * or none.
     */
    static MoveCalls.Answer edit(Surface surface, String scope, String folder, String slug, String token,
                                 String fields, String values) {
        StringBuilder members = new StringBuilder();
        if (fields != null) {
            members.append("\"fields\":").append(fields);
        }
        if (values != null) {
            members.append(members.isEmpty() ? "" : ",").append("\"values\":").append(values);
        }
        if (surface == Surface.REST) {
            return MoveCalls.rest(given().contentType("application/json").redirects().follow(false)
                .header("If-Match", "\"" + token + "\"").body("{" + members + "}")
                .patch("/api/" + scope + "/" + folder + "/" + slug));
        }
        return mcp("documents_edit", "{\"address\":\"" + address(scope, folder, slug) + "\",\"conflict_token\":\""
            + token + "\"" + (members.isEmpty() ? "" : "," + members) + "}");
    }

    /**
     * A write of the section {@code section} of {@code slug} in {@code folder}
     * of {@code scope}, under {@code token} where given, with {@code fields}
     * and {@code values}, each a JSON text or none, and {@code key} where
     * given.
     */
    static MoveCalls.Answer write(Surface surface, String scope, String folder, String slug, String section,
                                  String token, String fields, String values, String key) {
        StringBuilder members = new StringBuilder();
        if (fields != null) {
            members.append("\"fields\":").append(fields);
        }
        if (values != null) {
            members.append(members.isEmpty() ? "" : ",").append("\"values\":").append(values);
        }
        if (surface == Surface.REST) {
            RequestSpecification call = given().contentType("application/json").redirects().follow(false);
            if (token != null) {
                call = call.header("If-Match", "\"" + token + "\"");
            }
            if (key != null) {
                call = call.header("Idempotency-Key", key);
            }
            return MoveCalls.rest(call.body("{" + members + "}").put("/api/" + scope + "/" + folder + "/" + slug
                + "/" + section));
        }
        return mcp("documents_write", "{\"address\":\"" + address(scope, folder, slug) + "/" + section + "\""
            + (token == null ? "" : ",\"conflict_token\":\"" + token + "\"")
            + (key == null ? "" : ",\"idempotency_key\":\"" + key + "\"")
            + (members.isEmpty() ? "" : "," + members) + "}");
    }

    /** A write of a section that must succeed; answers its answer. */
    static MoveCalls.Answer written(Surface surface, String scope, String folder, String slug, String section,
                                    String token, String fields, String values) {
        MoveCalls.Answer answer = write(surface, scope, folder, slug, section, token, fields, values, null);
        assertThat(answer.refused()).as("the section is written: " + answer.raw()).isFalse();
        return answer;
    }

    /**
     * A raise of {@code slug} in {@code folder} of {@code scope} under
     * {@code token} where given, with {@code values}, a JSON text or none, and
     * {@code key} where given.
     */
    static MoveCalls.Answer raise(Surface surface, String scope, String folder, String slug, String token,
                                  String values, String key) {
        if (surface == Surface.REST) {
            RequestSpecification call = given().contentType("application/json").redirects().follow(false);
            if (token != null) {
                call = call.header("If-Match", "\"" + token + "\"");
            }
            if (key != null) {
                call = call.header("Idempotency-Key", key);
            }
            return MoveCalls.rest(call.body(values == null ? "" : "{\"values\":" + values + "}")
                .post("/api/" + scope + "/" + folder + "/" + slug + ":raise"));
        }
        return mcp("documents_raise", "{\"address\":\"" + address(scope, folder, slug) + "\""
            + (token == null ? "" : ",\"conflict_token\":\"" + token + "\"")
            + (key == null ? "" : ",\"idempotency_key\":\"" + key + "\"")
            + (values == null ? "" : ",\"values\":" + values) + "}");
    }

    /** A read of the section {@code section} of {@code slug} in {@code folder} of {@code scope}, with meta. */
    static MoveCalls.Answer readSection(Surface surface, String scope, String folder, String slug, String section) {
        if (surface == Surface.REST) {
            return MoveCalls.rest(given().redirects().follow(false).queryParam("include", "meta")
                .get("/api/" + scope + "/" + folder + "/" + slug + "/" + section));
        }
        return mcp("documents_read", "{\"address\":\"" + address(scope, folder, slug) + "/" + section
            + "\",\"include\":\"meta\"}");
    }

    /**
     * How many rows of {@code table} hang on the sections of the document
     * {@code slug} of {@code folder}, or on its section {@code section} where
     * given, past every policy.
     */
    static long sectionRows(String scopeId, String folder, String slug, String section, String table) {
        String sections = "(SELECT s.id FROM documents.section s JOIN documents.document d ON d.id = s.document_id "
            + "WHERE d.scope_id = '" + scopeId + "' AND d.folder = '" + folder + "' AND d.slug = '" + slug + "'"
            + (section == null ? "" : " AND s.slug = '" + section + "'") + ")";
        String where = "field_value".equals(table) ? "section_id IN " + sections
            : "field_value_id IN (SELECT id FROM documents.field_value WHERE section_id IN " + sections + ")";
        return DatabaseResource.countPastPolicies("SELECT count(*) FROM documents." + table + " WHERE " + where);
    }

    /** A read of {@code slug} in {@code folder} of {@code scope} with {@code include=meta}. */
    static MoveCalls.Answer read(Surface surface, String scope, String folder, String slug) {
        if (surface == Surface.REST) {
            return MoveCalls.rest(given().redirects().follow(false).queryParam("include", "meta")
                .get("/api/" + scope + "/" + folder + "/" + slug));
        }
        return mcp("documents_read", "{\"address\":\"" + address(scope, folder, slug) + "\",\"include\":\"meta\"}");
    }

    /** The complete address of a document. */
    static String address(String scope, String folder, String slug) {
        return "documents://" + scope + "/" + folder + "/" + slug;
    }

    /** The conflict token of an answer about an object. */
    static String token(MoveCalls.Answer answer) {
        String token = answer.body().getString("conflict_token");
        assertThat(token).as("the answer carries a conflict token: " + answer.raw()).isNotBlank();
        return token;
    }

    /** That {@code answer} is the refusal {@code reason} naming exactly {@code offenders}, on REST {@code status}. */
    static void refused(Surface surface, MoveCalls.Answer answer, String reason, int status, List<String> offenders) {
        MoveCalls.refused(surface, answer, reason, status);
        assertThat(answer.body().getList("data.offenders")).as(answer.raw()).isEqualTo(offenders);
    }

    /**
     * That {@code answer} is the refusal {@code ARGUMENT_UNKNOWN} of a member
     * of {@code values}, on REST with 400: it names under {@code accepts} the
     * paths the schema version declares, {@code accepts} in any order, and
     * names no offender and nowhere the name {@code sent} that arrived
     * (DEC-0043 R19).
     */
    static void unknown(Surface surface, MoveCalls.Answer answer, List<String> accepts, String sent) {
        MoveCalls.refused(surface, answer, "ARGUMENT_UNKNOWN", 400);
        assertThat(answer.body().<String>getList("data.accepts")).as(answer.raw())
            .containsExactlyInAnyOrderElementsOf(accepts);
        assertThat(answer.body().getList("data.offenders")).as(answer.raw()).isNull();
        assertThat(answer.raw()).as("the undeclared name is repeated nowhere").doesNotContain(sent);
    }

    /**
     * Declares the folder {@code folder} in {@code scope} where it is not yet
     * and gives it a schema version of {@code fields}, a JSON object as the
     * declaration takes it; answers the number of its version in force.
     */
    static long declared(String scope, String folder, String fields) {
        if (FolderCalls.read(scope, folder).statusCode() == 404) {
            FolderCalls.declared(scope, folder);
        }
        return FolderCalls.declaredWith(scope, folder, fields).jsonPath().getLong("schema_version");
    }

    /** How many rows of {@code table} hang on the document {@code slug} of {@code folder}, past every policy. */
    static long rows(String scopeId, String folder, String slug, String table) {
        String document = "(SELECT id FROM documents.document WHERE scope_id = '" + scopeId + "' AND folder = '"
            + folder + "' AND slug = '" + slug + "')";
        String where = "field_value".equals(table) ? "document_id IN " + document
            : "field_value_id IN (SELECT id FROM documents.field_value WHERE document_id IN " + document + ")";
        return DatabaseResource.countPastPolicies("SELECT count(*) FROM documents." + table + " WHERE " + where);
    }

    /** The answer of the tool {@code tool} with {@code arguments}, a JSON object as text. */
    static MoveCalls.Answer mcp(String tool, String arguments) {
        Response answer = given().contentType("application/json").body("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":"
            + "\"tools/call\",\"params\":{\"name\":\"" + tool + "\",\"arguments\":" + arguments + "}}").post("/mcp");
        assertThat(answer.statusCode()).as(answer.asString()).isEqualTo(200);
        JsonPath result = answer.jsonPath();
        Map<String, Object> structured = result.getMap("result.structuredContent");
        assertThat(structured).as("the structured content of the tool result: " + answer.asString()).isNotNull();
        return new MoveCalls.Answer(200, result.getBoolean("result.isError"),
            new JsonPath(SectionCalls.text(structured)), Optional.empty(), answer.asString());
    }
}
