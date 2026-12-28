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
import ai.kumbuka.documents.contract.OutlineCalls.Surface;
import ai.kumbuka.documents.platform.CallerPermissions;
import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import io.restassured.path.json.JsonPath;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.jboss.logmanager.ExtLogRecord;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Supplier;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.logging.SimpleFormatter;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The values of the declared fields of a section, written by {@code write} and
 * shown by every answer that shows the section, against the real database
 * under the runtime role (REA-0002 S3; DEC-0060 C3, C4, C5, C7): a section is
 * laid down with values and written in place on both surfaces; each refusal
 * of the type check holds on a section with its code and its path, the value
 * in neither the answer nor a log line; a required field of the document is
 * not asked of a section; {@code null} removes a value; a write that changes
 * nothing moves nothing; the idempotency key holds the values; a section of a
 * document without a schema version takes no field; the read of the section,
 * the answers of tag_attach, tag_detach, derive, curate, protect and unprotect,
 * the section a stale token carries and the rows of an outline show the
 * values, the rows of a page read with as many statements for ten rows as for
 * two; and a removed section and an emptied document leave no row of the
 * values behind, counted past every policy. The numbers, codes and paths are
 * the order's literals.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
@OidcSecurity(claims = @Claim(key = "azp", value = WithoutRealm.CONSOLE))
class SectionValuesIT {

    private static final String FOLDER = "reports";
    private static final String DECLARATION = "{\"status\":{\"type\":\"choice\",\"required\":true,\"choices\":"
        + "[{\"name\":\"open\"},{\"name\":\"done\"}]},\"labels\":{\"type\":\"text\",\"many\":true,\"required\":"
        + "true},\"note\":{\"type\":\"text\"},\"size\":{\"type\":\"number\"},\"score\":{\"type\":\"number\","
        + "\"maintained\":\"machine\"}}";
    private static final String DOCUMENT_VALUES = "{\"status\":\"open\",\"labels\":[\"d\"]}";
    private static final String TITLED = "{\"title\":\"Intro\",\"body\":\"Some text.\"}";

    @Inject
    SessionFactory factory;

    private final List<String> lines = new CopyOnWriteArrayList<>();
    private final Handler catcher = new Handler() {
        private final SimpleFormatter format = new SimpleFormatter();

        @Override
        public void publish(LogRecord line) {
            String message = line instanceof ExtLogRecord formatted ? formatted.getFormattedMessage()
                : format.formatMessage(line);
            lines.add(message + " " + Arrays.toString(line.getParameters()));
        }

        @Override
        public void flush() {
            // every line is held as it comes
        }

        @Override
        public void close() {
            // nothing to release
        }
    };

    @AfterEach
    void release() {
        Logger.getLogger("").removeHandler(catcher);
    }

    private static String ready(String scope) {
        String scopeId = DatabaseResource.scope(scope);
        if (FolderCalls.read(scope, FOLDER).statusCode() == 404) {
            ValueCalls.declared(scope, FOLDER, DECLARATION);
        }
        return scopeId;
    }

