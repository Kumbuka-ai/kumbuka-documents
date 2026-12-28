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
import ai.kumbuka.documents.surface.RefusalCode;
import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static ai.kumbuka.documents.contract.LifecycleCalls.documentRow;
import static ai.kumbuka.documents.contract.LifecycleCalls.hanging;
import static ai.kumbuka.documents.contract.LifecycleCalls.sectionRow;
import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Every code each call of the administration surface declares beyond its
 * form, raised on that call (C8.8), each with the marked value {@link #MARK}
 * in what the call sends where the call sends a value of its own, and no
 * answer gives the value back (DEC-0043 R18): {@code NOT_FOUND} for a scope
 * the caller does not see and for an absent object, {@code SCOPE_LOCKED},
 * {@code CONFLICT_TOKEN_MISSING} and {@code CONFLICT_TOKEN_STALE} on restore
 * and unprotect, {@code ADDRESS_MOVED} and {@code UNEXPECTED_FAILURE}; every
 * refusal leaves the store as it was. By the owner from the console without a
 * delegated identity, past the reserved path; against PostgreSQL under the
 * real roles (C22.3).
 *
 * <p>The separation of the tenants: a document in the trash of another
 * tenant, and one of a scope of the bound tenant the caller does not see, are
 * {@code NOT_FOUND} to every call, and a DELETE of the runtime role bound to
 * the own tenant and the caller deletes neither the row of the other tenant
 * nor the row of the scope the caller does not see.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
@OidcSecurity(claims = @Claim(key = "azp", value = WithoutRealm.CONSOLE))
class AdministrationRefusalIT {

    static final String MARK = "marked5c2e";

    private static final String TOKEN = "2026-12-21T07:00:00Z";
    private static final String STALE = "\"2026-01-01T00:00:00Z\"";

    @BeforeAll
    static void layDownTheObjects() {
        AdministrationCalls.seeded(DatabaseResource.TENANT, DatabaseResource.VISIBLE_ID, "refusal-open", TOKEN);
        AdministrationCalls.seeded(DatabaseResource.TENANT, DatabaseResource.LOCKED_ID, "refusal-locked", TOKEN);
        AdministrationCalls.seeded(DatabaseResource.TENANT, DatabaseResource.PRIVATE_ID, "refusal-private", TOKEN);
        AdministrationCalls.seeded(DatabaseResource.OTHER_TENANT, DatabaseResource.OTHER_ID, "refusal-other", TOKEN);
        MoveCalls.redirect("refusal-former", "refusal-open");
    }

    /**
     * Removes the document of the other tenant and the redirect again, past
     * every policy, so that the tests that count the rows of the other tenant
     * and the redirects of the scope see neither.
     */
    @AfterAll
    static void removeWhatOtherTestsCount() {
        DatabaseResource.execute("DELETE FROM documents.document WHERE slug = 'refusal-other' AND tenant_id = '"
            + DatabaseResource.OTHER_TENANT + "'");
        MoveCalls.removeRedirects("default/refusal-former");
    }

    @Test
    void a_restore_raises_each_of_its_codes_on_the_wire_and_writes_nothing() {
        String rows = rows("refusal-open");

        refused(RefusalCode.NOT_FOUND, "restore", call(MARK).post("/api/" + MARK + "/admin/default/refusal-open"
            + ":restore"));
        refused(RefusalCode.NOT_FOUND, "restore", call(MARK).post(admin() + "/default/" + MARK + ":restore"));
        refused(RefusalCode.SCOPE_LOCKED, "restore", call(MARK).header("If-Match", "\"" + TOKEN + "\"")
            .post("/api/" + DatabaseResource.LOCKED + "/admin/default/refusal-locked:restore"));
        refused(RefusalCode.CONFLICT_TOKEN_MISSING, "restore", call(MARK).post(admin()
            + "/default/refusal-open:restore"));
        Response stale = call(MARK).header("If-Match", STALE).post(admin() + "/default/refusal-open:restore");
        refused(RefusalCode.CONFLICT_TOKEN_STALE, "restore", stale);
        assertThat(stale.jsonPath().getString("data.conflict_token")).as("the document as it stands")
            .isEqualTo(TOKEN);
        Response moved = call(MARK).header("If-Match", "\"" + TOKEN + "\"").post(admin()
            + "/default/refusal-former:restore");
        refused(RefusalCode.ADDRESS_MOVED, "restore", moved);
        assertThat(moved.jsonPath().getList("data.next.call")).as("the read of the current address")
            .containsExactly("read " + MoveCalls.address("refusal-open"));
        DatabaseResource.execute("REVOKE UPDATE ON documents.document FROM " + DatabaseResource.RUNTIME);
        try {
            refused(RefusalCode.UNEXPECTED_FAILURE, "restore", given().header("Kumbuka-Request-Id", MARK)
                .header("If-Match", "\"" + TOKEN + "\"").post(admin() + "/default/refusal-open:restore"));
        } finally {
            DatabaseResource.execute("GRANT UPDATE ON documents.document TO " + DatabaseResource.RUNTIME,
                "GRANT UPDATE (schema_version_id) ON documents.document TO " + DatabaseResource.RUNTIME);
        }

        assertThat(rows("refusal-open")).as("no refusal wrote anything").isEqualTo(rows);
    }

    @Test
    void an_unprotect_raises_each_of_its_codes_on_the_wire_and_writes_nothing() {
        AdministrationCalls.seeded(DatabaseResource.TENANT, DatabaseResource.VISIBLE_ID, "refusal-live", TOKEN);
        DatabaseResource.asMigratorInTenant("UPDATE documents.document SET existence = 'live', trashed_by = NULL, "
            + "trashed_at = NULL WHERE slug = 'refusal-live' AND folder = 'default'");
        String rows = rows("refusal-live");
        String locked = rows("refusal-locked");

        refused(RefusalCode.NOT_FOUND, "unprotect", call(MARK).post("/api/" + MARK
            + "/admin/default/refusal-live/intro:unprotect"));
        refused(RefusalCode.NOT_FOUND, "unprotect", call(MARK).post(admin() + "/default/refusal-live/" + MARK
            + ":unprotect"));
        refused(RefusalCode.SCOPE_LOCKED, "unprotect", call(MARK).header("If-Match", "\"" + TOKEN + "\"")
            .post("/api/" + DatabaseResource.LOCKED + "/admin/default/refusal-locked/intro:unprotect"));
        refused(RefusalCode.CONFLICT_TOKEN_MISSING, "unprotect", call(MARK).post(admin()
            + "/default/refusal-live/intro:unprotect"));
        Response stale = call(MARK).header("If-Match", STALE).post(admin() + "/default/refusal-live/intro:unprotect");
        refused(RefusalCode.CONFLICT_TOKEN_STALE, "unprotect", stale);
        assertThat(stale.jsonPath().getString("data.conflict_token")).as("the section as it stands")
            .isEqualTo(TOKEN);
        assertThat(stale.jsonPath().getBoolean("data.fields.protected")).isTrue();
        Response moved = call(MARK).header("If-Match", "\"" + TOKEN + "\"").post(admin()
            + "/default/refusal-former/intro:unprotect");
        refused(RefusalCode.ADDRESS_MOVED, "unprotect", moved);
        DatabaseResource.execute("REVOKE UPDATE ON documents.section FROM " + DatabaseResource.RUNTIME);
        try {
            refused(RefusalCode.UNEXPECTED_FAILURE, "unprotect", given().header("Kumbuka-Request-Id", MARK)
                .header("If-Match", "\"" + TOKEN + "\"").post(admin() + "/default/refusal-live/intro:unprotect"));
        } finally {
            DatabaseResource.execute("GRANT UPDATE ON documents.section TO " + DatabaseResource.RUNTIME);
        }

        assertThat(rows("refusal-live")).as("no refusal wrote anything").isEqualTo(rows);
        assertThat(rows("refusal-locked")).as("nothing in the locked scope").isEqualTo(locked);
    }

    @Test
    void an_emptying_raises_each_of_its_codes_on_the_wire_and_deletes_nothing() {
        AdministrationCalls.seeded(DatabaseResource.TENANT, DatabaseResource.VISIBLE_ID, "refusal-empty", TOKEN);
        AdministrationCalls.seeded(DatabaseResource.TENANT, DatabaseResource.LOCKED_ID, "refusal-locked-empty", TOKEN);
        String rows = rows("refusal-empty");
        String locked = rows("refusal-locked-empty");

        refused(RefusalCode.NOT_FOUND, "empty", emptying(MARK, List.of("documents://" + MARK + "/default/x")));
        refused(RefusalCode.NOT_FOUND, "empty", emptying(SectionCalls.SCOPE, List.of(MoveCalls.address(
            "refusal-empty"), MoveCalls.address(MARK))));
        refused(RefusalCode.SCOPE_LOCKED, "empty", emptying(DatabaseResource.LOCKED, List.of("documents://"
            + DatabaseResource.LOCKED + "/default/refusal-locked-empty")));
        refused(RefusalCode.ADDRESS_MOVED, "empty", emptying(SectionCalls.SCOPE, List.of(MoveCalls.address(
            "refusal-empty"), MoveCalls.address("refusal-former"))));
        DatabaseResource.execute("REVOKE DELETE ON documents.document FROM " + DatabaseResource.RUNTIME);
        try {
            refused(RefusalCode.UNEXPECTED_FAILURE, "empty", given().header("Kumbuka-Request-Id", MARK)
                .contentType("application/json").body(SectionCalls.text(Map.of("addresses",
                    List.of(MoveCalls.address("refusal-empty"))))).post(admin() + "/trash:empty"));
        } finally {
            DatabaseResource.execute("GRANT DELETE ON documents.document TO " + DatabaseResource.RUNTIME);
        }

        assertThat(rows("refusal-empty")).as("no refusal deleted anything").isEqualTo(rows);
        assertThat(rows("refusal-locked-empty")).as("nothing in the locked scope").isEqualTo(locked);
    }

    @Test
    void a_document_of_another_tenant_or_of_a_scope_not_seen_is_not_found_and_no_delete_of_the_own_tenant_reaches_it() {
        String other = "SELECT count(*) FROM document WHERE slug = 'refusal-other'";
        String privateRows = rows("refusal-private");
        assertThat(DatabaseResource.asRuntime(DatabaseResource.OTHER_TENANT, DatabaseResource.OTHER_MEMBER, other))
            .as("the document stands in the other tenant").isEqualTo(1);

        for (String scope : List.of(DatabaseResource.OTHER, DatabaseResource.PRIVATE)) {
            String slug = scope.equals(DatabaseResource.OTHER) ? "refusal-other" : "refusal-private";
            refused(RefusalCode.NOT_FOUND, "restore", call(MARK).header("If-Match", "\"" + TOKEN + "\"")
                .post("/api/" + scope + "/admin/default/" + slug + ":restore"));
            refused(RefusalCode.NOT_FOUND, "unprotect", call(MARK).header("If-Match", "\"" + TOKEN + "\"")
                .post("/api/" + scope + "/admin/default/" + slug + "/intro:unprotect"));
            refused(RefusalCode.NOT_FOUND, "empty", emptying(scope, List.of("documents://" + scope + "/default/"
                + slug)));
        }

        assertThat(DatabaseResource.asRuntime(DatabaseResource.TENANT, DatabaseResource.WRITER,
            "DELETE FROM document WHERE slug = 'refusal-other'"))
            .as("a DELETE of the runtime role bound to the own tenant deletes no row of the other").isZero();
        assertThat(DatabaseResource.asRuntime(DatabaseResource.OTHER_TENANT, DatabaseResource.OTHER_MEMBER, other))
            .as("the document still stands in the other tenant").isEqualTo(1);
        assertThat(rows("refusal-private")).as("the document of the scope not seen is untouched")
            .isEqualTo(privateRows);

        assertThat(DatabaseResource.asRuntime(DatabaseResource.TENANT, DatabaseResource.WRITER,
            "DELETE FROM document WHERE slug = 'refusal-private'"))
            .as("a DELETE of the runtime role bound to the own tenant and the caller deletes no row of the scope "
                + "the caller does not see").isZero();
        assertThat(rows("refusal-private")).as("the document of the scope not seen still stands, untouched")
            .isEqualTo(privateRows);
    }

    private static String admin() {
        return AdministrationCalls.ADMIN;
    }

    /** A call that sends the marked value as its idempotency key. */
    private static RequestSpecification call(String key) {
        return given().contentType("application/json").header("Idempotency-Key", key);
    }

    private static Response emptying(String scope, List<String> addresses) {
        return given().contentType("application/json").body(SectionCalls.text(Map.of("addresses", addresses)))
            .post("/api/" + scope + "/admin/trash:empty");
    }

    /** The document, its section and what hangs on it, as the store holds them. */
    private static String rows(String document) {
        return documentRow(document) + " " + sectionRow(document, "intro") + " " + hanging(document);
    }

    /**
     * That {@code answer} is the refusal {@code code} of {@code call} on REST,
     * and gives the marked value back nowhere.
     */
    private static void refused(RefusalCode code, String call, Response answer) {
        String body = answer.asString();
        assertThat(answer.statusCode()).as(body).isEqualTo(code.status());
        assertThat(answer.jsonPath().getString("reason")).as(body).isEqualTo(code.name());
        if (code != RefusalCode.NOT_FOUND) {
            assertThat(answer.jsonPath().getString("data.attempted")).as(body).isEqualTo(call);
        }
        assertThat(body).as("the answer to %s", code).doesNotContain(MARK);
        assertThat(answer.headers().toString()).as("the headers of the answer to %s", code).doesNotContain(MARK);
    }
}
