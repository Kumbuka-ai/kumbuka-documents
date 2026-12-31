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
import ai.kumbuka.documents.domain.Filter;
import ai.kumbuka.documents.domain.PageRequest;
import ai.kumbuka.documents.domain.QueryModel;
import ai.kumbuka.documents.domain.SortKey;
import ai.kumbuka.documents.platform.CallerPermissions;
import ai.kumbuka.documents.repository.DocumentRepository;
import ai.kumbuka.documents.repository.FilterClause;
import ai.kumbuka.documents.repository.SchemaRepository;
import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import io.restassured.path.json.JsonPath;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static ai.kumbuka.documents.DatabaseResource.OTHER_ID;
import static ai.kumbuka.documents.DatabaseResource.OTHER_MEMBER;
import static ai.kumbuka.documents.DatabaseResource.OTHER_TENANT;
import static ai.kumbuka.documents.DatabaseResource.TENANT;
import static ai.kumbuka.documents.DatabaseResource.WRITER;
import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The guard of the separation of the values of declared fields between the
 * scopes and the tenants (V10; REA-0002 S3), observed red on every build. Two
 * scopes of the tenant declare the same folder with the same field name, one
 * as a text and one as a number, and hold a document of the same name; a
 * third copy of the three names lies in a scope of another tenant. The values
 * of one scope are neither read nor written through the other, and the check
 * of a write in one scope sees the schema version of its own folder alone.
 * The walls, each observed red: the row level security of the element, which
 * keeps the other tenant's row out of a session of the tenant; and the
 * composite key and the trigger of the applicable schema, which keep a value
 * of one scope off the document of another -- without both, the database lays
 * it down, and the read of the scope, which binds its own scope in its
 * statement, still does not show it. The same holds for the owner section
 * (REA-0002 S3): a value of a section of one scope is neither read nor written
 * through another scope or another tenant, the check of a write of a section
 * sees the schema version of its own folder alone, and a raise reads the
 * version in force of its own folder, never that of the folder of the same
 * selector in another scope. Its walls, each observed red: the row level
 * security of the value, which keeps the value of a section of the other
 * tenant out of a session of the tenant; and the composite key of the section
 * and the trigger of the applicable schema, which keep a value of one scope
 * off the section of another. The filter of query by values holds the same
 * separation: in a scope, {@code values/note} and, for the target
 * {@code section}, {@code document/values/note} take no document and no
 * section by a value of another scope or of another tenant with the same
 * folder, field and value names. Each subquery of the filter binds the scope
 * read, the owner and the field definition the service resolved
 * (FilterClauseValuesTest holds the form); the binding to the scope is
 * observed red here, on the page of documents: a value planted past the
 * composite keys and the trigger -- of another scope, on a document of the
 * scope read, under its field definition -- is taken by no page while that
 * binding stands, and is taken by the page of the same filter whose
 * statement has the binding to the scope taken out, read by the repository
 * under the runtime role; then the plant is removed and the walls restored.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
@OidcSecurity(claims = @Claim(key = "azp", value = WithoutRealm.CONSOLE))
class FieldValueSeparationGuardIT {

    private static final String A = "guard-values-a";
    private static final String B = "guard-values-b";
    private static final String C = "guard-values-c";
    private static final String D = "guard-values-d";
    private static final String E = "guard-values-e";
    private static final String F = "guard-values-f";

    @Inject
    DocumentRepository documents;

    @Inject
    SchemaRepository schemas;

    @AfterEach
    void clear() {
        clearOtherTenant();
    }

