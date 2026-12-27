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
import ai.kumbuka.documents.platform.CallerPermissions;
import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import io.restassured.response.Response;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import static ai.kumbuka.documents.contract.FolderAdministrationIT.refusedFolder;
import static ai.kumbuka.documents.contract.FolderCalls.declaration;
import static ai.kumbuka.documents.contract.FolderCalls.declare;
import static ai.kumbuka.documents.contract.FolderCalls.declared;
import static ai.kumbuka.documents.contract.FolderCalls.declaredWith;
import static ai.kumbuka.documents.contract.FolderCalls.read;
import static ai.kumbuka.documents.contract.FolderCalls.schemaRows;
import static ai.kumbuka.documents.contract.FolderCalls.token;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The declaration of a folder on the administration surface (REA-0002 S1, S2,
 * S7, D10), against the running service and PostgreSQL under the real roles
 * (C22.3), by the owner from the console without a delegated identity: the
 * first declaration lays down schema version 1, also without a field; a
 * declaration whose fields differ lays down the next, one that changes
 * nothing lays down none and keeps the token, one that changes the title
 * alone lays down none and moves the token; a field left out and a successor
 * are one version; a name keeps its type and its pairing, {@code acyclic} is
 * added from its version and never removed, the value-checking properties
 * change freely; the names of the inverses are free in their target folders
 * both ways; a target folder is declared and open; a folder is renamed before
 * its first document and never after, and a declaration pointing to it names
 * the new selector; two declarations with one token and two renames onto one
 * selector at the same moment end with one success; the declarations of two
 * scopes with the same names stay apart, and the rows of another tenant stay
 * unread; a repeated creation answers the folder with its schema version in
 * force. The numbers of
 * the versions, the paths and the codes are written here from the order that
 * builds the declaration; the rows are read under the runtime role.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
@OidcSecurity(claims = @Claim(key = "azp", value = WithoutRealm.CONSOLE))
class FolderDeclarationIT {

    private static final int ROUNDS = 6;
    private static final ExecutorService CALLERS = Executors.newFixedThreadPool(2);
    private static final String NOTE = "{\"note\":{\"type\":\"text\"}}";
    private static final String CALL = "folder_declare";

    @AfterAll
    static void stopTheCallers() {
        CALLERS.shutdownNow();
    }

    @Test
    void the_versions_of_a_folder_arise_with_its_declarations() {
        String scope = "declare-versions";
        String scopeId = DatabaseResource.scope(scope);
        String created = declared(scope, "reports");

        Response first = declare(scope, "reports", created, declaration("reports", null, "{}"));
        assertThat(first.statusCode()).as(first.asString()).isEqualTo(200);
        assertThat(first.jsonPath().getLong("schema_version")).as("the first declaration, also empty").isEqualTo(1);
        assertThat(first.jsonPath().getInt("meta_schema_version")).isEqualTo(1);
        assertThat(first.jsonPath().getMap("fields")).isEmpty();
        assertThat(Instant.parse(token(first))).isAfter(Instant.parse(created));
        assertThat(read(scope, "reports").jsonPath().getMap("$")).as("folder_read answers what the declaration "
            + "answered").isEqualTo(first.jsonPath().getMap("$"));

        Response second = declare(scope, "reports", token(first), declaration("reports", null,
            "{\"note\":{\"type\":\"text\",\"description\":\"A note.\"}}"));
        assertThat(second.jsonPath().getLong("schema_version")).as(second.asString()).isEqualTo(2);
        assertThat(second.jsonPath().getMap("fields.note")).isEqualTo(Map.of("type", "text", "many", false,
            "required", false, "description", "A note.", "maintained", "caller"));

        Response same = declare(scope, "reports", token(second), declaration("reports", null,
            "{\"note\":{\"type\":\"text\",\"description\":\"A note.\"}}"));
        assertThat(same.statusCode()).as(same.asString()).isEqualTo(200);
        assertThat(same.jsonPath().getLong("schema_version")).as("no version 3").isEqualTo(2);
        assertThat(token(same)).as("a declaration that changes nothing keeps the token").isEqualTo(token(second));

        Response retitled = declare(scope, "reports", token(same), "{\"title\":\"Another title\",\"purpose\":"
            + "\"What reports holds.\",\"fields\":{\"note\":{\"type\":\"text\",\"description\":\"A note.\"}}}");
        assertThat(retitled.jsonPath().getString("title")).as(retitled.asString()).isEqualTo("Another title");
        assertThat(retitled.jsonPath().getLong("schema_version")).as("the title alone lays down no version")
            .isEqualTo(2);
        assertThat(Instant.parse(token(retitled))).isAfter(Instant.parse(token(same)));
        assertThat(schemaRows(scopeId, "reports", "schema_version")).isEqualTo(2);
    }