    @Test
    void a_section_is_laid_down_with_values_and_written_in_place_on_both_surfaces() {
        String scope = "section-values-write";
        String scopeId = ready(scope);
        for (Surface surface : Surface.values()) {
            String slug = "doc-" + surface.name().toLowerCase();
            MoveCalls.Answer document = ValueCalls.created(surface, scope, FOLDER, slug, DOCUMENT_VALUES);
            MoveCalls.Answer laid = ValueCalls.written(surface, scope, FOLDER, slug, "intro", null, TITLED,
                "{\"note\":\"a note\",\"size\":1.50}");
            MoveCalls.Answer touched = ValueCalls.read(surface, scope, FOLDER, slug);
            assertThat(touched.body().getLong("fields.version")).as("a section laid down moves the time and the "
                + "token of its document, as before, and not its version").isEqualTo(1);
            assertThat(ValueCalls.token(touched)).isNotEqualTo(ValueCalls.token(document));
            if (surface == Surface.REST) {
                assertThat(laid.status()).as(laid.raw()).isEqualTo(201);
            }
            assertThat(laid.body().getString("fields.values.note")).as(laid.raw()).isEqualTo("a note");
            assertThat(laid.raw()).as("the number keeps its scale").contains("\"size\":1.50");
            assertThat(laid.body().getMap("fields.values")).as("no required field is asked of a section")
                .doesNotContainKeys("status", "labels");
            assertThat(laid.body().getLong("fields.version")).isEqualTo(1);
            assertThat(ValueCalls.sectionRows(scopeId, FOLDER, slug, "intro", "field_value")).isEqualTo(2);

            MoveCalls.Answer changed = ValueCalls.written(surface, scope, FOLDER, slug, "intro",
                ValueCalls.token(laid), null, "{\"labels\":[\"a\",\"b\"],\"note\":null}");
            assertThat(changed.body().getLong("fields.version")).as("a changed value moves the version: "
                + changed.raw()).isEqualTo(2);
            assertThat(Instant.parse(ValueCalls.token(changed))).isAfter(Instant.parse(ValueCalls.token(laid)));
            assertThat(changed.body().getString("fields.updated_at")).isEqualTo(ValueCalls.token(changed));
            assertThat(changed.body().getMap("fields.values")).as("null removed the note, size stayed")
                .doesNotContainKey("note").containsKey("size");
            assertThat(changed.body().getList("fields.values.labels")).containsExactly("a", "b");
            assertThat(changed.body().getString("fields.title")).as("the title stays").isEqualTo("Intro");

            MoveCalls.Answer same = ValueCalls.written(surface, scope, FOLDER, slug, "intro",
                ValueCalls.token(changed), null, "{\"labels\":[\"a\",\"b\"]}");
            assertThat(same.body().getLong("fields.version")).as("values that stand move nothing").isEqualTo(2);
            assertThat(ValueCalls.token(same)).isEqualTo(ValueCalls.token(changed));

            MoveCalls.Answer emptied = ValueCalls.written(surface, scope, FOLDER, slug, "intro",
                ValueCalls.token(same), null, "{\"labels\":[]}");
            assertThat(emptied.body().getList("fields.values.labels")).as("a required list takes the empty list on a "
                + "section: " + emptied.raw()).isEmpty();

            MoveCalls.Answer read = ValueCalls.readSection(surface, scope, FOLDER, slug, "intro");
            assertThat(read.body().getMap("fields.values")).as("the read shows what the write answered")
                .isEqualTo(emptied.body().getMap("fields.values"));
            assertThat(ValueCalls.read(surface, scope, FOLDER, slug).body().getString("conflict_token"))
                .as("a write in place leaves the document").isEqualTo(ValueCalls.token(touched));
        }
    }