    @Test
    void the_values_of_one_scope_and_one_tenant_stay_out_of_every_other() {
        String scopeA = DatabaseResource.scope(A);
        String scopeB = DatabaseResource.scope(B);
        declare(A, "{\"note\":{\"type\":\"text\"}}");
        declare(B, "{\"note\":{\"type\":\"number\"}}");
        seedOtherTenant();

        Response inA = create(A, "{\"note\":\"of scope a\"}");
        assertThat(inA.statusCode()).as(inA.asString()).isEqualTo(201);
        Response textInB = create(B, "{\"note\":\"of scope a\"}");
        assertThat(textInB.jsonPath().getString("reason"))
            .as("the check in B sees the version of B, whose note is a number: " + textInB.asString())
            .isEqualTo("ARGUMENT_INVALID");
        Response inB = create(B, "{\"note\":2}");
        assertThat(inB.statusCode()).as(inB.asString()).isEqualTo(201);

        Response edited = given().contentType("application/json").header("If-Match", "\""
            + inA.jsonPath().getString("conflict_token") + "\"").body("{\"values\":{\"note\":\"changed in a\"}}")
            .patch("/api/" + A + "/reports/q4");
        assertThat(edited.statusCode()).as(edited.asString()).isEqualTo(200);
        assertThat(read(A).getString("fields.values.note")).isEqualTo("changed in a");
        assertThat(read(B).getInt("fields.values.note")).as("the edit in A wrote nothing in B").isEqualTo(2);
        assertThat(read(A).getString("fields.values.note")).as("nor does A read the other tenant's value")
            .doesNotContain("other tenant");

        String elements = "SELECT count(*) FROM field_value_item WHERE tenant_id = '" + OTHER_TENANT + "'";
        assertThat(DatabaseResource.asRuntime(OTHER_TENANT, OTHER_MEMBER, elements))
            .as("the element of the other tenant stands, in its own session").isEqualTo(1);
        assertThat(DatabaseResource.asRuntime(TENANT, WRITER, elements)).as("a session of the tenant reads none")
            .isZero();
        DatabaseResource.asMigrator("ALTER TABLE documents.field_value_item DISABLE ROW LEVEL SECURITY");
        try {
            assertThat(DatabaseResource.asRuntime(TENANT, WRITER, elements))
                .as("RED STATE: without row level security a session of the tenant reads the element of the other "
                    + "tenant").isEqualTo(1);
        } finally {
            DatabaseResource.asMigrator("ALTER TABLE documents.field_value_item ENABLE ROW LEVEL SECURITY");
        }
        assertThat(DatabaseResource.asRuntime(TENANT, WRITER, elements)).as("the policy is back in force").isZero();

        String documentA = "(SELECT id FROM documents.document WHERE scope_id = '" + scopeA + "' AND slug = 'q4')";
        String noteB = "(SELECT d.id FROM documents.field_definition d JOIN documents.folder f ON f.id = d.folder_id "
            + "WHERE f.scope_id = '" + scopeB + "' AND d.name = 'note')";
        String strayed = "INSERT INTO documents.field_value (id, tenant_id, scope_id, document_id, section_id, "
            + "field_definition_id) SELECT gen_random_uuid(), '" + TENANT + "', '" + scopeB + "', " + documentA
            + ", NULL, " + noteB;
        assertThat(refusal(strayed)).as("the composite key refuses a value of B on the document of A first")
            .contains("fk_field_value_document_scope");
        DatabaseResource.asMigrator("ALTER TABLE documents.field_value DROP CONSTRAINT fk_field_value_document_scope");
        try {
            assertThat(refusal(strayed)).as("without the key, the trigger of the applicable schema refuses it")
                .contains("a field value belongs to a member of the schema version its owner carries");
            DatabaseResource.asMigrator("DROP TRIGGER field_value_applicable ON documents.field_value");
            try {
                DatabaseResource.execute(strayed);
                assertThat(DatabaseResource.countPastPolicies("SELECT count(*) FROM documents.field_value WHERE "
                    + "scope_id = '" + scopeB + "' AND document_id = " + documentA))
                    .as("RED STATE: without the key and the trigger the database lays a value of B down on the "
                        + "document of A").isEqualTo(1);
                assertThat(read(A).getString("fields.values.note"))
                    .as("the read of A binds its scope in its statement and still shows its own value alone")
                    .isEqualTo("changed in a");
            } finally {
                DatabaseResource.execute("DELETE FROM documents.field_value WHERE scope_id = '" + scopeB
                    + "' AND document_id = " + documentA);
                DatabaseResource.asMigrator("CREATE TRIGGER field_value_applicable AFTER INSERT ON "
                    + "documents.field_value FOR EACH ROW EXECUTE FUNCTION documents.field_value_applicable()");
            }
        } finally {
            DatabaseResource.asMigrator("ALTER TABLE documents.field_value ADD CONSTRAINT "
                + "fk_field_value_document_scope FOREIGN KEY (document_id, scope_id) REFERENCES documents.document "
                + "(id, scope_id) ON DELETE CASCADE");
        }
        assertThat(refusal(strayed)).as("the key is back in force").contains("fk_field_value_document_scope");
    }