    @Test
    void a_repeated_creation_answers_the_folder_with_its_schema_version_in_force() {
        String scope = "declare-repeat";
        DatabaseResource.scope(scope);
        String body = FolderCalls.body("reports", "Reports", "The monthly reports.");
        Response created = FolderCalls.createWith(scope, body, "declare-repeat-key");
        assertThat(created.statusCode()).as(created.asString()).isEqualTo(201);
        assertThat(created.jsonPath().getMap("$")).as("a new folder has no schema version")
            .doesNotContainKeys("schema_version", "meta_schema_version", "fields");
        Response declaredNow = declare(scope, "reports", token(created), declaration("reports", null, NOTE));
        assertThat(declaredNow.statusCode()).as(declaredNow.asString()).isEqualTo(200);

        Response repeated = FolderCalls.createWith(scope, body, "declare-repeat-key");
        assertThat(repeated.statusCode()).as(repeated.asString()).isEqualTo(201);
        assertThat(repeated.jsonPath().getLong("schema_version")).as("the version in force").isEqualTo(1);
        assertThat(repeated.jsonPath().getInt("meta_schema_version")).isEqualTo(1);
        assertThat(repeated.jsonPath().getMap("fields").keySet()).containsExactly("note");
        assertThat(repeated.jsonPath().getMap("$")).as("as folder_read answers it")
            .isEqualTo(read(scope, "reports").jsonPath().getMap("$"));
    }

    @Test
    void a_field_left_out_and_its_successor_are_one_version_and_a_name_keeps_its_type() {
        String scope = "declare-successor";
        String scopeId = DatabaseResource.scope(scope);
        declared(scope, "reports");
        declaredWith(scope, "reports", "{\"status\":{\"type\":\"choice\",\"choices\":[{\"name\":\"open\"},"
            + "{\"name\":\"done\"}]}}");

        Response replaced = declaredWith(scope, "reports", "{\"state\":{\"type\":\"choice\",\"required\":true,"
            + "\"choices\":[{\"name\":\"draft\"},{\"name\":\"final\"}]}}");
        assertThat(replaced.jsonPath().getLong("schema_version")).as("no intermediate version").isEqualTo(2);
        assertThat(replaced.jsonPath().getMap("fields").keySet()).containsExactly("state");
        assertThat(schemaRows(scopeId, "reports", "field_definition")).as("status keeps its definition")
            .isEqualTo(2);

        Response retyped = declare(scope, "reports", token(replaced), declaration("reports", null,
            "{\"status\":{\"type\":\"text\"}}"));
        refusedFolder(retyped, "DECLARATION_CONFLICT", 409, CALL);
        assertThat(retyped.jsonPath().getList("data.offenders")).containsExactly("fields.status.type");

        Response again = declaredWith(scope, "reports", "{\"status\":{\"type\":\"choice\",\"choices\":"
            + "[{\"name\":\"open\"}]}}");
        assertThat(again.jsonPath().getLong("schema_version")).isEqualTo(3);
        assertThat(schemaRows(scopeId, "reports", "field_definition")).as("the name takes its definition again")
            .isEqualTo(2);
    }

