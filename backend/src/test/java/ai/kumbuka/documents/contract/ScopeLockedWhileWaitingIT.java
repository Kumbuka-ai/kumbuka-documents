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
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.Statement;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A scope locked while a raise or a write waits for its locks takes no write
 * (REA-0001 S2, C8.7): the state of the scope is read again once the call holds
 * every lock it takes -- for a raise the document and the row of its folder,
 * for a write the document and the section --, before anything changes.
 * Against PostgreSQL under the runtime role, made deterministic by a second
 * connection that holds the row the call waits for, locks the scope and
 * commits: the call is refused with {@code SCOPE_LOCKED}, and the stored state
 * of the document and its sections -- version, token, schema version, values
 * -- stands as it stood. A raise on REST and on MCP; a write that lays a
 * section down and one in place, each with values, on REST and on MCP. The
 * red state was observed in the checks of this pull request on the head before
 * the read after the locks was built: each call there went through and wrote.
 * The connection holds the row of the document for a write, which both of its
 * branches lock first; that the scope is read after the lock of a section
 * that stands as well is held by the module test of the write
 * ({@code SectionWriteValuesModuleTest}).
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
@OidcSecurity(claims = @Claim(key = "azp", value = WithoutRealm.CONSOLE))
class ScopeLockedWhileWaitingIT {

    private static final String FOLDER = "reports";
    private static final String TITLED = "{\"title\":\"Intro\",\"body\":\"Some text.\"}";
    private static final ExecutorService CALLER = Executors.newSingleThreadExecutor();

    @AfterAll
    static void stopTheCaller() {
        CALLER.shutdownNow();
    }

    @Test
    void a_scope_locked_while_a_raise_waits_for_the_row_of_its_folder_takes_no_raise() throws Exception {
        String scope = "locked-while-raising";
        String scopeId = DatabaseResource.scope(scope);
        ValueCalls.declared(scope, FOLDER, "{\"note\":{\"type\":\"text\"}}");
        for (Surface surface : Surface.values()) {
            ValueCalls.created(surface, scope, FOLDER, "r-" + surface.name().toLowerCase(), "{\"note\":\"kept\"}");
        }
        ValueCalls.declared(scope, FOLDER, "{\"note\":{\"type\":\"text\"},\"size\":{\"type\":\"number\"}}");
        String folder = DatabaseResource.textAsRuntime(DatabaseResource.TENANT, DatabaseResource.WRITER,
            "SELECT id::text FROM folder WHERE scope_id = '" + scopeId + "' AND selector = '" + FOLDER + "'");
        for (Surface surface : Surface.values()) {
            String slug = "r-" + surface.name().toLowerCase();
            String token = ValueCalls.token(ValueCalls.read(surface, scope, FOLDER, slug));
            String before = stored(scopeId, slug);
            MoveCalls.Answer answer = lockedWhileWaiting(scopeId, "SELECT 1 FROM documents.folder WHERE id = '"
                + folder + "' FOR UPDATE", () -> ValueCalls.raise(surface, scope, FOLDER, slug, token,
                    "{\"size\":2}", null));
            MoveCalls.refused(surface, answer, "SCOPE_LOCKED", 409);
            assertThat(stored(scopeId, slug)).as("the document stands as it stood: version, token, schema "
                + "version and values").isEqualTo(before).contains("|1|");
        }
    }