    @Test
    void the_values_of_a_section_stay_in_its_scope_and_tenant_and_a_raise_reads_the_version_of_its_own_folder() {
        String scopeC = DatabaseResource.scope(C);
        String scopeD = DatabaseResource.scope(D);
        declare(C, "{\"note\":{\"type\":\"text\"}}");
        declare(D, "{\"note\":{\"type\":\"number\"}}");
        seedOtherTenant();
        seedOtherTenantSection();

        Response inC = create(C, "s4", "{}");
        assertThat(inC.statusCode()).as(inC.asString()).isEqualTo(201);
        Response inD = create(D, "s4", "{}");
        assertThat(inD.statusCode()).as(inD.asString()).isEqualTo(201);
        Response sectionC = write(C, null, "{\"note\":\"of scope c\"}");
        assertThat(sectionC.statusCode()).as(sectionC.asString()).isEqualTo(201);
        Response textInD = write(D, null, "{\"note\":\"of scope c\"}");
        assertThat(textInD.jsonPath().getString("reason"))
            .as("the check of a section in D sees the version of D, whose note is a number: " + textInD.asString())
            .isEqualTo("ARGUMENT_INVALID");
        Response sectionD = write(D, null, "{\"note\":2}");
        assertThat(sectionD.statusCode()).as(sectionD.asString()).isEqualTo(201);
        Response changed = write(C, sectionC.jsonPath().getString("conflict_token"), "{\"note\":\"changed in c\"}");
        assertThat(changed.statusCode()).as(changed.asString()).isEqualTo(200);
        assertThat(readSection(C).getString("fields.values.note")).isEqualTo("changed in c");
        assertThat(readSection(D).getInt("fields.values.note")).as("the write in C wrote nothing in D").isEqualTo(2);

        Response foreign = given().contentType("application/json").body("{\"values\":{\"note\":\"stray\"}}")
            .put("/api/" + DatabaseResource.OTHER + "/reports/q4/intro");
        assertThat(foreign.statusCode()).as("the section of the other tenant is not written: " + foreign.asString())
            .isEqualTo(404);
        Response foreignRead = given().queryParam("include", "meta").get("/api/" + DatabaseResource.OTHER
            + "/reports/q4/intro");
        assertThat(foreignRead.statusCode()).as("nor read").isEqualTo(404);
        assertThat(DatabaseResource.countPastPolicies("SELECT count(*) FROM documents.field_value_item WHERE "
            + "tenant_id = '" + OTHER_TENANT + "' AND value = 'of the other tenant section'"))
            .as("the value of the section of the other tenant stands as it was").isEqualTo(1);

        String sectionValues = "SELECT count(*) FROM field_value WHERE tenant_id = '" + OTHER_TENANT
            + "' AND section_id IS NOT NULL";
        assertThat(DatabaseResource.asRuntime(OTHER_TENANT, OTHER_MEMBER, sectionValues))
            .as("the value of the section of the other tenant stands, in its own session").isEqualTo(1);
        assertThat(DatabaseResource.asRuntime(TENANT, WRITER, sectionValues)).as("a session of the tenant reads none")
            .isZero();
        DatabaseResource.asMigrator("ALTER TABLE documents.field_value DISABLE ROW LEVEL SECURITY");
        try {
            assertThat(DatabaseResource.asRuntime(TENANT, WRITER, sectionValues))
                .as("RED STATE: without row level security a session of the tenant reads the value of the section "
                    + "of the other tenant").isEqualTo(1);
        } finally {
            DatabaseResource.asMigrator("ALTER TABLE documents.field_value ENABLE ROW LEVEL SECURITY");
        }
        assertThat(DatabaseResource.asRuntime(TENANT, WRITER, sectionValues)).as("the policy is back in force")
            .isZero();

        String section = "(SELECT s.id FROM documents.section s JOIN documents.document d ON d.id = s.document_id "
            + "WHERE d.scope_id = '" + scopeC + "' AND d.slug = 's4' AND s.slug = 'intro')";
        String noteD = "(SELECT d.id FROM documents.field_definition d JOIN documents.folder f ON f.id = d.folder_id "
            + "WHERE f.scope_id = '" + scopeD + "' AND d.name = 'note')";
        String strayed = "INSERT INTO documents.field_value (id, tenant_id, scope_id, document_id, section_id, "
            + "field_definition_id) SELECT gen_random_uuid(), '" + TENANT + "', '" + scopeD + "', NULL, " + section
            + ", " + noteD;
        assertThat(refusal(strayed)).as("the composite key refuses a value of D on the section of C first")
            .contains("fk_field_value_section_scope");
        DatabaseResource.asMigrator("ALTER TABLE documents.field_value DROP CONSTRAINT fk_field_value_section_scope");
        try {
            assertThat(refusal(strayed)).as("without the key, the trigger of the applicable schema refuses it")
                .contains("a field value belongs to a member of the schema version its owner carries");
            DatabaseResource.asMigrator("DROP TRIGGER field_value_applicable ON documents.field_value");
            try {
                DatabaseResource.execute(strayed);
                assertThat(DatabaseResource.countPastPolicies("SELECT count(*) FROM documents.field_value WHERE "
                    + "scope_id = '" + scopeD + "' AND section_id = " + section))
                    .as("RED STATE: without the key and the trigger the database lays a value of D down on the "
                        + "section of C").isEqualTo(1);
                assertThat(readSection(C).getString("fields.values.note"))
                    .as("the read of the section in C binds its scope in its statement and shows its own value alone")
                    .isEqualTo("changed in c");
            } finally {
                DatabaseResource.execute("DELETE FROM documents.field_value WHERE scope_id = '" + scopeD
                    + "' AND section_id = " + section);
                DatabaseResource.asMigrator("CREATE TRIGGER field_value_applicable AFTER INSERT ON "
                    + "documents.field_value FOR EACH ROW EXECUTE FUNCTION documents.field_value_applicable()");
            }
        } finally {
            DatabaseResource.asMigrator("ALTER TABLE documents.field_value ADD CONSTRAINT "
                + "fk_field_value_section_scope FOREIGN KEY (section_id, scope_id) REFERENCES documents.section "
                + "(id, scope_id) ON DELETE CASCADE");
        }
        assertThat(refusal(strayed)).as("the key is back in force").contains("fk_field_value_section_scope");

        declare(D, "{\"note\":{\"type\":\"number\"},\"more\":{\"type\":\"text\"}}");
        String token = given().queryParam("include", "meta").get("/api/" + C + "/reports/s4").jsonPath()
            .getString("conflict_token");
        Response raised = given().header("If-Match", "\"" + token + "\"").post("/api/" + C + "/reports/s4:raise");
        assertThat(raised.statusCode()).as("the raise in C reads the version in force of the folder of C, which "
            + "the document carries, and never version 2 of the folder of D: " + raised.asString()).isEqualTo(409);
        assertThat(raised.jsonPath().getString("reason")).isEqualTo("TRANSITION_REFUSED");
    }

