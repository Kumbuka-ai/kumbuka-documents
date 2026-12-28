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
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The values of the declared fields on create, edit, read and the emptying of
 * the trash, against the real database under the runtime role (REA-0002 S3,
 * S4; DEC-0060 C3, C4): a document carries the schema version in force of its
 * folder at its creation and is checked against it after a later version
 * stands; a document of default or of a folder without a schema version
 * carries none; a change of a value moves the version and the token, a write
 * of what stands moves nothing; {@code null} removes a value, of a required
 * field it is refused; a list is written as a whole; an emptied document
 * leaves no row of its values; the bounds against overload; and the
 * idempotency key of a create holds its values. The numbers, codes and paths
 * are the order's literals.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
@OidcSecurity(claims = @Claim(key = "azp", value = WithoutRealm.CONSOLE))
class DocumentValuesIT {

    private static final String CHOICES = "[{\"name\":\"open\"},{\"name\":\"done\"},{\"name\":\"parked\"}]";
    private static final String VERSION_2 = "{\"status\":{\"type\":\"choice\",\"required\":true,\"choices\":"
        + CHOICES + "},\"labels\":{\"type\":\"text\",\"many\":true},\"note\":{\"type\":\"text\"}}";
    private static final String VERSION_3 = "{\"status\":{\"type\":\"choice\",\"required\":true,\"choices\":"
        + "[{\"name\":\"open\"},{\"name\":\"done\"}]},\"labels\":{\"type\":\"text\",\"many\":true},"
        + "\"note\":{\"type\":\"text\"},\"only3\":{\"type\":\"text\"}}";

    @Test
    void a_document_carries_the_version_in_force_at_its_creation_and_is_checked_against_it_after_a_later_one() {
        String scope = "values-versions";
        DatabaseResource.scope(scope);
        ValueCalls.declared(scope, "reports", "{\"note\":{\"type\":\"text\"}}");
        assertThat(ValueCalls.declared(scope, "reports", VERSION_2)).as("the second declaration").isEqualTo(2);

        MoveCalls.Answer created = ValueCalls.created(Surface.REST, scope, "reports", "q4", "{\"status\":\"open\"}");
        assertThat(created.body().getLong("fields.schema_version")).as(created.raw()).isEqualTo(2);
        assertThat(ValueCalls.declared(scope, "reports", VERSION_3)).as("the third declaration").isEqualTo(3);

        MoveCalls.Answer parked = ValueCalls.edit(Surface.REST, scope, "reports", "q4", ValueCalls.token(created),
            null, "{\"status\":\"parked\"}");
        assertThat(parked.refused()).as("a value version 3 no longer allows is checked against 2: "
            + parked.raw()).isFalse();
        assertThat(parked.body().getString("fields.values.status")).isEqualTo("parked");
        assertThat(parked.body().getLong("fields.schema_version")).as("no call changes the version").isEqualTo(2);
        MoveCalls.Answer only3 = ValueCalls.edit(Surface.MCP, scope, "reports", "q4", ValueCalls.token(parked), null,
            "{\"only3\":\"x\"}");
        ValueCalls.unknown(Surface.MCP, only3, List.of("values.status", "values.labels", "values.note"), "only3");

        MoveCalls.Answer later = ValueCalls.created(Surface.MCP, scope, "reports", "q1", "{\"status\":\"open\"}");
        assertThat(later.body().getLong("fields.schema_version")).as("a document laid down now carries 3")
            .isEqualTo(3);
        ValueCalls.refused(Surface.REST, ValueCalls.create(Surface.REST, scope, "reports", "q2",
            "{\"status\":\"parked\"}"), "VALUE_UNDECLARED", 422, List.of("values.status"));
        Response listed = given().queryParam("target", "document").queryParam("select", "*")
            .get("/api/" + scope + "/reports");
        assertThat(listed.statusCode()).as(listed.asString()).isEqualTo(200);
        List<Map<String, Object>> objects = listed.jsonPath().getList("objects.fields");
        assertThat(objects).as("no object of a query carries the schema version or the values of a document that "
            + "carries them: " + listed.asString()).hasSize(2)
            .allSatisfy(fields -> assertThat(fields).doesNotContainKeys("schema_version", "values"));
        assertThat(DatabaseResource.asRuntime(DatabaseResource.TENANT, DatabaseResource.WRITER, "SELECT count(*) FROM "
            + "document d JOIN schema_version v ON v.id = d.schema_version_id WHERE d.slug = 'q4' AND v.number = 2 "
            + "AND d.scope_id = v.scope_id")).as("the store holds version 2 on q4").isEqualTo(1);
    }

