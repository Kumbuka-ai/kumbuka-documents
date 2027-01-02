/*
 * Copyright (c) 2027 JBAConsult - Architekturberatung Johannes Bayer-Albert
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
import ai.kumbuka.documents.surface.AddressProduction;
import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import io.restassured.response.Response;
import org.jboss.logmanager.ExtLogRecord;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.logging.SimpleFormatter;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The cycle check of the fields with {@code acyclic} on every call that
 * writes a value, {@code create}, {@code edit}, {@code write} and
 * {@code raise}, on REST and on MCP, against the real database under the
 * runtime role: before a value is admitted, the service follows the forward
 * edges of the same field in the scope of the owner from each target, and
 * refuses an element whose target leads back to its owner with
 * {@code RELATION_CYCLE} (409), the path of the element under
 * {@code offenders} and the complete addresses of the objects of the ring
 * under {@code addresses}, the owner first, then the target of the element,
 * then each object the next edge leads to; nothing is written. A chain of
 * three sections closed by a write is refused as a chain of documents is.
 *
 * <p>The graph is one field in one scope: the same ring on a field without
 * {@code acyclic}, over two fields with {@code acyclic}, over an edge of the
 * prose, over another scope or over a tenant, is admitted, and so is an owner
 * under a version before the one that adds {@code acyclic}, a target where
 * nothing stands, and a ring planted in the database that does not lead to
 * the owner. A target resolves at the check: an edge on a former address
 * leads to the object its redirect leads to, the edges of a source in the
 * trash count until the trash is emptied. A document and its section are two
 * objects. Of several rings, the one with the fewest steps, and of those the
 * one a search in breadth meets first when it takes the edges of an object in
 * the order of the paths they lead to. The codes, statuses, paths and
 * addresses are the order's literals; no message and no log line carries an
 * address.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
@OidcSecurity(claims = @Claim(key = "azp", value = WithoutRealm.CONSOLE))
class ReferenceFieldCycleIT {

    private static final String SCOPE = "ref-cycle";
    private static final String OTHER_SCOPE = "ref-cycle-other";
    private static final String NODES = "nodes";
    private static final String CYCLE = "RELATION_CYCLE";
    private static final String FIELDS = "{\"next\":{\"type\":\"ref\",\"many\":true,\"acyclic\":true},"
        + "\"also\":{\"type\":\"ref\",\"many\":true,\"acyclic\":true},\"loose\":{\"type\":\"ref\",\"many\":true}}";
    private static final String OTHER_SERVICE = AddressProduction.MEMORY + "://example/thing/1";

    private static boolean ready;
    private static String scopeId;
    private static String otherScopeId;

    private final List<String> lines = new CopyOnWriteArrayList<>();
    private final Handler catcher = new Handler() {
        private final SimpleFormatter format = new SimpleFormatter();

        @Override
        public void publish(LogRecord line) {
            String message = line instanceof ExtLogRecord formatted ? formatted.getFormattedMessage()
                : format.formatMessage(line);
            lines.add(message + " " + Arrays.toString(line.getParameters()) + (line.getThrown() == null ? ""
                : " " + line.getThrown()));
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
    void restore() {
        Logger.getLogger("").removeHandler(catcher);
        String folder = "(SELECT id FROM documents.folder WHERE scope_id = '" + DatabaseResource.OTHER_ID
            + "' AND selector = 'nodes')";
        DatabaseResource.execute("DELETE FROM documents.document WHERE scope_id = '" + DatabaseResource.OTHER_ID
                + "' AND folder = 'nodes'",
            "DELETE FROM documents.field_definition WHERE folder_id = " + folder,
            "DELETE FROM documents.schema_version WHERE folder_id = " + folder,
            "DELETE FROM documents.folder WHERE scope_id = '" + DatabaseResource.OTHER_ID + "' AND selector = 'nodes'");
    }

    /** The scope of the tests and a second one, each with the folder {@code nodes} of the same fields, once. */
    private static synchronized void ready() {
        if (ready) {
            return;
        }
        scopeId = DatabaseResource.scope(SCOPE);
        ValueCalls.declared(SCOPE, NODES, FIELDS);
        otherScopeId = DatabaseResource.scope(OTHER_SCOPE);
        ValueCalls.declared(OTHER_SCOPE, NODES, FIELDS);
        ready = true;
    }

    private static String own(String path) {
        return ReferenceCalls.address(SCOPE, path);
    }

    private static String node(String slug) {
        return own(NODES + "/" + slug);
    }

    /** The values {@code {"<field>":[<targets>]}} of one field of the folder, each target a complete address. */
    private static String values(String field, String... targets) {
        return "{\"" + field + "\":[" + String.join(",", Arrays.stream(targets).map(target -> "\"" + target + "\"")
            .toList()) + "]}";
    }

    /** Lays down the documents {@code slugs} in {@code nodes} of the scope of the tests, without values. */
    private static void documents(String... slugs) {
        for (String slug : slugs) {
            ValueCalls.created(Surface.REST, SCOPE, NODES, slug, null);
        }
    }

    /** That {@code answer} is the refusal of a ring naming {@code offender} and exactly {@code ring}, in order. */
    private static void ring(Surface surface, MoveCalls.Answer answer, String offender, List<String> ring) {
        ValueCalls.refused(surface, answer, CYCLE, 409, List.of(offender));
        assertThat(answer.body().<String>getList("data.addresses")).as(surface + ": " + answer.raw())
            .containsExactlyElementsOf(ring);
        assertThat(answer.body().getString("message")).as("the message names no address and no path")
            .doesNotContain("://").doesNotContain("/");
    }

    /** That {@code answer} is no refusal. */
    private static void admitted(String what, MoveCalls.Answer answer) {
        assertThat(answer.refused()).as(what + ": " + answer.raw()).isFalse();
    }

    @Test
    void a_chain_of_three_closed_into_a_ring_is_refused_at_the_third_write_naming_the_ring_and_writing_nothing() {
        ready();
        for (Surface surface : Surface.values()) {
            String s = surface.name().toLowerCase();
            String a = "chain-a-" + s;
            String b = "chain-b-" + s;
            String c = "chain-c-" + s;
            documents(a, b, c);
            admitted("a -> b", CycleCalls.edit(surface, SCOPE, NODES, a, values("next", node(b))));
            admitted("b -> c", CycleCalls.edit(surface, SCOPE, NODES, b, values("next", node(c))));
            MoveCalls.Answer before = ValueCalls.read(surface, SCOPE, NODES, c);

            MoveCalls.Answer closed = CycleCalls.edit(surface, SCOPE, NODES, c, values("next", node(a)));

            ring(surface, closed, "values.next.0", List.of(node(c), node(a), node(b)));
            assertThat(ReferenceCalls.stored(scopeId, NODES, c, null)).as(surface + ": no edge of c written")
                .isEmpty();
            MoveCalls.Answer after = ValueCalls.read(surface, SCOPE, NODES, c);
            assertThat(ValueCalls.token(after)).as(surface + ": c did not move").isEqualTo(ValueCalls.token(before));
            assertThat(after.body().getLong("fields.version")).as(surface + ": the version of c").isEqualTo(
                before.body().getLong("fields.version"));
        }
    }

    @Test
    void a_create_whose_new_address_an_edge_of_the_field_names_already_is_refused_where_its_value_closes_the_ring() {
        ready();
        for (Surface surface : Surface.values()) {
            String s = surface.name().toLowerCase();
            String waiting = "waiting-" + s;
            String fresh = "fresh-" + s;
            documents(waiting);
            CycleCalls.edited(SCOPE, NODES, waiting, values("next", node(fresh)));
            assertThat(ReferenceCalls.stored(scopeId, NODES, waiting, null)).as("the edge on the free address")
                .containsExactly(node(fresh) + " field next unresolved");

            MoveCalls.Answer created = ValueCalls.create(surface, SCOPE, NODES, fresh, values("next", node(waiting)));

            ring(surface, created, "values.next.0", List.of(node(fresh), node(waiting)));
            assertThat(ValueCalls.read(surface, SCOPE, NODES, fresh).refused()).as(surface + ": nothing laid down")
                .isTrue();
        }
    }

    @Test
    void a_write_of_a_section_is_refused_where_its_value_closes_a_ring_and_a_document_and_its_section_are_two() {
        ready();
        for (Surface surface : Surface.values()) {
            String s = surface.name().toLowerCase();
            String holder = "holder-" + s;
            String via = "via-" + s;
            documents(holder, via);
            CycleCalls.section(SCOPE, NODES, holder, "part", null);
            CycleCalls.edited(SCOPE, NODES, via, values("next", node(holder + "/part")));

            ring(surface, CycleCalls.write(surface, SCOPE, NODES, holder, "part", values("next", node(via))),
                "values.next.0", List.of(node(holder + "/part"), node(via)));
            assertThat(ReferenceCalls.stored(scopeId, NODES, holder, "part")).as(surface + ": nothing written")
                .isEmpty();

            admitted("a document names its own section", CycleCalls.edit(surface, SCOPE, NODES, holder,
                values("next", node(holder + "/part"))));
            ring(surface, CycleCalls.write(surface, SCOPE, NODES, holder, "part", values("next", node(holder))),
                "values.next.0", List.of(node(holder + "/part"), node(holder)));
        }
    }

    @Test
    void a_chain_of_three_sections_closed_by_a_write_is_refused_naming_the_ring_and_writing_nothing() {
        ready();
        for (Surface surface : Surface.values()) {
            String s = surface.name().toLowerCase();
            String holder = "sections-" + s;
            documents(holder);
            for (String section : List.of("a", "b", "c")) {
                CycleCalls.section(SCOPE, NODES, holder, section, null);
            }
            admitted("a -> b", CycleCalls.write(surface, SCOPE, NODES, holder, "a", values("next",
                node(holder + "/b"))));
            admitted("b -> c", CycleCalls.write(surface, SCOPE, NODES, holder, "b", values("next",
                node(holder + "/c"))));
            String before = ValueCalls.token(ValueCalls.readSection(surface, SCOPE, NODES, holder, "c"));

            ring(surface, CycleCalls.write(surface, SCOPE, NODES, holder, "c", values("next", node(holder + "/a"))),
                "values.next.0", List.of(node(holder + "/c"), node(holder + "/a"), node(holder + "/b")));
            assertThat(ReferenceCalls.stored(scopeId, NODES, holder, "c")).as(surface + ": no edge of c written")
                .isEmpty();
            assertThat(ValueCalls.sectionRows(scopeId, NODES, holder, "c", "field_value"))
                .as(surface + ": no value of c written").isZero();
            assertThat(ValueCalls.token(ValueCalls.readSection(surface, SCOPE, NODES, holder, "c")))
                .as(surface + ": c did not move").isEqualTo(before);
        }
    }

    @Test
    void a_raise_to_the_version_that_adds_acyclic_refuses_a_ring_of_the_standing_values_of_a_document_and_section() {
        ready();
        String drafts = "drafts";
        ValueCalls.declared(SCOPE, drafts, "{\"next\":{\"type\":\"ref\",\"many\":true}}");
        for (Surface surface : Surface.values()) {
            String s = surface.name().toLowerCase();
            String raised = "raised-" + s;
            ValueCalls.created(Surface.REST, SCOPE, drafts, raised, null);
            CycleCalls.section(SCOPE, drafts, raised, "part", values("next", own(drafts + "/" + raised)));
            CycleCalls.edited(SCOPE, drafts, raised, values("next", own(drafts + "/" + raised + "/part")));
        }
        assertThat(ValueCalls.declared(SCOPE, drafts, "{\"next\":{\"type\":\"ref\",\"many\":true,\"acyclic\":true}}"))
            .as("acyclic is added with version 2").isEqualTo(2);
        for (Surface surface : Surface.values()) {
            String s = surface.name().toLowerCase();
            String raised = "raised-" + s;
            String token = ValueCalls.token(ValueCalls.read(surface, SCOPE, drafts, raised));

            ring(surface, ValueCalls.raise(surface, SCOPE, drafts, raised, token, null, null), "values.next.0",
                List.of(own(drafts + "/" + raised), own(drafts + "/" + raised + "/part")));
            assertThat(ValueCalls.token(ValueCalls.read(surface, SCOPE, drafts, raised)))
                .as(surface + ": the refused raise moved nothing").isEqualTo(token);
        }
    }

    @Test
    void a_ring_outside_one_field_with_acyclic_in_one_scope_or_before_its_version_is_admitted() {
        ready();
        for (Surface surface : Surface.values()) {
            String s = surface.name().toLowerCase();
            String a = "free-a-" + s;
            String b = "free-b-" + s;
            String c = "free-c-" + s;
            documents(a, b, c);
            CycleCalls.edited(SCOPE, NODES, a, values("loose", node(b)));
            CycleCalls.edited(SCOPE, NODES, b, values("loose", node(c)));
            admitted("the same ring on a field without acyclic", CycleCalls.edit(surface, SCOPE, NODES, c,
                values("loose", node(a))));

            CycleCalls.edited(SCOPE, NODES, a, values("next", node(b)));
            admitted("a ring over two fields with acyclic", CycleCalls.edit(surface, SCOPE, NODES, b,
                values("also", node(a))));

            ValueCalls.written(Surface.REST, SCOPE, NODES, c, "told", null, "{\"title\":\"Told\",\"body\":\"See "
                + node(b) + " for more.\"}", null);
            admitted("a ring that would run over an edge of the prose", CycleCalls.edit(surface, SCOPE, NODES, b,
                values("next", node(c + "/told"))));

            admitted("a target where nothing stands", CycleCalls.edit(surface, SCOPE, NODES, c,
                values("next", node("nothing-" + s))));
        }
    }

    @Test
    void an_owner_under_a_version_before_the_one_that_adds_acyclic_is_not_checked() {
        ready();
        String late = "late";
        ValueCalls.declared(SCOPE, late, "{\"next\":{\"type\":\"ref\",\"many\":true}}");
        for (Surface surface : Surface.values()) {
            String s = surface.name().toLowerCase();
            for (String slug : List.of("one-" + s, "two-" + s)) {
                ValueCalls.created(Surface.REST, SCOPE, late, slug, null);
            }
        }
        assertThat(ValueCalls.declared(SCOPE, late, "{\"next\":{\"type\":\"ref\",\"many\":true,\"acyclic\":true}}"))
            .isEqualTo(2);
        for (Surface surface : Surface.values()) {
            String s = surface.name().toLowerCase();
            CycleCalls.edited(SCOPE, late, "one-" + s, values("next", own(late + "/two-" + s)));
            admitted("an owner at version 1 closes a ring", CycleCalls.edit(surface, SCOPE, late, "two-" + s,
                values("next", own(late + "/one-" + s), OTHER_SERVICE)));
            assertThat(ReferenceCalls.stored(scopeId, late, "two-" + s, null)).as(surface + ": and another service")
                .containsExactly(own(late + "/one-" + s) + " field next resolved",
                    OTHER_SERVICE + " field next cross-service-unchecked");
        }
    }

    @Test
    @Timeout(120)
    void a_ring_planted_in_the_database_that_does_not_lead_to_the_owner_refuses_nothing_and_the_search_ends() {
        ready();
        String next = CycleCalls.definition(scopeId, NODES, "next");
        for (Surface surface : Surface.values()) {
            String s = surface.name().toLowerCase();
            String x = "planted-x-" + s;
            String y = "planted-y-" + s;
            String owner = "planted-owner-" + s;
            String z = "planted-z-" + s;
            documents(x, y, owner, z);
            CycleCalls.plantAll(scopeId, SCOPE, next, NODES, List.of(new String[] {x, node(y)},
                new String[] {y, node(x)}));
            admitted("a write onto a ring that does not lead back", CycleCalls.edit(surface, SCOPE, NODES, owner,
                values("next", node(x))));

            CycleCalls.plant(scopeId, SCOPE, next, NODES, y, node(owner));
            admitted("a write whose search meets a ring on its way back to the owner", CycleCalls.edit(surface,
                SCOPE, NODES, owner, values("next", node(z))));
            ring(surface, CycleCalls.edit(surface, SCOPE, NODES, owner, values("next", node(x))), "values.next.0",
                List.of(node(owner), node(x), node(y)));
        }
    }

    @Test
    void a_target_resolves_at_the_check_through_a_redirect_and_a_source_in_the_trash_counts_until_it_is_emptied() {
        ready();
        for (Surface surface : Surface.values()) {
            String s = surface.name().toLowerCase();
            String a = "moved-a-" + s;
            String b = "moved-b-" + s;
            String c = "moved-c-" + s;
            documents(a, b, c);
            MoveCalls.redirect(DatabaseResource.TENANT, scopeId, NODES + "/" + c + "-old", NODES + "/" + c);
            CycleCalls.edited(SCOPE, NODES, a, values("next", node(b)));
            CycleCalls.edited(SCOPE, NODES, b, values("next", node(c + "-old")));
            ring(surface, CycleCalls.edit(surface, SCOPE, NODES, c, values("next", node(a))), "values.next.0",
                List.of(node(c), node(a), node(b)));

            String d = "binned-d-" + s;
            String e = "binned-e-" + s;
            String f = "binned-f-" + s;
            documents(d, e, f);
            CycleCalls.edited(SCOPE, NODES, d, values("next", node(e)));
            CycleCalls.edited(SCOPE, NODES, e, values("next", node(f)));
            String token = ValueCalls.token(ValueCalls.read(Surface.REST, SCOPE, NODES, e));
            Response trashed = given().header("If-Match", "\"" + token + "\"").redirects().follow(false)
                .post("/api/" + SCOPE + "/" + NODES + "/" + e + ":trash");
            assertThat(trashed.statusCode()).as(trashed.asString()).isEqualTo(200);
            ring(surface, CycleCalls.edit(surface, SCOPE, NODES, f, values("next", node(d))), "values.next.0",
                List.of(node(f), node(d), node(e)));

            MoveCalls.Answer emptied = AdministrationCalls.emptyIn(SCOPE, Map.of("addresses", List.of(node(e))));
            assertThat(emptied.refused()).as(emptied.raw()).isFalse();
            admitted("the source emptied from the trash", CycleCalls.edit(surface, SCOPE, NODES, f,
                values("next", node(d))));
        }
    }

    @Test
    void an_edge_of_another_scope_or_tenant_closes_no_ring_and_stands_under_no_addresses() {
        ready();
        String otherNext = CycleCalls.definition(otherScopeId, NODES, "next");
        for (Surface surface : Surface.values()) {
            String s = surface.name().toLowerCase();
            String a = "apart-a-" + s;
            String b = "apart-b-" + s;
            documents(a, b);
            ValueCalls.created(Surface.REST, OTHER_SCOPE, NODES, b, null);
            CycleCalls.plant(otherScopeId, OTHER_SCOPE, otherNext, NODES, b, node(a));
            DatabaseResource.execute(otherTenant(b, node(a)));

            admitted("a ring only another scope or tenant would close", CycleCalls.edit(surface, SCOPE, NODES, a,
                values("next", node(b))));

            String c = "apart-c-" + s;
            documents(c);
            CycleCalls.edited(SCOPE, NODES, b, values("next", node(c)));
            MoveCalls.Answer closed = CycleCalls.edit(surface, SCOPE, NODES, c, values("next", node(a)));
            ring(surface, closed, "values.next.0", List.of(node(c), node(a), node(b)));
            assertThat(closed.raw()).as("nothing of the other scope").doesNotContain(OTHER_SCOPE);
        }
    }

    @Test
    void of_several_rings_the_shortest_and_of_those_the_first_in_the_order_of_the_paths_is_named() {
        ready();
        for (Surface surface : Surface.values()) {
            String s = surface.name().toLowerCase();
            String o = "tie-o-" + s;
            String t = "tie-t-" + s;
            String u = "tie-u-" + s;
            String v = "tie-v-" + s;
            String w = "tie-w-" + s;
            documents(o, t, u, v, w);
            CycleCalls.edited(SCOPE, NODES, u, values("next", node(o)));
            CycleCalls.edited(SCOPE, NODES, v, values("next", node(o)));
            CycleCalls.edited(SCOPE, NODES, w, values("next", node(v)));
            CycleCalls.edited(SCOPE, NODES, t, values("next", node(w), node(v), node(u)));

            ring(surface, CycleCalls.edit(surface, SCOPE, NODES, o, values("next", node(t))), "values.next.0",
                List.of(node(o), node(t), node(u)));
        }
    }

    @Test
    void the_first_breach_in_the_order_of_the_elements_decides_between_a_ring_and_another_refusal() {
        ready();
        for (Surface surface : Surface.values()) {
            String s = surface.name().toLowerCase();
            String a = "order-a-" + s;
            String b = "order-b-" + s;
            documents(a, b);
            CycleCalls.edited(SCOPE, NODES, a, values("next", node(b)));
            String elsewhere = ReferenceCalls.address(OTHER_SCOPE, NODES + "/" + a);

            ring(surface, CycleCalls.edit(surface, SCOPE, NODES, b, values("next", node("order-none-" + s), node(a),
                elsewhere)), "values.next.1", List.of(node(b), node(a)));
            ValueCalls.refused(surface, CycleCalls.edit(surface, SCOPE, NODES, b, values("next", elsewhere, node(a))),
                "REFERENCE_UNRESOLVED", 422, List.of("values.next.0"));
        }
    }

    @Test
    void no_log_line_of_a_refused_ring_carries_an_address_or_a_path_on_create_edit_and_write() {
        ready();
        Logger service = Logger.getLogger("ai.kumbuka.documents");
        Level before = service.getLevel();
        service.setLevel(Level.ALL);
        catcher.setLevel(Level.ALL);
        Logger.getLogger("").addHandler(catcher);
        List<String> paths = new ArrayList<>();
        try {
            for (Surface surface : Surface.values()) {
                String s = surface.name().toLowerCase();
                String a = "logged-a-" + s;
                String b = "logged-b-" + s;
                String fresh = "logged-fresh-" + s;
                documents(a, b);
                CycleCalls.section(SCOPE, NODES, b, "part", null);
                CycleCalls.edited(SCOPE, NODES, a, values("next", node(b), node(fresh), node(b + "/part")));
                ring(surface, CycleCalls.edit(surface, SCOPE, NODES, b, values("next", node(a))), "values.next.0",
                    List.of(node(b), node(a)));
                ring(surface, CycleCalls.write(surface, SCOPE, NODES, b, "part", values("next", node(a))),
                    "values.next.0", List.of(node(b + "/part"), node(a)));
                ring(surface, ValueCalls.create(surface, SCOPE, NODES, fresh, values("next", node(a))),
                    "values.next.0", List.of(node(fresh), node(a)));
                paths.addAll(List.of(NODES + "/" + a, NODES + "/" + b, NODES + "/" + fresh));
            }
        } finally {
            Logger.getLogger("").removeHandler(catcher);
            service.setLevel(before);
        }
        assertThat(lines).as("the log lines of the refused calls were caught")
            .anyMatch(line -> line.contains("refused: " + CYCLE));
        for (String path : paths) {
            assertThat(lines).as("no log line carries an address or a path").noneMatch(line -> line.contains(path));
        }
    }

    /**
     * A document {@code slug} of {@code nodes} in the scope of the other
     * tenant, the folder with a schema version and a field {@code next} there
     * where they are not yet, and its edge to {@code target}, past every
     * policy; {@link #restore} removes them after each test, so that the
     * tests that count the rows of the other tenant find theirs alone.
     */
    private static String[] otherTenant(String slug, String target) {
        String tenant = DatabaseResource.OTHER_TENANT;
        String scope = DatabaseResource.OTHER_ID;
        String folder = "(SELECT id FROM documents.folder WHERE scope_id = '" + scope + "' AND selector = 'nodes')";
        String definition = "(SELECT id FROM documents.field_definition WHERE folder_id = " + folder
            + " AND name = 'next')";
        return new String[] {
            "INSERT INTO documents.folder (id, tenant_id, scope_id, selector, title, purpose, withdrawn, "
                + "conflict_token, created_at, updated_at) SELECT gen_random_uuid(), '" + tenant + "', '" + scope
                + "', 'nodes', 'Nodes', 'The nodes.', false, now(), now(), now() WHERE NOT EXISTS (SELECT 1 FROM "
                + "documents.folder WHERE scope_id = '" + scope + "' AND selector = 'nodes')",
            "INSERT INTO documents.schema_version (id, tenant_id, scope_id, folder_id, number, meta_schema_version, "
                + "created_at) SELECT gen_random_uuid(), '" + tenant + "', '" + scope + "', " + folder
                + ", 1, 1, now() WHERE NOT EXISTS (SELECT 1 FROM documents.schema_version WHERE folder_id = "
                + folder + ")",
            "INSERT INTO documents.field_definition (id, tenant_id, scope_id, folder_id, name, type, inverse, "
                + "created_in, acyclic_from_version) SELECT gen_random_uuid(), '" + tenant + "', '" + scope + "', "
                + folder + ", 'next', 'ref', NULL, 1, 1 WHERE NOT EXISTS (SELECT 1 FROM documents.field_definition "
                + "WHERE folder_id = " + folder + " AND name = 'next')",
            "INSERT INTO documents.document (id, tenant_id, scope_id, folder, slug, title, purpose, language, "
                + "existence, version, conflict_token, created_at, updated_at) VALUES (gen_random_uuid(), '" + tenant
                + "', '" + scope + "', 'nodes', '" + slug + "', 't', 'p', 'en', 'live', 1, now(), now(), now())",
            "INSERT INTO documents.edge (id, tenant_id, scope_id, document_id, section_id, origin, "
                + "field_definition_id, target_address, target_scope, state, created_at) SELECT gen_random_uuid(), '"
                + tenant + "', '" + scope + "', d.id, NULL, 'field', " + definition + ", '" + target + "', '" + SCOPE
                + "', 'resolved', now() FROM documents.document d WHERE d.scope_id = '" + scope
                + "' AND d.folder = 'nodes' AND d.slug = '" + slug + "'"};
    }
}