    @Test
    void the_filter_by_values_takes_nothing_of_another_scope_or_tenant_and_its_binding_to_the_scope_is_its_wall() {
        String scopeE = DatabaseResource.scope(E);
        String scopeF = DatabaseResource.scope(F);
        declare(E, "{\"note\":{\"type\":\"text\"}}");
        declare(F, "{\"note\":{\"type\":\"text\"}}");
        seedOtherTenant();
        seedOtherTenantSection();
        assertThat(create(E, "{\"note\":\"of the other tenant\"}").statusCode()).isEqualTo(201);
        assertThat(create(E, "s4", "{\"note\":\"of the other tenant\"}").statusCode()).isEqualTo(201);
        assertThat(create(E, "bare", "{}").statusCode()).as("a document of e without a value").isEqualTo(201);
        assertThat(create(F, "{\"note\":\"of scope f\"}").statusCode()).isEqualTo(201);
        assertThat(write(E, null, "{\"note\":\"of scope e\"}").statusCode()).isEqualTo(201);

        assertThat(slugs(E, "document", "values/note eq 'of scope f'")).as("no value of scope f").isEmpty();
        assertThat(slugs(E, "document", "values/note eq 'of the other tenant'"))
            .as("the documents of e by their own value, the same as that of the other tenant")
            .containsExactly("q4", "s4");
        assertThat(slugs(F, "document", "values/note eq 'of the other tenant'")).as("in f, none").isEmpty();
        assertThat(slugs(E, "section", "values/note eq 'of the other tenant section'")).as("no section value of the "
            + "other tenant").isEmpty();
        assertThat(slugs(F, "section", "document/values/note eq 'of the other tenant'"))
            .as("nor, under document/, a value of a document of e or of the other tenant").isEmpty();
        assertThat(slugs(E, "section", "document/values/note eq 'of the other tenant'")).as("the section of e by "
            + "the value of its own document").containsExactly("intro");

        String documentE = "(SELECT id FROM documents.document WHERE scope_id = '" + scopeE + "' AND slug = 'bare')";
        String noteE = "(SELECT d.id FROM documents.field_definition d JOIN documents.folder f ON f.id = d.folder_id "
            + "WHERE f.scope_id = '" + scopeE + "' AND d.name = 'note')";
        String planted = "(SELECT id FROM documents.field_value WHERE scope_id = '" + scopeF + "' AND document_id = "
            + documentE + ")";
        DatabaseResource.asMigrator("ALTER TABLE documents.field_value DROP CONSTRAINT fk_field_value_document_scope",
            "ALTER TABLE documents.field_value DROP CONSTRAINT fk_field_value_field_definition_scope",
            "DROP TRIGGER field_value_applicable ON documents.field_value");
        try {
            DatabaseResource.execute("INSERT INTO documents.field_value (id, tenant_id, scope_id, document_id, "
                    + "section_id, field_definition_id) SELECT gen_random_uuid(), '" + TENANT + "', '" + scopeF + "', "
                    + documentE + ", NULL, " + noteE,
                "INSERT INTO documents.field_value_item (id, tenant_id, scope_id, field_value_id, position, value) "
                    + "SELECT gen_random_uuid(), '" + TENANT + "', '" + scopeF + "', " + planted + ", 0, 'planted'");
            assertThat(slugs(E, "document", "values/note eq 'planted'"))
                .as("a value of f planted on the document of e under its field is taken by no page").isEmpty();
            Filter filter = (Filter) QueryModel.parse("values/note eq 'planted'", QueryModel.Target.DOCUMENT,
                schemas.queryFields(UUID.fromString(scopeE), "reports"));
            FilterClause bound = FilterClause.of(filter);
            assertThat(page(scopeE, bound)).as("read by the repository with the clause as built").isEmpty();
            assertThat(page(scopeE, unbound(bound)))
                .as("RED STATE: without the binding of the subquery to the scope the page takes the planted value")
                .containsExactly("bare");
            assertThat(page(scopeE, bound)).as("the binding back, none").isEmpty();
        } finally {
            DatabaseResource.execute("DELETE FROM documents.field_value WHERE scope_id = '" + scopeF
                + "' AND document_id = " + documentE);
            DatabaseResource.asMigrator("CREATE TRIGGER field_value_applicable AFTER INSERT ON documents.field_value "
                    + "FOR EACH ROW EXECUTE FUNCTION documents.field_value_applicable()",
                "ALTER TABLE documents.field_value ADD CONSTRAINT fk_field_value_field_definition_scope FOREIGN KEY "
                    + "(field_definition_id, scope_id) REFERENCES documents.field_definition (id, scope_id)",
                "ALTER TABLE documents.field_value ADD CONSTRAINT fk_field_value_document_scope FOREIGN KEY "
                    + "(document_id, scope_id) REFERENCES documents.document (id, scope_id) ON DELETE CASCADE");
        }
    }