    @Test
    void acyclic_is_added_from_its_version_and_never_removed_and_a_pairing_never_changes() {
        String scope = "declare-fixed";
        DatabaseResource.scope(scope);
        declared(scope, "people");
        declared(scope, "reports");
        declaredWith(scope, "reports", "{\"parent\":{\"type\":\"ref\",\"target\":[\"reports\"]},"
            + "\"owner\":{\"type\":\"ref\",\"target\":[\"people\"],\"inverse\":\"owned\"}}");

        Response acyclic = declaredWith(scope, "reports", "{\"parent\":{\"type\":\"ref\",\"target\":[\"reports\"],"
            + "\"acyclic\":true},\"owner\":{\"type\":\"ref\",\"target\":[\"people\"],\"inverse\":\"owned\"}}");
        assertThat(acyclic.jsonPath().getLong("schema_version")).isEqualTo(2);
        assertThat(acyclic.jsonPath().getBoolean("fields.parent.acyclic")).isTrue();
        assertThat(acyclic.jsonPath().getLong("fields.parent.acyclic_from")).as("acyclic holds from version 2")
            .isEqualTo(2);

        Response removed = declare(scope, "reports", token(acyclic), declaration("reports", null, "{\"parent\":"
            + "{\"type\":\"ref\",\"target\":[\"reports\"]},\"owner\":{\"type\":\"ref\",\"target\":[\"people\"],"
            + "\"inverse\":\"owned\"}}"));
        refusedFolder(removed, "DECLARATION_CONFLICT", 409, CALL);
        assertThat(removed.jsonPath().getList("data.offenders")).containsExactly("fields.parent.acyclic");
        for (String inverse : List.of(",\"inverse\":\"held\"", "")) {
            Response changed = declare(scope, "reports", token(acyclic), declaration("reports", null, "{\"parent\":"
                + "{\"type\":\"ref\",\"target\":[\"reports\"],\"acyclic\":true},\"owner\":{\"type\":\"ref\",\"target\":"
                + "[\"people\"]" + inverse + "}}"));
            refusedFolder(changed, "DECLARATION_CONFLICT", 409, CALL);
            assertThat(changed.jsonPath().getList("data.offenders")).containsExactly("fields.owner.inverse");
        }
        Response added = declare(scope, "reports", token(acyclic), declaration("reports", null, "{\"parent\":{\"type\":"
            + "\"ref\",\"target\":[\"reports\"],\"acyclic\":true,\"inverse\":\"children\"},\"owner\":{\"type\":"
            + "\"ref\",\"target\":[\"people\"],\"inverse\":\"owned\"}}"));
        refusedFolder(added, "DECLARATION_CONFLICT", 409, CALL);
        assertThat(added.jsonPath().getList("data.offenders")).as("a pairing is never added")
            .containsExactly("fields.parent.inverse");

        declaredWith(scope, "reports", "{}");
        Response withoutAcyclic = declare(scope, "reports", token(read(scope, "reports")), declaration("reports",
            null, "{\"parent\":{\"type\":\"ref\",\"target\":[\"reports\"]}}"));
        refusedFolder(withoutAcyclic, "DECLARATION_CONFLICT", 409, CALL);
        assertThat(withoutAcyclic.jsonPath().getList("data.offenders")).as("not even after a withdrawal")
            .containsExactly("fields.parent.acyclic");
    }

    @Test
    void the_value_checking_properties_change_freely() {
        String scope = "declare-free";
        DatabaseResource.scope(scope);
        declared(scope, "people");
        declared(scope, "teams");
        declared(scope, "reports");
        declaredWith(scope, "reports", "{\"status\":{\"type\":\"choice\",\"choices\":[{\"name\":\"open\"},{\"name\":"
            + "\"done\"}]},\"owner\":{\"type\":\"ref\",\"target\":[\"people\"]}}");

        Response changed = declaredWith(scope, "reports", "{\"status\":{\"type\":\"choice\",\"required\":true,"
            + "\"choices\":[{\"name\":\"open\"}]},\"owner\":{\"type\":\"ref\",\"target\":[\"teams\",\"default\"],"
            + "\"resolution\":true}}");

        assertThat(changed.jsonPath().getLong("schema_version")).isEqualTo(2);
        assertThat(changed.jsonPath().getBoolean("fields.status.required")).isTrue();
        assertThat(changed.jsonPath().getList("fields.status.choices.name")).containsExactly("open");
        assertThat(changed.jsonPath().getList("fields.owner.target")).containsExactly("teams", "default");
        assertThat(changed.jsonPath().getBoolean("fields.owner.resolution")).isTrue();
    }

    @Test
    void two_folders_that_pair_each_other_are_declared_one_call_each() {
        String scope = "declare-mutual";
        DatabaseResource.scope(scope);
        declared(scope, "people");
        declared(scope, "teams");

        Response people = declaredWith(scope, "people", "{\"team\":{\"type\":\"ref\",\"target\":[\"teams\"],"
            + "\"inverse\":\"members\"}}");
        Response teams = declaredWith(scope, "teams", "{\"lead\":{\"type\":\"ref\",\"target\":[\"people\"],"
            + "\"inverse\":\"leads\"}}");

        assertThat(people.jsonPath().getLong("schema_version")).isEqualTo(1);
        assertThat(teams.jsonPath().getLong("schema_version")).isEqualTo(1);
    }

