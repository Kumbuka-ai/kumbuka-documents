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
import io.restassured.response.Response;
import org.jboss.logmanager.ExtLogRecord;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.logging.SimpleFormatter;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The raise of a document to the schema version in force of its folder
 * (REA-0002 S4, A3), on REST and on MCP, against the real database under the
 * runtime role: every refusal of the order with its code and its path -- a
 * stored value of a field the version in force withdrew, on the document and
 * on a section, a required field without a value, a choice it withdrew, a list
 * of two at a field no longer many --, each leaving the document as it stood,
 * observed in the database; the raise that sets a new required field and
 * removes a withdrawn one in the same act, and the read after it; a document
 * laid down without a schema version; {@code default}, a folder without a
 * schema version, the trash and the version in force already refused as a
 * transition; the token, the idempotency key, the permission, the lock of the
 * scope, a former address, the address of a section and the forms of the
 * address and the arguments; a withdrawn folder, which refuses no raise; and
 * the field a later version withdrew, readable on a document of an earlier
 * version and on its sections, whose text is corrected while its raise is
 * refused naming the field (the acceptance of REA-0002 S4). No refusal of the
 * values carries a value, in the answer or in a log line. Every code a raise
 * answers is observed on this call, on both surfaces where the surface has a
 * form of it (C8.8): {@code ADDRESS_TRUNCATED} on MCP, where an address names
 * a folder, while the folder path on REST carries no raise and answers
 * {@code VERB_NOT_CARRIED}; {@code UNEXPECTED_FAILURE} is provoked by no call.
 * The numbers, codes and paths are the order's literals.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
@OidcSecurity(claims = @Claim(key = "azp", value = WithoutRealm.CONSOLE))
class DocumentRaiseIT {

    private static final String FOLDER = "reports";
    private static final String VERSION_1 = "{\"status\":{\"type\":\"choice\",\"required\":true,\"choices\":"
        + "[{\"name\":\"open\"},{\"name\":\"done\"},{\"name\":\"parked\"}]},\"labels\":{\"type\":\"text\",\"many\":"
        + "true},\"note\":{\"type\":\"text\"},\"old\":{\"type\":\"text\"}}";
    private static final String VERSION_2 = "{\"status\":{\"type\":\"choice\",\"required\":true,\"choices\":"
        + "[{\"name\":\"open\"},{\"name\":\"done\"}]},\"labels\":{\"type\":\"text\"},\"note\":{\"type\":\"text\"},"
        + "\"extra\":{\"type\":\"text\",\"required\":true}}";
    private static final List<String> DECLARED_2 = List.of("values.status", "values.labels", "values.note",
        "values.extra");
    private static final String TITLED = "{\"title\":\"Intro\",\"body\":\"Some text.\"}";
    private static final String SEEDED = "raise-seeded";
    private static final String TOKEN = "2026-12-28T06:00:00Z";
    private static final List<String> MARKS = List.of("old-value-mark", "section-old-mark", "label-a-mark",
        "label-b-mark");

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

    @BeforeAll
    static void layDownTheSeededDocuments() {
        for (String scope : new String[] {DatabaseResource.VISIBLE_ID, DatabaseResource.LOCKED_ID}) {
            DatabaseResource.execute("INSERT INTO documents.document (id, tenant_id, scope_id, folder, slug, title, "
                + "purpose, language, existence, version, conflict_token, created_at, updated_at) SELECT "
                + "gen_random_uuid(), '" + DatabaseResource.TENANT + "', '" + scope + "', 'default', '" + SEEDED
                + "', 't', 'p', 'en', 'live', 1, '" + TOKEN + "', '" + TOKEN + "', '" + TOKEN + "' WHERE NOT EXISTS "
                + "(SELECT 1 FROM documents.document WHERE scope_id = '" + scope + "' AND slug = '" + SEEDED + "')");
        }
    }

    /** The state of the document {@code slug} as the store holds it: version, token, schema version and values. */
    private static String stored(String scopeId, String slug) {
        return DatabaseResource.textAsRuntime(DatabaseResource.TENANT, DatabaseResource.WRITER, "SELECT d.version "
            + "|| '|' || d.conflict_token || '|' || coalesce(v.number::text, '-') || '|' || coalesce((SELECT "
            + "string_agg(f.name || '=' || coalesce(i.value, '[]'), ',' ORDER BY f.name, i.position) FROM "
            + "field_value fv JOIN field_definition f ON f.id = fv.field_definition_id LEFT JOIN field_value_item i "
            + "ON i.field_value_id = fv.id WHERE fv.document_id = d.id OR fv.section_id IN (SELECT s.id FROM "
            + "section s WHERE s.document_id = d.id)), '') FROM document d LEFT JOIN schema_version v ON v.id = "
            + "d.schema_version_id WHERE d.scope_id = '" + scopeId + "' AND d.slug = '" + slug + "'");
    }