    /** The slugs of the objects of {@code target} the filter takes in the folder reports of {@code scope}. */
    private static List<String> slugs(String scope, String target, String filter) {
        Response page = given().queryParam("target", target).queryParam("filter", filter)
            .get("/api/" + scope + "/reports");
        assertThat(page.statusCode()).as(filter + ": " + page.asString()).isEqualTo(200);
        return page.jsonPath().<String>getList("objects.address").stream()
            .map(address -> address.substring(address.lastIndexOf('/') + 1)).toList();
    }

    /** The slugs of the documents of the folder reports of {@code scopeId} the clause takes, read by the repository. */
    private List<String> page(String scopeId, FilterClause clause) {
        return documents.page(UUID.fromString(scopeId), Optional.of("reports"), new PageRequest(50, SortKey.SLUG,
            false, Optional.empty()), clause).stream().map(ai.kumbuka.documents.domain.Document::slug).toList();
    }

    /**
     * The clause {@code bound} with the binding of its subquery to the scope
     * taken out, and nothing else changed: built through the constructor of
     * the class, which the service never calls with such a condition.
     */
    @SuppressWarnings("unchecked")
    private static FilterClause unbound(FilterClause bound) {
        try {
            Method condition = FilterClause.class.getDeclaredMethod("condition");
            Method parameters = FilterClause.class.getDeclaredMethod("parameters");
            condition.setAccessible(true);
            parameters.setAccessible(true);
            String held = (String) condition.invoke(bound);
            String without = held.replace(" AND v0.scopeId = :scope AND i0.scopeId = :scope", "");
            assertThat(without).as("the binding to the scope is taken out: " + held).isNotEqualTo(held)
                .doesNotContain("v0.scopeId").doesNotContain("i0.scopeId");
            Constructor<FilterClause> constructor = FilterClause.class.getDeclaredConstructor(String.class, Map.class,
                boolean.class, boolean.class, Optional.class, List.class);
            constructor.setAccessible(true);
            return constructor.newInstance(without, parameters.invoke(bound), false, false, Optional.empty(),
                List.of());
        } catch (ReflectiveOperationException unreachable) {
            throw new IllegalStateException(unreachable);
        }
    }