    @Test
    void every_refusal_of_the_type_check_holds_on_a_section_with_its_path_and_no_value() {
        String scope = "section-values-refused";
        ready(scope);
        ValueCalls.created(Surface.REST, scope, FOLDER, "refused", DOCUMENT_VALUES);
        MoveCalls.Answer standing = ValueCalls.written(Surface.REST, scope, FOLDER, "refused", "intro", null, TITLED,
            "{\"note\":\"stands\"}");
        String token = ValueCalls.token(standing);
        StringBuilder overload = new StringBuilder("{");
        for (int n = 1; n <= 201; n++) {
            overload.append(n == 1 ? "" : ",").append("\"f").append(n).append("\":1");
        }
        overload.append("}");
        String thousandAndOne = "{\"labels\":[" + String.join(",", java.util.Collections.nCopies(1001, "\"e\""))
            + "]}";
        record Case(String values, String reason, int status, List<String> offenders, String sent) {
        }
        List<Case> cases = List.of(
            new Case("{\"status\":\"closed-status-sent\"}", "VALUE_UNDECLARED", 422, List.of("values.status"),
                "closed-status-sent"),
            new Case("{\"size\":\"12345.678\"}", "ARGUMENT_INVALID", 400, List.of("values.size"), "12345.678"),
            new Case("{\"labels\":\"one-scalar-sent\"}", "ARGUMENT_INVALID", 400, List.of("values.labels"),
                "one-scalar-sent"),
            new Case("{\"note\":\"" + "x".repeat(4097) + "\"}", "ARGUMENT_INVALID", 400, List.of("values.note"),
                "x".repeat(4097)),
            new Case("{\"score\":31415926}", "ARGUMENT_INVALID", 400, List.of("values.score"), "31415926"),
            new Case(overload.toString(), "ARGUMENT_INVALID", 400, List.of("values"), ""),
            new Case(thousandAndOne, "ARGUMENT_INVALID", 400, List.of("values.labels"), ""));
        Logger service = Logger.getLogger("ai.kumbuka.documents");
        Level before = service.getLevel();
        service.setLevel(Level.ALL);
        catcher.setLevel(Level.ALL);
        Logger.getLogger("").addHandler(catcher);
        List<String> answers = new java.util.ArrayList<>();
        for (Case refusal : cases) {
            for (Surface surface : Surface.values()) {
                MoveCalls.Answer inPlace = ValueCalls.write(surface, scope, FOLDER, "refused", "intro", token, null,
                    refusal.values(), null);
                ValueCalls.refused(surface, inPlace, refusal.reason(), refusal.status(), refusal.offenders());
                answers.add(inPlace.raw());
                MoveCalls.Answer free = ValueCalls.write(surface, scope, FOLDER, "refused", "fresh", null, TITLED,
                    refusal.values(), null);
                ValueCalls.refused(surface, free, refusal.reason(), refusal.status(), refusal.offenders());
                answers.add(free.raw());
            }
        }
        for (Surface surface : Surface.values()) {
            MoveCalls.Answer unknown = ValueCalls.write(surface, scope, FOLDER, "refused", "intro", token, null,
                "{\"undeclared_mark\":\"x\"}", null);
            ValueCalls.unknown(surface, unknown, List.of("values.status", "values.labels", "values.note",
                "values.size", "values.score"), "undeclared_mark");
        }
        Logger.getLogger("").removeHandler(catcher);
        service.setLevel(before);
        for (Case refusal : cases) {
            if (!refusal.sent().isEmpty()) {
                assertThat(answers).as("no refusal carries the value sent for " + refusal.offenders())
                    .noneMatch(raw -> raw.contains(refusal.sent()));
                assertThat(lines).as("no log line carries the value sent for " + refusal.offenders())
                    .noneMatch(line -> line.contains(refusal.sent()));
            }
        }
        assertThat(lines).as("the log lines of the refused writes were caught")
            .anyMatch(line -> line.contains("refused: ARGUMENT_INVALID"));
        MoveCalls.Answer after = ValueCalls.readSection(Surface.REST, scope, FOLDER, "refused", "intro");
        assertThat(ValueCalls.token(after)).as("no refused write changed the section").isEqualTo(token);
        assertThat(after.body().getString("fields.values.note")).isEqualTo("stands");
        assertThat(ValueCalls.readSection(Surface.REST, scope, FOLDER, "refused", "fresh").status())
            .as("no refused write laid a section down").isEqualTo(404);
    }

    @Test
    void the_idempotency_key_of_a_write_holds_its_values() {
        String scope = "section-values-keys";
        ready(scope);
        for (Surface surface : Surface.values()) {
            String slug = "keyed-" + surface.name().toLowerCase();
            String key = "section-key-" + surface.name().toLowerCase();
            ValueCalls.created(surface, scope, FOLDER, slug, DOCUMENT_VALUES);
            MoveCalls.Answer first = ValueCalls.write(surface, scope, FOLDER, slug, "intro", null, TITLED,
                "{\"note\":\"first\",\"size\":2}", key);
            assertThat(first.refused()).as(first.raw()).isFalse();
            MoveCalls.Answer repeated = ValueCalls.write(surface, scope, FOLDER, slug, "intro", null, TITLED,
                "{\"size\":2,\"note\":\"first\"}", key);
            assertThat(repeated.refused()).as("the same values in another order are the same call: "
                + repeated.raw()).isFalse();
            assertThat(repeated.body().getString("fields.values.note")).isEqualTo("first");
            MoveCalls.refused(surface, ValueCalls.write(surface, scope, FOLDER, slug, "intro", null, TITLED,
                "{\"note\":\"other\",\"size\":2}", key), "IDEMPOTENCY_KEY_REUSED", 409);
        }
    }

    @Test
    void a_section_of_a_document_without_a_schema_version_takes_the_empty_object_and_refuses_a_field() {
        String scope = "section-values-bare";
        DatabaseResource.scope(scope);
        for (Surface surface : Surface.values()) {
            String slug = "bare-" + surface.name().toLowerCase();
            ValueCalls.created(surface, scope, "default", slug, null);
            MoveCalls.Answer laid = ValueCalls.written(surface, scope, "default", slug, "intro", null, TITLED, "{}");
            assertThat(laid.body().getMap("fields.values")).as(laid.raw()).isEmpty();
            ValueCalls.unknown(surface, ValueCalls.write(surface, scope, "default", slug, "intro",
                ValueCalls.token(laid), null, "{\"undeclared_mark\":\"x\"}", null), List.of(), "undeclared_mark");
        }
    }