    @Test
    void every_refusal_of_the_values_names_its_code_and_path_and_the_raise_then_sets_and_removes_in_one_act() {
        String scope = "raise-values";
        String scopeId = DatabaseResource.scope(scope);
        ValueCalls.declared(scope, FOLDER, VERSION_1);
        for (Surface surface : Surface.values()) {
            String slug = "q-" + surface.name().toLowerCase();
            ValueCalls.created(surface, scope, FOLDER, slug, "{\"status\":\"parked\",\"labels\":[\"label-a-mark\","
                + "\"label-b-mark\"],\"old\":\"old-value-mark\"}");
            ValueCalls.written(surface, scope, FOLDER, slug, "intro", null, TITLED,
                "{\"old\":\"section-old-mark\",\"status\":\"parked\"}");
        }
        assertThat(ValueCalls.declared(scope, FOLDER, VERSION_2)).isEqualTo(2);
        Logger service = Logger.getLogger("ai.kumbuka.documents");
        Level level = service.getLevel();
        service.setLevel(Level.ALL);
        catcher.setLevel(Level.ALL);
        Logger.getLogger("").addHandler(catcher);
        List<String> refusals = new java.util.ArrayList<>();

        for (Surface surface : Surface.values()) {
            String slug = "q-" + surface.name().toLowerCase();
            String token = ValueCalls.token(ValueCalls.read(surface, scope, FOLDER, slug));
            String before = stored(scopeId, slug);

            MoveCalls.Answer withdrawn = ValueCalls.raise(surface, scope, FOLDER, slug, token, "{\"extra\":\"x\"}",
                null);
            MoveCalls.refused(surface, withdrawn, "ARGUMENT_UNKNOWN", 400);
            assertThat(withdrawn.body().getList("data.offenders")).as(withdrawn.raw())
                .containsExactly("values.old", "sections.intro.values.old");
            assertThat(withdrawn.body().<String>getList("data.accepts"))
                .containsExactlyInAnyOrderElementsOf(DECLARED_2);
            refusals.add(withdrawn.raw());
            ValueCalls.refused(surface, ValueCalls.raise(surface, scope, FOLDER, slug, token,
                "{\"extra\":\"x\",\"old\":null}", null), "ARGUMENT_UNKNOWN", 400, List.of("sections.intro.values.old"));
            assertThat(stored(scopeId, slug)).as("no refusal changed the document").isEqualTo(before);

            MoveCalls.Answer section = ValueCalls.readSection(surface, scope, FOLDER, slug, "intro");
            MoveCalls.Answer cleared = ValueCalls.written(surface, scope, FOLDER, slug, "intro",
                ValueCalls.token(section), null, "{\"old\":null}");
            assertThat(cleared.body().getMap("fields.values")).as("a write removes the withdrawn field of the "
                + "section first").doesNotContainKey("old");
            before = stored(scopeId, slug);

            ValueCalls.unknown(surface, ValueCalls.raise(surface, scope, FOLDER, slug, token,
                "{\"old\":null,\"extra\":\"x\",\"invented_mark\":null}", null), DECLARED_2, "invented_mark");
            ValueCalls.refused(surface, ValueCalls.raise(surface, scope, FOLDER, slug, token, "{\"old\":null}", null),
                "ARGUMENT_MISSING", 400, List.of("values.extra"));
            MoveCalls.Answer invalid = ValueCalls.raise(surface, scope, FOLDER, slug, token,
                "{\"old\":null,\"extra\":\"x\"}", null);
            ValueCalls.refused(surface, invalid, "ARGUMENT_INVALID", 400, List.of("values.labels"));
            refusals.add(invalid.raw());
            ValueCalls.refused(surface, ValueCalls.raise(surface, scope, FOLDER, slug, token,
                "{\"old\":null,\"extra\":\"x\",\"labels\":\"a\"}", null), "VALUE_UNDECLARED", 422,
                List.of("values.status", "sections.intro.values.status"));
            ValueCalls.refused(surface, ValueCalls.raise(surface, scope, FOLDER, slug, token,
                "{\"old\":null,\"extra\":\"x\",\"labels\":\"a\",\"status\":\"open\"}", null), "VALUE_UNDECLARED",
                422, List.of("sections.intro.values.status"));
            ValueCalls.refused(surface, ValueCalls.raise(surface, scope, FOLDER, slug, token,
                "{\"extra\":[\"x\"]}", null), "ARGUMENT_UNKNOWN", 400, List.of("values.old"));
            assertThat(stored(scopeId, slug)).as("no refusal changed the document").isEqualTo(before);

            ValueCalls.written(surface, scope, FOLDER, slug, "intro", ValueCalls.token(cleared), null,
                "{\"status\":\"done\"}");
            MoveCalls.Answer raised = ValueCalls.raise(surface, scope, FOLDER, slug, token,
                "{\"old\":null,\"extra\":\"set in the act\",\"labels\":\"a\",\"status\":\"open\"}", null);
            assertThat(raised.refused()).as(raised.raw()).isFalse();
            assertThat(raised.body().getLong("fields.schema_version")).isEqualTo(2);
            assertThat(raised.body().getLong("fields.version")).as("the raise moves the version").isEqualTo(2);
            assertThat(Instant.parse(ValueCalls.token(raised))).isAfter(Instant.parse(token));
            assertThat(raised.body().getString("fields.updated_at")).isEqualTo(ValueCalls.token(raised));
            assertThat(raised.body().getMap("fields.values")).as(raised.raw()).doesNotContainKey("old")
                .containsEntry("extra", "set in the act").containsEntry("status", "open").containsEntry("labels", "a");

            MoveCalls.Answer read = ValueCalls.read(surface, scope, FOLDER, slug);
            assertThat(read.body().getLong("fields.schema_version")).isEqualTo(2);
            assertThat(read.body().getMap("fields.values")).isEqualTo(raised.body().getMap("fields.values"));
            assertThat(ValueCalls.token(read)).isEqualTo(ValueCalls.token(raised));
            assertThat(ValueCalls.readSection(surface, scope, FOLDER, slug, "intro").body()
                .getString("fields.values.status")).isEqualTo("done");
            assertThat(stored(scopeId, slug)).as("the store holds version 2 and the values of the act")
                .startsWith("2|").contains("|2|").contains("extra=set in the act").doesNotContain("old=");

            MoveCalls.refused(surface, ValueCalls.raise(surface, scope, FOLDER, slug, ValueCalls.token(raised), null,
                null), "TRANSITION_REFUSED", 409);
            MoveCalls.Answer stale = ValueCalls.raise(surface, scope, FOLDER, slug, token, null, null);
            MoveCalls.refused(surface, stale, "CONFLICT_TOKEN_STALE", 412);
            assertThat(stale.body().getString("data.conflict_token")).as("the document as it stands")
                .isEqualTo(ValueCalls.token(raised));
            MoveCalls.refused(surface, ValueCalls.raise(surface, scope, FOLDER, slug, null, null, null),
                "CONFLICT_TOKEN_MISSING", 428);
        }
        Logger.getLogger("").removeHandler(catcher);
        service.setLevel(level);
        for (String mark : MARKS) {
            assertThat(refusals).as("no refusal of a raise carries the value " + mark)
                .noneMatch(raw -> raw.contains(mark));
            assertThat(lines).as("no log line of a raise carries the value " + mark)
                .noneMatch(line -> line.contains(mark));
        }
        assertThat(lines).as("the log lines of the refused raises were caught")
            .anyMatch(line -> line.contains("refused: ARGUMENT_UNKNOWN"));
    }