    private static Response create(String scope, String slug, String values) {
        return given().contentType("application/json").body("{\"slug\":\"" + slug + "\",\"fields\":{\"title\":"
            + "\"S4\",\"purpose\":\"p\",\"language\":\"en\"},\"values\":" + values + "}")
            .post("/api/" + scope + "/reports");
    }

    /** A write of the section intro of s4 in {@code scope}, under {@code token} where given, with {@code values}. */
    private static Response write(String scope, String token, String values) {
        var call = given().contentType("application/json");
        if (token != null) {
            call = call.header("If-Match", "\"" + token + "\"");
        }
        return call.body((token == null ? "{\"fields\":{\"title\":\"Intro\",\"body\":\"Text.\"}," : "{")
            + "\"values\":" + values + "}").put("/api/" + scope + "/reports/s4/intro");
    }

    private static JsonPath readSection(String scope) {
        Response read = given().queryParam("include", "meta").get("/api/" + scope + "/reports/s4/intro");
        assertThat(read.statusCode()).as(read.asString()).isEqualTo(200);
        return read.jsonPath();
    }

    /** Lays down, past every policy, the section intro of q4 in tenant b with a value of note, once. */
    private static void seedOtherTenantSection() {
        String document = "(SELECT id FROM documents.document WHERE scope_id = '" + OTHER_ID + "' AND folder = "
            + "'reports' AND slug = 'q4')";
        String note = "(SELECT d.id FROM documents.field_definition d JOIN documents.folder f ON f.id = d.folder_id "
            + "WHERE f.scope_id = '" + OTHER_ID + "' AND f.selector = 'reports' AND d.name = 'note')";
        String time = "'2026-12-28T06:00:00Z'";
        if (DatabaseResource.countPastPolicies("SELECT count(*) FROM documents.section WHERE document_id = "
                + document) > 0) {
            return;
        }
        String section = "(SELECT id FROM documents.section WHERE document_id = " + document + ")";
        DatabaseResource.execute("INSERT INTO documents.section (id, tenant_id, scope_id, document_id, slug, ordinal, "
                + "title, body, language_effective, availability, protected, existence, version, conflict_token, "
                + "created_at, updated_at) SELECT gen_random_uuid(), '" + OTHER_TENANT + "', '" + OTHER_ID + "', "
                + document + ", 'intro', 1, 't', 'b', 'en', 'active', false, 'live', 1, " + time + ", " + time + ", "
                + time,
            "INSERT INTO documents.field_value (id, tenant_id, scope_id, document_id, section_id, field_definition_id) "
                + "SELECT gen_random_uuid(), '" + OTHER_TENANT + "', '" + OTHER_ID + "', NULL, " + section + ", "
                + note,
            "INSERT INTO documents.field_value_item (id, tenant_id, scope_id, field_value_id, position, value) "
                + "SELECT gen_random_uuid(), '" + OTHER_TENANT + "', '" + OTHER_ID + "', (SELECT id FROM "
                + "documents.field_value WHERE section_id = " + section + "), 0, 'of the other tenant section'");
    }