    @Test
    void every_answer_that_shows_a_section_shows_its_values_and_an_outline_shows_them_on_each_row() {
        String scope = "section-values-shown";
        String scopeId = ready(scope);
        DatabaseResource.declare(scopeId, "shown-tag", "declared");
        ValueCalls.created(Surface.REST, scope, FOLDER, "shown", DOCUMENT_VALUES);
        MoveCalls.Answer intro = ValueCalls.written(Surface.REST, scope, FOLDER, "shown", "intro", null, TITLED,
            "{\"note\":\"on intro\"}");
        ValueCalls.written(Surface.REST, scope, FOLDER, "shown", "outro", null, TITLED, null);
        String sectionPath = "/api/" + scope + "/" + FOLDER + "/shown/intro";
        for (String verb : List.of("tag_attach", "tag_detach")) {
            Response tagged = given().contentType("application/json").body("{\"tag\":\"shown-tag\"}")
                .post(sectionPath + ":" + verb);
            assertThat(tagged.statusCode()).as(verb + ": " + tagged.asString()).isEqualTo(200);
            assertThat(tagged.jsonPath().getString("fields.values.note")).as(verb).isEqualTo("on intro");
        }
        Response derived = given().contentType("application/json").body("{\"fields\":{\"summary\":\"A summary."
            + "\"},\"model\":\"model-a\",\"input_version\":1}").post(sectionPath + ":derive");
        assertThat(derived.statusCode()).as(derived.asString()).isEqualTo(200);
        assertThat(derived.jsonPath().getString("fields.values.note")).isEqualTo("on intro");
        Response stale = given().contentType("application/json").header("If-Match", "\"2000-01-01T00:00:00Z\"")
            .body("{\"fields\":{\"title\":\"Other\"}}").put(sectionPath);
        assertThat(stale.statusCode()).as(stale.asString()).isEqualTo(412);
        assertThat(stale.jsonPath().getString("data.fields.values.note"))
            .as("the section a stale token carries shows its values").isEqualTo("on intro");

        Response curated = given().contentType("application/json").header("If-Match", "\""
            + ValueCalls.token(intro) + "\"").body("{\"fields\":{\"availability\":\"inactive\"}}")
            .post("/api/" + scope + "/" + FOLDER + "/shown/intro:curate");
        assertThat(curated.statusCode()).as(curated.asString()).isEqualTo(200);
        assertThat(curated.jsonPath().getString("fields.values.note")).isEqualTo("on intro");
        Response protectedNow = given().header("If-Match", "\"" + curated.jsonPath().getString("conflict_token")
            + "\"").post("/api/" + scope + "/" + FOLDER + "/shown/intro:protect");
        assertThat(protectedNow.statusCode()).as(protectedNow.asString()).isEqualTo(200);
        assertThat(protectedNow.jsonPath().getString("fields.values.note")).isEqualTo("on intro");
        Response unprotected = given().header("If-Match", "\"" + protectedNow.jsonPath()
            .getString("conflict_token") + "\"").post("/api/" + scope + "/admin/" + FOLDER + "/shown/intro:unprotect");
        assertThat(unprotected.statusCode()).as(unprotected.asString()).isEqualTo(200);
        assertThat(unprotected.jsonPath().getString("fields.values.note")).isEqualTo("on intro");

        for (String include : List.of("outline", "fulldocument")) {
            Response outline = given().queryParam("include", include).get("/api/" + scope + "/" + FOLDER + "/shown");
            assertThat(outline.statusCode()).as(outline.asString()).isEqualTo(200);
            JsonPath rows = outline.jsonPath();
            assertThat(rows.getString("fields.sections[0].values.note")).as(include + ": " + outline.asString())
                .isEqualTo("on intro");
            assertThat(rows.getMap("fields.sections[1].values")).as("the empty object of a section without one")
                .isEmpty();
        }
    }