    @Test
    void default_a_folder_without_a_schema_version_and_the_trash_refuse_the_raise_as_a_transition() {
        String scope = "raise-transitions";
        String scopeId = DatabaseResource.scope(scope);
        if (FolderCalls.read(scope, "bare").statusCode() == 404) {
            FolderCalls.declared(scope, "bare");
        }
        ValueCalls.declared(scope, FOLDER, "{\"note\":{\"type\":\"text\"}}");
        for (Surface surface : Surface.values()) {
            String name = surface.name().toLowerCase();
            for (String folder : List.of("default", "bare")) {
                MoveCalls.Answer created = ValueCalls.created(surface, scope, folder, "t-" + name, null);
                MoveCalls.refused(surface, ValueCalls.raise(surface, scope, folder, "t-" + name,
                    ValueCalls.token(created), null, null), "TRANSITION_REFUSED", 409);
            }
            MoveCalls.Answer trashed = ValueCalls.created(surface, scope, FOLDER, "trashed-" + name, null);
            Response toTrash = given().header("If-Match", "\"" + ValueCalls.token(trashed) + "\"")
                .post("/api/" + scope + "/" + FOLDER + "/trashed-" + name + ":trash");
            assertThat(toTrash.statusCode()).as(toTrash.asString()).isEqualTo(200);
            String before = stored(scopeId, "trashed-" + name);
            MoveCalls.refused(surface, ValueCalls.raise(surface, scope, FOLDER, "trashed-" + name,
                toTrash.jsonPath().getString("conflict_token"), null, null), "TRANSITION_REFUSED", 409);
            assertThat(stored(scopeId, "trashed-" + name)).isEqualTo(before);
        }
    }