    private static void declare(String scope, String fields) {
        Response read = given().get("/api/" + scope + "/admin/folders/reports");
        if (read.statusCode() == 404) {
            Response created = given().contentType("application/json").body("{\"selector\":\"reports\",\"title\":"
                + "\"Reports\",\"purpose\":\"The reports.\"}").post("/api/" + scope + "/admin/folders");
            assertThat(created.statusCode()).as(created.asString()).isEqualTo(201);
            read = given().get("/api/" + scope + "/admin/folders/reports");
        }
        Response declared = given().contentType("application/json").header("If-Match", read.header("ETag"))
            .body("{\"title\":\"Reports\",\"purpose\":\"The reports.\",\"fields\":" + fields + "}")
            .post("/api/" + scope + "/admin/reports:declare");
        assertThat(declared.statusCode()).as(declared.asString()).isEqualTo(200);
    }

    private static Response create(String scope, String values) {
        return given().contentType("application/json").body("{\"slug\":\"q4\",\"fields\":{\"title\":\"Q4\","
            + "\"purpose\":\"p\",\"language\":\"en\"},\"values\":" + values + "}").post("/api/" + scope + "/reports");
    }

    private static JsonPath read(String scope) {
        Response read = given().queryParam("include", "meta").get("/api/" + scope + "/reports/q4");
        assertThat(read.statusCode()).as(read.asString()).isEqualTo(200);
        return read.jsonPath();
    }

    /** The message of the refusal of {@code statement}, run as the superuser past every policy and rolled back. */
    private static String refusal(String statement) {
        try (Connection connection = DatabaseResource.openAsSuperuser();
             Statement run = connection.createStatement()) {
            try {
                run.execute(statement);
                return "";
            } catch (SQLException refused) {
                return String.valueOf(refused.getMessage());
            } finally {
                connection.rollback();
            }
        } catch (SQLException unreachable) {
            throw new IllegalStateException(unreachable);
        }
    }