    @Test
    void an_occupied_name_of_an_inverse_is_a_conflict_both_ways() {
        String scope = "declare-inverses";
        DatabaseResource.scope(scope);
        declared(scope, "people");
        declared(scope, "teams");
        declared(scope, "reports");
        declaredWith(scope, "people", "{\"written\":{\"type\":\"text\"}}");
        declaredWith(scope, "teams", "{\"lead\":{\"type\":\"ref\",\"target\":[\"people\"],\"inverse\":\"leads\"}}");

        for (Map.Entry<String, String> occupied : Map.of(
                "{\"author\":{\"type\":\"ref\",\"target\":[\"people\"],\"inverse\":\"written\"}}",
                "fields.author.inverse",
                "{\"author\":{\"type\":\"ref\",\"target\":[\"people\"],\"inverse\":\"leads\"}}",
                "fields.author.inverse",
                "{\"parent\":{\"type\":\"ref\",\"target\":[\"reports\"],\"inverse\":\"note\"},\"note\":{\"type\":"
                    + "\"text\"}}", "fields.parent.inverse").entrySet()) {
            Response refused = declare(scope, "reports", token(read(scope, "reports")), declaration("reports", null,
                occupied.getKey()));
            refusedFolder(refused, "DECLARATION_CONFLICT", 409, CALL);
            assertThat(refused.jsonPath().getList("data.offenders")).as(occupied.getKey())
                .contains(occupied.getValue());
        }
        Response foreign = declare(scope, "people", token(read(scope, "people")), declaration("people", null,
            "{\"written\":{\"type\":\"text\"},\"leads\":{\"type\":\"text\"}}"));
        refusedFolder(foreign, "DECLARATION_CONFLICT", 409, CALL);
        assertThat(foreign.jsonPath().getList("data.offenders")).as("a new field name a foreign inverse occupies")
            .containsExactly("fields.leads");
    }

    @Test
    void a_target_folder_is_declared_in_the_scope_and_open() {
        String scope = "declare-targets";
        DatabaseResource.scope(scope);
        declared(scope, "reports");
        FolderCalls.withdrawn(scope, "closed");
        String other = "declare-targets-other";
        DatabaseResource.scope(other);
        declared(other, "elsewhere");

        Response undeclared = declare(scope, "reports", token(read(scope, "reports")), declaration("reports", null,
            "{\"link\":{\"type\":\"ref\",\"target\":[\"default\",\"absent\",\"elsewhere\"]}}"));
        refusedFolder(undeclared, "VALUE_UNDECLARED", 422, CALL);
        assertThat(undeclared.jsonPath().getList("data.offenders")).as("a folder of another scope is undeclared here")
            .containsExactly("fields.link.target[1]", "fields.link.target[2]");
        Response withdrawn = declare(scope, "reports", token(read(scope, "reports")), declaration("reports", null,
            "{\"link\":{\"type\":\"ref\",\"target\":[\"closed\"]}}"));
        refusedFolder(withdrawn, "VALUE_WITHDRAWN", 422, CALL);
        assertThat(withdrawn.jsonPath().getList("data.offenders")).containsExactly("fields.link.target[0]");
    }