    @Test
    void a_document_laid_down_without_a_schema_version_is_raised_once_its_folder_has_one_also_when_withdrawn() {
        String scope = "raise-late";
        DatabaseResource.scope(scope);
        if (FolderCalls.read(scope, "late").statusCode() == 404) {
            FolderCalls.declared(scope, "late");
        }
        for (Surface surface : Surface.values()) {
            ValueCalls.created(surface, scope, "late", "early-" + surface.name().toLowerCase(), null);
        }
        ValueCalls.declared(scope, "late", "{\"note\":{\"type\":\"text\",\"required\":true}}");
        Response withdrawn = FolderCalls.withdraw(scope, "late", FolderCalls.token(FolderCalls.read(scope, "late")));
        assertThat(withdrawn.statusCode()).as("a withdrawn folder refuses no raise: " + withdrawn.asString())
            .isEqualTo(200);
        for (Surface surface : Surface.values()) {
            String slug = "early-" + surface.name().toLowerCase();
            MoveCalls.Answer standing = ValueCalls.read(surface, scope, "late", slug);
            assertThat(standing.body().getMap("fields")).as("no call changed its version")
                .doesNotContainKey("schema_version");
            ValueCalls.refused(surface, ValueCalls.raise(surface, scope, "late", slug, ValueCalls.token(standing),
                null, null), "ARGUMENT_MISSING", 400, List.of("values.note"));
            MoveCalls.Answer raised = ValueCalls.raise(surface, scope, "late", slug, ValueCalls.token(standing),
                "{\"note\":\"now\"}", null);
            assertThat(raised.refused()).as(raised.raw()).isFalse();
            assertThat(raised.body().getLong("fields.schema_version")).isEqualTo(1);
            assertThat(raised.body().getString("fields.values.note")).isEqualTo("now");
        }
    }

    @Test
    void a_repeated_idempotency_key_answers_the_first_raise_and_other_values_under_it_are_refused() {
        String scope = "raise-keys";
        DatabaseResource.scope(scope);
        ValueCalls.declared(scope, FOLDER, "{\"note\":{\"type\":\"text\"}}");
        for (Surface surface : Surface.values()) {
            ValueCalls.created(surface, scope, FOLDER, "k-" + surface.name().toLowerCase(), null);
        }
        ValueCalls.declared(scope, FOLDER, "{\"note\":{\"type\":\"text\"},\"size\":{\"type\":\"number\"}}");
        for (Surface surface : Surface.values()) {
            String slug = "k-" + surface.name().toLowerCase();
            String key = "raise-key-" + surface.name().toLowerCase();
            String token = ValueCalls.token(ValueCalls.read(surface, scope, FOLDER, slug));
            MoveCalls.Answer first = ValueCalls.raise(surface, scope, FOLDER, slug, token,
                "{\"note\":\"n\",\"size\":2}", key);
            assertThat(first.refused()).as(first.raw()).isFalse();
            MoveCalls.Answer repeated = ValueCalls.raise(surface, scope, FOLDER, slug, token,
                "{\"size\":2,\"note\":\"n\"}", key);
            assertThat(repeated.refused()).as("the same values in another order are the same call: "
                + repeated.raw()).isFalse();
            assertThat(ValueCalls.token(repeated)).as("answered as it stands, raised once")
                .isEqualTo(ValueCalls.token(first));
            assertThat(repeated.body().getLong("fields.version")).isEqualTo(2);
            MoveCalls.refused(surface, ValueCalls.raise(surface, scope, FOLDER, slug, token,
                "{\"note\":\"other\",\"size\":2}", key), "IDEMPOTENCY_KEY_REUSED", 409);
        }
    }