    @Test
    void a_scope_locked_while_a_write_waits_for_the_document_takes_no_section_and_no_value() throws Exception {
        String scope = "locked-while-writing";
        String scopeId = DatabaseResource.scope(scope);
        ValueCalls.declared(scope, FOLDER, "{\"note\":{\"type\":\"text\"}}");
        ValueCalls.created(Surface.REST, scope, FOLDER, "w", null);
        MoveCalls.Answer intro = ValueCalls.written(Surface.REST, scope, FOLDER, "w", "intro", null, TITLED,
            "{\"note\":\"kept\"}");
        String document = DatabaseResource.textAsRuntime(DatabaseResource.TENANT, DatabaseResource.WRITER,
            "SELECT id::text FROM document WHERE scope_id = '" + scopeId + "' AND slug = 'w'");
        String hold = "SELECT 1 FROM documents.document WHERE id = '" + document + "' FOR UPDATE";
        for (Surface surface : Surface.values()) {
            String before = stored(scopeId, "w");
            String fresh = "fresh-" + surface.name().toLowerCase();
            MoveCalls.Answer laid = lockedWhileWaiting(scopeId, hold, () -> ValueCalls.write(surface, scope, FOLDER,
                "w", fresh, null, TITLED, "{\"note\":\"laid\"}", null));
            MoveCalls.refused(surface, laid, "SCOPE_LOCKED", 409);
            assertThat(ValueCalls.readSection(Surface.REST, scope, FOLDER, "w", fresh).status())
                .as("no section was laid down").isEqualTo(404);

            MoveCalls.Answer inPlace = lockedWhileWaiting(scopeId, hold, () -> ValueCalls.write(surface, scope,
                FOLDER, "w", "intro", ValueCalls.token(intro), null, "{\"note\":\"changed\"}", null));
            MoveCalls.refused(surface, inPlace, "SCOPE_LOCKED", 409);
            assertThat(stored(scopeId, "w")).as("the document and its sections stand as they stood")
                .isEqualTo(before).contains("note=kept");
        }
    }

    /**
     * The answer of {@code call}, started while a second connection holds a
     * row by {@code hold}; once the call waits for it, that connection locks
     * the scope {@code scopeId} and commits, and the scope is unlocked again
     * once the call has ended.
     */
    private static MoveCalls.Answer lockedWhileWaiting(String scopeId, String hold, Supplier<MoveCalls.Answer> call)
            throws Exception {
        try (Connection holder = DatabaseResource.openAsSuperuser(); Statement statement = holder.createStatement()) {
            statement.execute(hold);
            Future<MoveCalls.Answer> waiting = CALLER.submit(call::get);
            awaitWaiting(waiting);
            statement.execute("UPDATE platform.scope SET locked = true WHERE id = '" + scopeId + "'");
            holder.commit();
            return waiting.get(30, TimeUnit.SECONDS);
        } finally {
            DatabaseResource.execute("UPDATE platform.scope SET locked = false WHERE id = '" + scopeId + "'");
        }
    }

    /**
     * The state of the document {@code slug} and its sections as the store
     * holds it: version, token, schema version, and the values with the
     * versions and tokens of its sections.
     */
    private static String stored(String scopeId, String slug) {
        return DatabaseResource.textAsRuntime(DatabaseResource.TENANT, DatabaseResource.WRITER, "SELECT d.version "
            + "|| '|' || d.conflict_token || '|' || coalesce(v.number::text, '-') || '|' || coalesce((SELECT "
            + "string_agg(f.name || '=' || coalesce(i.value, '[]'), ',' ORDER BY f.name, i.value) FROM "
            + "field_value fv JOIN field_definition f ON f.id = fv.field_definition_id LEFT JOIN field_value_item i "
            + "ON i.field_value_id = fv.id WHERE fv.document_id = d.id OR fv.section_id IN (SELECT s.id FROM "
            + "section s WHERE s.document_id = d.id)), '') || '|' || coalesce((SELECT string_agg(s.slug || ':' "
            + "|| s.version || ':' || s.conflict_token, ',' ORDER BY s.slug) FROM section s WHERE s.document_id = "
            + "d.id), '') FROM document d LEFT JOIN schema_version v ON v.id = d.schema_version_id WHERE "
            + "d.scope_id = '" + scopeId + "' AND d.slug = '" + slug + "'");
    }

    /** Waits until another session waits for a lock, the call of {@code waiting}, while it runs. */
    private static void awaitWaiting(Future<MoveCalls.Answer> waiting) throws InterruptedException,
            ExecutionException {
        for (int attempt = 0; attempt < 200; attempt++) {
            if (DatabaseResource.countPastPolicies("SELECT count(*) FROM pg_stat_activity WHERE wait_event_type = "
                    + "'Lock' AND pid <> pg_backend_pid()") > 0) {
                return;
            }
            try {
                MoveCalls.Answer early = waiting.get(50, TimeUnit.MILLISECONDS);
                throw new AssertionError("the call ended before it waited for the lock: " + early.raw());
            } catch (TimeoutException stillRunning) {
                // the call runs on and has not reached the lock yet
            }
        }
        throw new AssertionError("the call never waited for the lock");
    }
}