    @Test
    void a_folder_is_renamed_before_its_first_document_and_never_after() {
        String scope = "declare-rename";
        DatabaseResource.scope(scope);
        declared(scope, "reports");
        declared(scope, "teams");
        FolderCalls.withdrawn(scope, "closed");
        declaredWith(scope, "teams", "{\"archive\":{\"type\":\"ref\",\"target\":[\"reports\"]}}");

        for (String occupied : List.of("default", "teams", "closed")) {
            Response refused = declare(scope, "reports", token(read(scope, "reports")), declaration("reports",
                occupied, "{}"));
            refusedFolder(refused, "ADDRESS_OCCUPIED", 409, CALL);
        }
        Response renamed = declare(scope, "reports", token(read(scope, "reports")), declaration("reports", "papers",
            "{}"));
        assertThat(renamed.statusCode()).as(renamed.asString()).isEqualTo(200);
        assertThat(renamed.jsonPath().getString("folder")).isEqualTo("papers");
        assertThat(read(scope, "teams").jsonPath().getList("fields.archive.target"))
            .as("a declaration pointing to the folder names its new selector").containsExactly("papers");
        assertThat(FolderCalls.documentIn(scope, "papers", "first").statusCode()).as("create reaches the folder")
            .isEqualTo(201);
        Response old = FolderCalls.documentIn(scope, "reports", "second");
        assertThat(old.jsonPath().getString("reason")).as(old.asString()).isEqualTo("SELECTOR_UNDECLARED");

        Response after = declare(scope, "papers", token(read(scope, "papers")), declaration("papers", "minutes",
            "{}"));
        refusedFolder(after, "DECLARATION_CONFLICT", 409, CALL);
        assertThat(after.jsonPath().getList("data.offenders")).containsExactly("selector");

        DatabaseResource.asMigratorInTenant("UPDATE documents.document SET existence = 'trashed', trashed_by = '"
            + DatabaseResource.WRITER + "', trashed_at = updated_at WHERE slug = 'first' AND folder = 'papers' AND "
            + "scope_id = '" + DatabaseResource.scope(scope) + "'");
        assertThat(SectionCalls.json().body("{\"addresses\":[\"documents://" + scope + "/papers/first\"]}")
            .post(FolderCalls.admin(scope) + "/trash:empty").statusCode()).isEqualTo(200);
        Response emptied = declare(scope, "papers", token(read(scope, "papers")), declaration("papers", "minutes",
            "{}"));
        refusedFolder(emptied, "DECLARATION_CONFLICT", 409, CALL);
        assertThat(emptied.jsonPath().getList("data.offenders")).as("even once the folder is empty again")
            .containsExactly("selector");
    }

    @Test
    void the_conflict_token_is_required_and_current() {
        String scope = "declare-token";
        DatabaseResource.scope(scope);
        String created = declared(scope, "reports");
        Response first = declare(scope, "reports", created, declaration("reports", null, NOTE));

        refusedFolder(declare(scope, "reports", null, declaration("reports", null, NOTE)), "CONFLICT_TOKEN_MISSING",
            428, CALL);
        Response stale = declare(scope, "reports", created, declaration("reports", null, "{}"));
        refusedFolder(stale, "CONFLICT_TOKEN_STALE", 412, CALL);
        assertThat(stale.jsonPath().getLong("data.fields.schema_version")).as("the version in force").isEqualTo(1);
        assertThat(stale.jsonPath().getString("data.conflict_token")).isEqualTo(token(first));
        assertThat(declare(scope, "reports", token(first), declaration("reports", null, "{}")).statusCode())
            .isEqualTo(200);
    }

    @Test
    void two_declarations_with_one_token_at_the_same_moment_end_with_one_version() throws Exception {
        String scope = "declare-race";
        String scopeId = DatabaseResource.scope(scope);
        for (int round = 0; round < ROUNDS; round++) {
            String folder = "race-" + round;
            String token = declared(scope, folder);
            List<Response> answers = together(
                () -> declare(scope, folder, token, declaration(folder, null, "{\"a\":{\"type\":\"text\"}}")),
                () -> declare(scope, folder, token, declaration(folder, null, "{\"b\":{\"type\":\"text\"}}")));

            assertThat(answers.get(0).statusCode()).as(describe(answers)).isEqualTo(200);
            assertThat(answers.get(1).statusCode()).as(describe(answers)).isEqualTo(412);
            assertThat(answers.get(1).jsonPath().getString("reason")).isEqualTo("CONFLICT_TOKEN_STALE");
            assertThat(answers.get(1).jsonPath().getLong("data.fields.schema_version")).as(describe(answers))
                .isEqualTo(1);
            assertThat(schemaRows(scopeId, folder, "schema_version")).as("one version").isEqualTo(1);
        }
    }