    /** Removes what {@link #seedOtherTenant} laid down, past every policy, so that no other test counts it. */
    private static void clearOtherTenant() {
        String folder = "(SELECT id FROM documents.folder WHERE scope_id = '" + OTHER_ID
            + "' AND selector = 'reports')";
        DatabaseResource.execute("DELETE FROM documents.document WHERE scope_id = '" + OTHER_ID + "' AND folder = "
                + "'reports'",
            "DELETE FROM documents.schema_version_field WHERE schema_version_id IN (SELECT id FROM "
                + "documents.schema_version WHERE folder_id = " + folder + ")",
            "DELETE FROM documents.field_definition WHERE folder_id = " + folder,
            "DELETE FROM documents.schema_version WHERE folder_id = " + folder,
            "DELETE FROM documents.folder WHERE scope_id = '" + OTHER_ID + "' AND selector = 'reports'");
    }

    /** Lays down, past every policy, the folder reports, its note, the document q4 and its value in tenant b. */
    private static void seedOtherTenant() {
        String folder = "(SELECT id FROM documents.folder WHERE scope_id = '" + OTHER_ID
            + "' AND selector = 'reports')";
        if (DatabaseResource.countPastPolicies("SELECT count(*) FROM documents.folder WHERE scope_id = '" + OTHER_ID
                + "' AND selector = 'reports'") > 0) {
            return;
        }
        String version = "(SELECT id FROM documents.schema_version WHERE folder_id = " + folder + ")";
        String note = "(SELECT id FROM documents.field_definition WHERE folder_id = " + folder + " AND name = 'note')";
        String time = "'2026-12-28T06:00:00Z'";
        DatabaseResource.executeInOne("INSERT INTO documents.folder (id, tenant_id, scope_id, selector, title, "
                + "purpose, withdrawn, conflict_token, created_at, updated_at) VALUES (gen_random_uuid(), '"
                + OTHER_TENANT + "', '" + OTHER_ID + "', 'reports', 'Reports', 'The reports.', false, " + time + ", "
                + time + ", " + time + ")",
            "INSERT INTO documents.schema_version (id, tenant_id, scope_id, folder_id, number, meta_schema_version, "
                + "created_at) SELECT gen_random_uuid(), '" + OTHER_TENANT + "', '" + OTHER_ID + "', " + folder
                + ", 1, 1, " + time,
            "INSERT INTO documents.field_definition (id, tenant_id, scope_id, folder_id, name, type, inverse, "
                + "created_in, acyclic_from_version) SELECT gen_random_uuid(), '" + OTHER_TENANT + "', '" + OTHER_ID
                + "', " + folder + ", 'note', 'text', NULL, 1, NULL",
            "INSERT INTO documents.schema_version_field (id, tenant_id, scope_id, schema_version_id, "
                + "field_definition_id, ordinal, required, many, description, maintained, resolution_obligation) "
                + "SELECT gen_random_uuid(), '" + OTHER_TENANT + "', '" + OTHER_ID + "', " + version + ", " + note
                + ", 0, false, false, NULL, 'caller', false");
        String document = "(SELECT id FROM documents.document WHERE scope_id = '" + OTHER_ID + "' AND folder = "
            + "'reports' AND slug = 'q4')";
        DatabaseResource.execute("INSERT INTO documents.document (id, tenant_id, scope_id, folder, slug, title, "
                + "purpose, language, existence, version, conflict_token, created_at, updated_at, schema_version_id) "
                + "SELECT gen_random_uuid(), '" + OTHER_TENANT + "', '" + OTHER_ID + "', 'reports', 'q4', 'Q4', 'p', "
                + "'en', 'live', 1, " + time + ", " + time + ", " + time + ", " + version,
            "INSERT INTO documents.field_value (id, tenant_id, scope_id, document_id, section_id, field_definition_id) "
                + "SELECT gen_random_uuid(), '" + OTHER_TENANT + "', '" + OTHER_ID + "', " + document + ", NULL, "
                + note,
            "INSERT INTO documents.field_value_item (id, tenant_id, scope_id, field_value_id, position, value) "
                + "SELECT gen_random_uuid(), '" + OTHER_TENANT + "', '" + OTHER_ID + "', (SELECT id FROM "
                + "documents.field_value WHERE document_id = " + document + "), 0, 'of the other tenant'");
    }
}