    @Test
    void a_removed_section_and_an_emptied_document_leave_no_row_of_the_values_of_a_section() {
        String scope = "section-values-gone";
        String scopeId = ready(scope);
        ValueCalls.created(Surface.REST, scope, FOLDER, "gone", DOCUMENT_VALUES);
        MoveCalls.Answer removed = ValueCalls.written(Surface.REST, scope, FOLDER, "gone", "removed", null, TITLED,
            "{\"labels\":[\"a\",\"b\"],\"note\":\"n\"}");
        ValueCalls.written(Surface.REST, scope, FOLDER, "gone", "kept", null, TITLED, "{\"labels\":[\"c\"]}");
        String removedId = DatabaseResource.textAsRuntime(DatabaseResource.TENANT, DatabaseResource.WRITER,
            "SELECT s.id::text FROM section s JOIN document d ON d.id = s.document_id WHERE d.scope_id = '" + scopeId
                + "' AND d.slug = 'gone' AND s.slug = 'removed'");
        assertThat(ValueCalls.sectionRows(scopeId, FOLDER, "gone", "removed", "field_value_item")).isEqualTo(3);

        Response gone = given().header("If-Match", "\"" + ValueCalls.token(removed) + "\"")
            .post("/api/" + scope + "/" + FOLDER + "/gone/removed:remove");
        assertThat(gone.statusCode()).as(gone.asString()).isEqualTo(200);
        assertThat(DatabaseResource.countPastPolicies("SELECT count(*) FROM documents.field_value WHERE section_id = '"
            + removedId + "'")).as("no value of the removed section, counted past every policy").isZero();
        assertThat(DatabaseResource.countPastPolicies("SELECT count(*) FROM documents.field_value_item i JOIN "
            + "documents.field_value v ON v.id = i.field_value_id WHERE v.section_id = '" + removedId + "'")).isZero();
        assertThat(ValueCalls.sectionRows(scopeId, FOLDER, "gone", "kept", "field_value_item"))
            .as("the other section keeps its values").isEqualTo(1);

        String token = ValueCalls.token(ValueCalls.read(Surface.REST, scope, FOLDER, "gone"));
        Response trashed = given().header("If-Match", "\"" + token + "\"")
            .post("/api/" + scope + "/" + FOLDER + "/gone:trash");
        assertThat(trashed.statusCode()).as(trashed.asString()).isEqualTo(200);
        Response emptied = given().contentType("application/json").body("{\"addresses\":[\""
            + ValueCalls.address(scope, FOLDER, "gone") + "\"]}").post("/api/" + scope + "/admin/trash:empty");
        assertThat(emptied.statusCode()).as(emptied.asString()).isEqualTo(200);
        assertThat(DatabaseResource.countPastPolicies("SELECT count(*) FROM documents.field_value WHERE scope_id = '"
            + scopeId + "'")).as("no value left in the scope after the emptying, counted past every policy")
            .isZero();
        assertThat(DatabaseResource.countPastPolicies("SELECT count(*) FROM documents.field_value_item WHERE "
            + "scope_id = '" + scopeId + "'")).isZero();
    }

    @Test
    void a_page_of_the_outline_reads_the_values_of_its_sections_with_as_many_statements_for_ten_rows_as_for_two() {
        String scope = "section-values-counted";
        ready(scope);
        long two = 0;
        long ten = 0;
        for (int rows : new int[] {2, 10}) {
            String slug = "counted-" + rows;
            ValueCalls.created(Surface.REST, scope, FOLDER, slug, DOCUMENT_VALUES);
            for (int i = 0; i < rows; i++) {
                ValueCalls.written(Surface.REST, scope, FOLDER, slug, "part-" + i, null, TITLED,
                    "{\"note\":\"n" + i + "\",\"labels\":[\"a\",\"b\"]}");
            }
            long statements = counted(() -> given().queryParam("include", "outline")
                .get("/api/" + scope + "/" + FOLDER + "/" + slug));
            Response page = given().queryParam("include", "outline").get("/api/" + scope + "/" + FOLDER + "/" + slug);
            assertThat(page.jsonPath().getList("fields.sections.values.note")).as("every row carries its values: "
                + page.asString()).hasSize(rows);
            if (rows == 2) {
                two = statements;
            } else {
                ten = statements;
            }
        }
        assertThat(ten).as("the statements of an outline of ten rows with values and of two").isEqualTo(two);
    }

    /** The statements the service prepares for {@code call}, which must answer 200. */
    private long counted(Supplier<Response> call) {
        Statistics statistics = factory.getStatistics();
        boolean enabled = statistics.isStatisticsEnabled();
        statistics.setStatisticsEnabled(true);
        statistics.clear();
        try {
            Response answer = call.get();
            assertThat(answer.statusCode()).as(answer.asString()).isEqualTo(200);
            long prepared = statistics.getPrepareStatementCount();
            assertThat(prepared).as("the statistics measured the call; zero would mean they did not").isPositive();
            return prepared;
        } finally {
            statistics.setStatisticsEnabled(enabled);
        }
    }
}