    @Test
    void two_renames_onto_one_selector_at_the_same_moment_end_with_one_folder_of_it() throws Exception {
        String scope = "declare-rename-race";
        String scopeId = DatabaseResource.scope(scope);
        for (int round = 0; round < ROUNDS; round++) {
            String one = "one-" + round;
            String other = "other-" + round;
            String target = "taken-" + round;
            String oneToken = declared(scope, one);
            String otherToken = declared(scope, other);
            List<Response> answers = together(
                () -> declare(scope, one, oneToken, declaration(one, target, "{}")),
                () -> declare(scope, other, otherToken, declaration(other, target, "{}")));

            assertThat(answers.get(0).statusCode()).as(describe(answers)).isEqualTo(200);
            assertThat(answers.get(1).statusCode()).as(describe(answers)).isEqualTo(409);
            assertThat(answers.get(1).jsonPath().getString("reason")).isEqualTo("ADDRESS_OCCUPIED");
            assertThat(FolderCalls.rows(scopeId, target)).as("one folder of the selector").isEqualTo(1);
        }
    }

    @Test
    void the_declarations_of_two_scopes_with_the_same_names_stay_apart_and_rows_of_another_tenant_stay_unread() {
        String one = "declare-apart-one";
        String two = "declare-apart-two";
        for (String scope : List.of(one, two)) {
            DatabaseResource.scope(scope);
            declared(scope, "people");
            declared(scope, "reports");
        }
        declaredWith(one, "people", "{\"written\":{\"type\":\"text\"}}");
        String otherScope = DatabaseResource.scope(DatabaseResource.OTHER_TENANT, "declare-apart-one");
        FolderCalls.seeded(DatabaseResource.OTHER_TENANT, otherScope, "people", false, "2026-12-24T06:00:00Z");
        FolderCalls.seededField(DatabaseResource.OTHER_TENANT, otherScope, "people", "written");
        try {
            apart(one, two, otherScope);
        } finally {
            DatabaseResource.execute("DELETE FROM documents.field_definition WHERE scope_id = '" + otherScope + "'",
                "DELETE FROM documents.schema_version WHERE scope_id = '" + otherScope + "'",
                "DELETE FROM documents.folder WHERE scope_id = '" + otherScope + "'");
        }
    }

    /**
     * That the declarations of the scopes {@code one} and {@code two} of the
     * bound tenant stay apart -- a field of one occupies no name of an inverse
     * in the other --, and that the folder of the same name with a field of the
     * same name in the scope {@code otherScope} of the other tenant is read by
     * no call. The rows of the other tenant lie in a scope of their own, so
     * this shows the separation by scope; that a session of one tenant reads
     * no row of the schema versions of another, the scope aside, is the guard
     * {@code schema.SchemaVersionGuardIT} with its red state.
     */
    private static void apart(String one, String two, String otherScope) {
        Response free = declaredWith(two, "reports", "{\"author\":{\"type\":\"ref\",\"target\":[\"people\"],"
            + "\"inverse\":\"written\"}}");
        assertThat(free.jsonPath().getLong("schema_version")).as("a field of another scope occupies no name here")
            .isEqualTo(1);
        assertThat(read(two, "people").jsonPath().getMap("$")).as("nothing of the other scope is read here")
            .doesNotContainKey("schema_version");
        Response otherWay = declaredWith(one, "reports", "{\"author\":{\"type\":\"ref\",\"target\":[\"people\"]}}");
        assertThat(otherWay.jsonPath().getLong("schema_version")).isEqualTo(1);
        assertThat(DatabaseResource.asRuntime(DatabaseResource.TENANT, DatabaseResource.WRITER, "SELECT count(*) FROM "
            + "folder WHERE scope_id = '" + otherScope + "'")).as("no row of the other tenant is read").isZero();
    }

    /** The answers of the two calls, released together, the success first. */
    private static List<Response> together(Supplier<Response> one, Supplier<Response> other) throws Exception {
        CyclicBarrier start = new CyclicBarrier(2);
        List<Future<Response>> running = new ArrayList<>();
        for (Supplier<Response> call : List.of(one, other)) {
            running.add(CALLERS.submit(() -> {
                start.await(10, TimeUnit.SECONDS);
                return call.get();
            }));
        }
        List<Response> answers = new ArrayList<>();
        for (Future<Response> answer : running) {
            answers.add(answer.get(30, TimeUnit.SECONDS));
        }
        answers.sort(Comparator.comparingInt(Response::statusCode));
        return answers;
    }

    private static String describe(List<Response> answers) {
        return answers.get(0).statusCode() + " " + answers.get(0).asString() + " / " + answers.get(1).statusCode()
            + " " + answers.get(1).asString();
    }
}