    @Test
    void the_address_the_scope_and_the_arguments_are_decided_as_for_an_edit() {
        String scope = "raise-addresses";
        String scopeId = DatabaseResource.scope(scope);
        ValueCalls.declared(scope, FOLDER, "{\"note\":{\"type\":\"text\"}}");
        ValueCalls.created(Surface.REST, scope, FOLDER, "standing", null);
        ValueCalls.written(Surface.REST, scope, FOLDER, "standing", "intro", null, TITLED, null);
        String token = ValueCalls.token(ValueCalls.read(Surface.REST, scope, FOLDER, "standing"));
        MoveCalls.redirect(DatabaseResource.TENANT, scopeId, FOLDER + "/former", FOLDER + "/standing");
        for (Surface surface : Surface.values()) {
            MoveCalls.refused(surface, ValueCalls.raise(surface, scope, FOLDER, "absent", token, null, null),
                "NOT_FOUND", 404);
            MoveCalls.refused(surface, ValueCalls.raise(surface, scope, FOLDER, "former", token, null, null),
                "ADDRESS_MOVED", 409);
            MoveCalls.refused(surface, ValueCalls.raise(surface, scope, FOLDER, "BAD", token, null, null),
                "ADDRESS_MALFORMED", 400);
            MoveCalls.refused(surface, ValueCalls.raise(surface, scope, FOLDER, "standing/intro", token, null, null),
                "VERB_NOT_CARRIED", 405);
            MoveCalls.refused(surface, ValueCalls.raise(surface, DatabaseResource.LOCKED, "default", SEEDED, TOKEN,
                null, null), "SCOPE_LOCKED", 409);
            ValueCalls.refused(surface, ValueCalls.raise(surface, scope, FOLDER, "standing", token, "[\"x\"]", null),
                "ARGUMENT_INVALID", 400, List.of("values"));
        }
        MoveCalls.Answer truncated = ValueCalls.mcp("documents_raise", "{\"address\":\"documents://" + scope + "/"
            + FOLDER + "\",\"conflict_token\":\"" + token + "\"}");
        MoveCalls.refused(Surface.MCP, truncated, "ADDRESS_TRUNCATED", 405);
        MoveCalls.Answer missing = ValueCalls.mcp("documents_raise", "{\"conflict_token\":\"" + token + "\"}");
        ValueCalls.refused(Surface.MCP, missing, "ARGUMENT_MISSING", 400, List.of("address"));
        MoveCalls.Answer version = ValueCalls.mcp("documents_raise", "{\"address\":\"" + ValueCalls.address(scope,
            FOLDER, "standing") + "\",\"conflict_token\":\"" + token + "\",\"version\":2}");
        MoveCalls.refused(Surface.MCP, version, "ARGUMENT_UNKNOWN", 400);
        Response restVersion = given().contentType("application/json").header("If-Match", "\"" + token + "\"")
            .body("{\"version\":2}").post("/api/" + scope + "/" + FOLDER + "/standing:raise");
        assertThat(restVersion.statusCode()).as("a raise names no version: " + restVersion.asString()).isEqualTo(400);
        assertThat(restVersion.jsonPath().getString("reason")).isEqualTo("ARGUMENT_UNKNOWN");
        Response restTruncated = given().header("If-Match", "\"" + token + "\"")
            .post("/api/" + scope + "/" + FOLDER + ":raise");
        assertThat(restTruncated.statusCode()).as("the folder path carries no raise on REST, which has no "
            + "address to truncate: " + restTruncated.asString()).isEqualTo(405);
        assertThat(restTruncated.jsonPath().getString("reason")).isEqualTo("VERB_NOT_CARRIED");
        Response other = given().header("If-Match", "\"" + token + "\"")
            .put("/api/" + scope + "/" + FOLDER + "/standing:raise");
        assertThat(other.statusCode()).as(other.asString()).isEqualTo(405);
        assertThat(other.header("Allow")).isEqualTo("GET, PATCH, POST");
        assertThat(other.jsonPath().getList("data.accepts")).containsExactly("read", "edit", "trash", "tag_attach",
            "tag_detach", "derive", "raise");
        assertThat(ValueCalls.token(ValueCalls.read(Surface.REST, scope, FOLDER, "standing")))
            .as("no refused raise changed the document").isEqualTo(token);
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.READER, augmentors = CallerPermissions.class)
    void a_caller_without_the_permission_to_change_a_document_is_refused_with_scope_read_only() {
        for (Surface surface : Surface.values()) {
            MoveCalls.Answer refused = ValueCalls.raise(surface, DatabaseResource.VISIBLE, "default", SEEDED, TOKEN,
                null, null);
            MoveCalls.refused(surface, refused, "SCOPE_READ_ONLY", 403);
        }
        assertThat(DatabaseResource.asRuntime(DatabaseResource.TENANT, DatabaseResource.WRITER, "SELECT version FROM "
            + "document WHERE scope_id = '" + DatabaseResource.VISIBLE_ID + "' AND slug = '" + SEEDED + "'"))
            .as("the reader changed nothing").isEqualTo(1);
    }