    @Test
    void a_document_of_default_and_of_a_folder_without_a_schema_version_carries_none() {
        String scope = "values-none";
        DatabaseResource.scope(scope);
        FolderCalls.declared(scope, "bare");
        for (String folder : List.of("default", "bare")) {
            for (Surface surface : Surface.values()) {
                MoveCalls.Answer created = ValueCalls.created(surface, scope, folder, folder + "-" + surface.name()
                    .toLowerCase(), null);
                assertThat(created.body().getMap("fields")).as(created.raw()).doesNotContainKey("schema_version");
                assertThat(created.body().getMap("fields.values")).isEmpty();
                MoveCalls.Answer read = ValueCalls.read(surface, scope, folder, folder + "-" + surface.name()
                    .toLowerCase());
                assertThat(read.body().getMap("fields")).doesNotContainKey("schema_version");
                assertThat(read.body().getMap("fields.values")).isEmpty();
            }
        }
        assertThat(DatabaseResource.countPastPolicies("SELECT count(*) FROM documents.document d JOIN "
            + "platform.scope s ON s.id = d.scope_id WHERE s.slug = '" + scope + "' AND d.schema_version_id IS NOT "
            + "NULL")).isZero();
    }

    @Test
    void a_changed_value_moves_version_and_token_and_a_value_that_stands_moves_nothing() {
        String scope = "values-moves";
        String scopeId = DatabaseResource.scope(scope);
        ValueCalls.declared(scope, "reports", VERSION_2);
        for (Surface surface : Surface.values()) {
            String slug = "moves-" + surface.name().toLowerCase();
            MoveCalls.Answer created = ValueCalls.created(surface, scope, "reports", slug,
                "{\"status\":\"open\",\"labels\":[\"a\",\"b\"]}");
            MoveCalls.Answer same = ValueCalls.edit(surface, scope, "reports", slug, ValueCalls.token(created), null,
                "{\"status\":\"open\",\"labels\":[\"a\",\"b\"]}");
            assertThat(same.refused()).as(same.raw()).isFalse();
            assertThat(same.body().getLong("fields.version")).as("values that stand change nothing").isEqualTo(1);
            assertThat(ValueCalls.token(same)).isEqualTo(ValueCalls.token(created));

            MoveCalls.Answer changed = ValueCalls.edit(surface, scope, "reports", slug, ValueCalls.token(same), null,
                "{\"labels\":[\"c\"]}");
            assertThat(changed.body().getLong("fields.version")).as(changed.raw()).isEqualTo(2);
            assertThat(Instant.parse(ValueCalls.token(changed))).isAfter(Instant.parse(ValueCalls.token(same)));
            assertThat(changed.body().getString("fields.updated_at")).isEqualTo(ValueCalls.token(changed));
            assertThat(changed.body().getList("fields.values.labels")).as("the list written as a whole")
                .containsExactly("c");
            assertThat(changed.body().getString("fields.values.status")).as("a field left out stays")
                .isEqualTo("open");
            assertThat(ValueCalls.rows(scopeId, "reports", slug, "field_value_item")).as("open and c").isEqualTo(2);

            MoveCalls.Answer removed = ValueCalls.edit(surface, scope, "reports", slug, ValueCalls.token(changed), null,
                "{\"labels\":null}");
            assertThat(removed.body().getMap("fields.values")).as("null removed the value: " + removed.raw())
                .doesNotContainKey("labels");
            assertThat(removed.body().getLong("fields.version")).isEqualTo(3);
            MoveCalls.Answer required = ValueCalls.edit(surface, scope, "reports", slug, ValueCalls.token(removed),
                null, "{\"status\":null}");
            ValueCalls.refused(surface, required, "ARGUMENT_MISSING", 400, List.of("values.status"));
            assertThat(ValueCalls.read(surface, scope, "reports", slug).body().getString("fields.values.status"))
                .as("nothing written").isEqualTo("open");
        }
    }