    @Test
    void a_field_a_later_version_withdrew_stays_readable_its_text_is_corrected_and_its_raise_names_the_field() {
        String scope = "raise-retired";
        String scopeId = DatabaseResource.scope(scope);
        String folder = "retired";
        ValueCalls.declared(scope, folder, "{\"status\":{\"type\":\"choice\",\"required\":true,\"choices\":"
            + "[{\"name\":\"open\"},{\"name\":\"parked\"}]},\"note\":{\"type\":\"text\"}}");
        for (Surface surface : Surface.values()) {
            String slug = "v1-" + surface.name().toLowerCase();
            ValueCalls.created(surface, scope, folder, slug, "{\"status\":\"parked\",\"note\":\"kept\"}");
            ValueCalls.written(surface, scope, folder, slug, "intro", null, TITLED,
                "{\"status\":\"parked\",\"note\":\"kept on the section\"}");
        }
        assertThat(ValueCalls.declared(scope, folder, "{\"status\":{\"type\":\"choice\",\"required\":true,"
            + "\"choices\":[{\"name\":\"open\"},{\"name\":\"parked\"}]},\"note\":{\"type\":\"text\"},"
            + "\"size\":{\"type\":\"number\"}}")).isEqualTo(2);
        assertThat(ValueCalls.declared(scope, folder, "{\"status\":{\"type\":\"choice\",\"required\":true,"
            + "\"choices\":[{\"name\":\"open\"}]},\"owner\":{\"type\":\"text\",\"required\":true}}"))
            .as("version 3 withdraws note and the choice parked, and requires owner").isEqualTo(3);

        for (Surface surface : Surface.values()) {
            String slug = "v1-" + surface.name().toLowerCase();
            MoveCalls.Answer read = ValueCalls.read(surface, scope, folder, slug);
            assertThat(read.body().getLong("fields.schema_version")).as(read.raw()).isEqualTo(1);
            assertThat(read.body().getString("fields.values.note")).as("the withdrawn field reads on")
                .isEqualTo("kept");
            assertThat(read.body().getString("fields.values.status")).isEqualTo("parked");
            MoveCalls.Answer section = ValueCalls.readSection(surface, scope, folder, slug, "intro");
            assertThat(section.body().getString("fields.values.note")).isEqualTo("kept on the section");

            MoveCalls.Answer corrected = ValueCalls.edit(surface, scope, folder, slug, ValueCalls.token(read),
                "{\"title\":\"Corrected\"}", null);
            assertThat(corrected.refused()).as("a text correction of a document of version 1 succeeds: "
                + corrected.raw()).isFalse();
            assertThat(corrected.body().getLong("fields.schema_version")).isEqualTo(1);
            MoveCalls.Answer body = ValueCalls.written(surface, scope, folder, slug, "intro",
                ValueCalls.token(section), "{\"body\":\"Corrected text.\"}", null);
            assertThat(body.body().getString("fields.values.status")).isEqualTo("parked");

            String before = stored(scopeId, slug);
            MoveCalls.Answer refused = ValueCalls.raise(surface, scope, folder, slug, ValueCalls.token(corrected),
                null, null);
            MoveCalls.refused(surface, refused, "ARGUMENT_UNKNOWN", 400);
            assertThat(refused.body().getList("data.offenders")).as("the raise names the withdrawn field: "
                + refused.raw()).containsExactly("values.note", "sections.intro.values.note");
            assertThat(stored(scopeId, slug)).as("the refused raise changed nothing").isEqualTo(before);
            ValueCalls.written(surface, scope, folder, slug, "intro", ValueCalls.token(body), null,
                "{\"note\":null}");
            before = stored(scopeId, slug);
            ValueCalls.refused(surface, ValueCalls.raise(surface, scope, folder, slug, ValueCalls.token(corrected),
                "{\"note\":null}", null), "ARGUMENT_MISSING", 400, List.of("values.owner"));
            assertThat(stored(scopeId, slug)).as("the document carries version 1 still").isEqualTo(before)
                .contains("|1|");
        }
    }
}