    @Test
    void an_emptied_document_leaves_no_row_of_its_values() {
        String scope = "values-empty";
        String scopeId = DatabaseResource.scope(scope);
        ValueCalls.declared(scope, "reports", VERSION_2);
        MoveCalls.Answer created = ValueCalls.created(Surface.REST, scope, "reports", "gone",
            "{\"status\":\"open\",\"labels\":[\"a\",\"b\"],\"note\":\"n\"}");
        assertThat(ValueCalls.rows(scopeId, "reports", "gone", "field_value")).isEqualTo(3);
        assertThat(ValueCalls.rows(scopeId, "reports", "gone", "field_value_item")).isEqualTo(4);
        String documentId = DatabaseResource.textAsRuntime(DatabaseResource.TENANT, DatabaseResource.WRITER,
            "SELECT id::text FROM document WHERE scope_id = '" + scopeId + "' AND slug = 'gone'");

        Response trashed = given().header("If-Match", "\"" + ValueCalls.token(created) + "\"")
            .post("/api/" + scope + "/reports/gone:trash");
        assertThat(trashed.statusCode()).as(trashed.asString()).isEqualTo(200);
        Response emptied = given().contentType("application/json").body("{\"addresses\":[\""
            + ValueCalls.address(scope, "reports", "gone") + "\"]}").post("/api/" + scope + "/admin/trash:empty");
        assertThat(emptied.statusCode()).as(emptied.asString()).isEqualTo(200);

        assertThat(DatabaseResource.countPastPolicies("SELECT count(*) FROM documents.field_value WHERE document_id = '"
            + documentId + "'")).as("no value of the emptied document, counted as the superuser past every policy")
            .isZero();
        assertThat(DatabaseResource.countPastPolicies("SELECT count(*) FROM documents.field_value_item i JOIN "
            + "documents.field_value v ON v.id = i.field_value_id WHERE v.document_id = '" + documentId + "'"))
            .isZero();
        assertThat(DatabaseResource.countPastPolicies("SELECT count(*) FROM documents.field_value_item WHERE "
            + "scope_id = '" + scopeId + "'")).as("no element left in the scope").isZero();
    }

    @Test
    void at_most_200_fields_and_1000_elements_a_list_are_taken_in_one_call() {
        String scope = "values-bounds";
        DatabaseResource.scope(scope);
        ValueCalls.declared(scope, "reports", VERSION_2);
        StringBuilder fields = new StringBuilder("{\"status\":\"open\"");
        for (int n = 1; n <= 200; n++) {
            fields.append(",\"f").append(n).append("\":1");
        }
        fields.append("}");
        for (Surface surface : Surface.values()) {
            ValueCalls.refused(surface, ValueCalls.create(surface, scope, "reports", "bounds", fields.toString()),
                "ARGUMENT_INVALID", 400, List.of("values"));
            StringBuilder labels = new StringBuilder("{\"status\":\"open\",\"labels\":[");
            for (int n = 0; n < 1001; n++) {
                labels.append(n == 0 ? "" : ",").append("\"l").append(n).append('"');
            }
            labels.append("]}");
            ValueCalls.refused(surface, ValueCalls.create(surface, scope, "reports", "bounds", labels.toString()),
                "ARGUMENT_INVALID", 400, List.of("values.labels"));
        }
        StringBuilder thousand = new StringBuilder("{\"status\":\"open\",\"labels\":[");
        for (int n = 0; n < 1000; n++) {
            thousand.append(n == 0 ? "" : ",").append("\"l").append(n).append('"');
        }
        thousand.append("]}");
        MoveCalls.Answer taken = ValueCalls.created(Surface.REST, scope, "reports", "thousand", thousand.toString());
        assertThat(taken.body().getList("fields.values.labels")).hasSize(1000);
    }

    @Test
    void a_repeated_idempotency_key_of_a_create_holds_its_values() {
        String scope = "values-keys";
        DatabaseResource.scope(scope);
        ValueCalls.declared(scope, "reports", VERSION_2);
        for (Surface surface : Surface.values()) {
            String key = "values-key-" + surface.name().toLowerCase();
            String slug = "keyed-" + surface.name().toLowerCase();
            MoveCalls.Answer first = ValueCalls.create(surface, scope, "reports", slug,
                "{\"status\":\"open\",\"note\":\"first\"}", key);
            assertThat(first.refused()).as(first.raw()).isFalse();
            MoveCalls.Answer repeated = ValueCalls.create(surface, scope, "reports", slug,
                "{\"note\":\"first\",\"status\":\"open\"}", key);
            assertThat(repeated.refused()).as("the same values in another order are the same call: "
                + repeated.raw()).isFalse();
            assertThat(repeated.body().getMap("fields.values")).isEqualTo(Map.of("status", "open", "note", "first"));
            MoveCalls.refused(surface, ValueCalls.create(surface, scope, "reports", slug,
                "{\"status\":\"open\",\"note\":\"other\"}", key), "IDEMPOTENCY_KEY_REUSED", 409);
        }
    }
}
