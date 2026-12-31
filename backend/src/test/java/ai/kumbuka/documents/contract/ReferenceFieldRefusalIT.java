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

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.logging.SimpleFormatter;

import static ai.kumbuka.documents.contract.ReferenceCalls.PEOPLE;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The check of the targets of the reference fields on every call that writes
 * a value, {@code create}, {@code edit}, {@code write} and {@code raise}, on
 * REST and on MCP, against the real database under the runtime role, in the
 * order of the checks (a) to (e) the order states: an address of another
 * scope -- one the caller sees, one it does not see, one where nothing stands
 * -- refused with {@code REFERENCE_UNRESOLVED} and one and the same answer;
 * an address of another service admitted at a field without target folders,
 * obligation, pairing and {@code acyclic}, and refused at each of them; a
 * target outside the target folders refused, a target whose redirect leads
 * into one admitted and one whose redirect leads out of them refused; the
 * owner itself, directly, through a redirect, and on a create its own new
 * address, refused with {@code RELATION_CYCLE} at a field without
 * {@code acyclic}, a document naming its own section and a section naming its
 * document or a sibling admitted; under the resolution obligation a target
 * never laid down, one in the trash and a removed section refused, without it
 * admitted {@code unresolved}; and a raise to a version that adds a target
 * restriction or the obligation a standing value breaks refused; a field
 * that becomes {@code acyclic} with version 2 takes the address of another
 * service on an owner at version 1 and refuses it on an owner at version 2,
 * on a create, on a write and on the raise of a standing value. Every
 * refusal names the path of the element under {@code offenders} and writes
 * nothing; neither its answer nor a log line carries the address sent. The
 * codes, statuses, paths and states are the order's literals.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
@OidcSecurity(claims = @Claim(key = "azp", value = WithoutRealm.CONSOLE))
class ReferenceFieldRefusalIT {

    private static final String SCOPE = "ref-refusal";
    private static final String SEEN = "ref-refusal-seen";
    private static final String UNRESOLVED = "REFERENCE_UNRESOLVED";
    private static final String CYCLE = "RELATION_CYCLE";
    private static final String FIELDS = "\"plain\":{\"type\":\"ref\"},\"links\":{\"type\":\"ref\",\"many\":true},"
        + "\"placed\":{\"type\":\"ref\",\"target\":[\"people\"]},"
        + "\"paired\":{\"type\":\"ref\",\"target\":[\"people\"],\"inverse\":\"%s\"},"
        + "\"acyclic\":{\"type\":\"ref\",\"acyclic\":true},\"obliged\":{\"type\":\"ref\",\"resolution\":true}";
    private static final String REPORTS = "{" + FIELDS.formatted("cited") + "}";
    private static final String DRAFTS_1 = "{\"link\":{\"type\":\"ref\"},\"needs\":{\"type\":\"ref\"}}";
    /** Version 2 of drafts; its pairing takes an inverse of its own, since an inverse name is taken once per target folder. */
    private static final String DRAFTS_2 = "{\"link\":{\"type\":\"ref\",\"target\":[\"people\"]},\"needs\":{\"type\":"
        + "\"ref\",\"resolution\":true}," + FIELDS.formatted("drafted") + "}";
    private static final String OTHER_SERVICE = AddressProduction.MEMORY + "://example/thing/1";

    private static boolean ready;
    private static String scopeId;

    /** One refused value: the JSON member sent, the code, the status on REST, the path named, the address sent. */
    private record Case(String member, String reason, int status, String path, String sent) {
    }

    /** The calls that write a value. */
    private enum Call { CREATE, EDIT, WRITE, RAISE }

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
    }

    private static String own(String path) {
        return ReferenceCalls.address(SCOPE, path);
    }

    /**
     * The scope of the tests, laid down once: the targets in {@code people}
     * -- {@code ada} live with a removed section {@code gone}, {@code binned}
     * in the trash, {@code moved-to} live behind the redirect from
     * {@code moved-from}, and the redirect from {@code strayed} to
     * {@code elsewhere/page} --; the folder {@code reports} with the fields of
     * every rule; for each surface a document to edit, one with a section to
     * write, and in {@code drafts} documents under version 1 to raise to
     * version 2, two of them holding a value version 2 refuses; and a scope
     * the caller sees with a document {@code people/ada}.
     */
    private static synchronized void ready() {
        if (ready) {
            return;
        }
        DatabaseResource.scope(SEEN);
        FolderCalls.declared(SEEN, PEOPLE);
        ValueCalls.created(Surface.REST, SEEN, PEOPLE, "ada", null);
        scopeId = ReferenceCalls.ready(SCOPE, "reports", REPORTS);
        FolderCalls.declared(SCOPE, "elsewhere");
        ValueCalls.created(Surface.REST, SCOPE, "elsewhere", "page", null);
        ValueCalls.created(Surface.REST, SCOPE, PEOPLE, "ada", null);
        MoveCalls.Answer gone = ValueCalls.written(Surface.REST, SCOPE, PEOPLE, "ada", "gone", null,
            "{\"title\":\"Gone\",\"body\":\"Text.\"}", null);
        Response removed = SectionCalls.json().header("If-Match", "\"" + ValueCalls.token(gone) + "\"")
            .post("/api/" + SCOPE + "/people/ada/gone:remove");
        assertThat(removed.statusCode()).as(removed.asString()).isEqualTo(200);
        ValueCalls.created(Surface.REST, SCOPE, PEOPLE, "binned", null);
        DatabaseResource.asMigratorInTenant("UPDATE documents.document SET existence = 'trashed', trashed_by = '"
            + DatabaseResource.WRITER + "', trashed_at = updated_at WHERE slug = 'binned' AND folder = 'people' AND "
            + "scope_id = '" + scopeId + "'");
        ValueCalls.created(Surface.REST, SCOPE, PEOPLE, "moved-to", null);
        MoveCalls.redirect(DatabaseResource.TENANT, scopeId, "people/moved-from", "people/moved-to");
        MoveCalls.redirect(DatabaseResource.TENANT, scopeId, "people/strayed", "elsewhere/page");
        ValueCalls.declared(SCOPE, "drafts", DRAFTS_1);
        for (Surface surface : Surface.values()) {
            String s = surface.name().toLowerCase();
            ValueCalls.created(surface, SCOPE, "reports", "edited-" + s, null);
            ValueCalls.written(surface, SCOPE, "reports", "edited-" + s, "part", null,
                "{\"title\":\"Part\",\"body\":\"Text.\"}", null);
            ValueCalls.created(surface, SCOPE, "reports", "written-" + s, null);
            for (String section : List.of("part", "sibling")) {
                ValueCalls.written(surface, SCOPE, "reports", "written-" + s, section, null,
                    "{\"title\":\"Part\",\"body\":\"Text.\"}", null);
            }
            ValueCalls.created(surface, SCOPE, "drafts", "raised-" + s, null);
            ValueCalls.created(surface, SCOPE, "drafts", "raised-ok-" + s, null);
            ValueCalls.created(surface, SCOPE, "drafts", "standing-link-" + s, "{\"link\":\"" + own("elsewhere/page")
                + "\"}");
            ValueCalls.created(surface, SCOPE, "drafts", "standing-needs-" + s, "{\"needs\":\"" + own("people/nobody")
                + "\"}");
            MoveCalls.redirect(DatabaseResource.TENANT, scopeId, "reports/fresh-" + s + "-old", "reports/fresh-" + s);
            MoveCalls.redirect(DatabaseResource.TENANT, scopeId, "reports/edited-" + s + "-old", "reports/edited-" + s);
            MoveCalls.redirect(DatabaseResource.TENANT, scopeId, "reports/written-" + s + "/old",
                "reports/written-" + s + "/part");
            MoveCalls.redirect(DatabaseResource.TENANT, scopeId, "drafts/raised-" + s + "-old", "drafts/raised-" + s);
        }
        assertThat(ValueCalls.declared(SCOPE, "drafts", DRAFTS_2)).as("version 2 of drafts").isEqualTo(2);
        ready = true;
    }

    /**
     * The refused values of every call, {@code self} the address of the owner
     * and {@code former} a former address whose redirect leads to it.
     */
    private static List<Case> cases(String self, String former) {
        String seen = ReferenceCalls.address(SEEN, "people/ada");
        String unseen = ReferenceCalls.address(DatabaseResource.PRIVATE, "people/ada");
        String empty = ReferenceCalls.address(SEEN, "people/nobody");
        return List.of(
            new Case("\"plain\":\"" + seen + "\"", UNRESOLVED, 422, "values.plain", seen),
            new Case("\"plain\":\"" + unseen + "\"", UNRESOLVED, 422, "values.plain", unseen),
            new Case("\"plain\":\"" + empty + "\"", UNRESOLVED, 422, "values.plain", empty),
            new Case("\"placed\":\"" + OTHER_SERVICE + "\"", UNRESOLVED, 422, "values.placed", OTHER_SERVICE),
            new Case("\"paired\":\"" + OTHER_SERVICE + "\"", UNRESOLVED, 422, "values.paired", OTHER_SERVICE),
            new Case("\"acyclic\":\"" + OTHER_SERVICE + "\"", UNRESOLVED, 422, "values.acyclic", OTHER_SERVICE),
            new Case("\"obliged\":\"" + OTHER_SERVICE + "\"", UNRESOLVED, 422, "values.obliged", OTHER_SERVICE),
            new Case("\"placed\":\"" + own("elsewhere/page") + "\"", UNRESOLVED, 422, "values.placed",
                own("elsewhere/page")),
            new Case("\"placed\":\"" + own("people/strayed") + "\"", UNRESOLVED, 422, "values.placed",
                own("people/strayed")),
            new Case("\"plain\":\"" + self + "\"", CYCLE, 409, "values.plain", self),
            new Case("\"plain\":\"" + former + "\"", CYCLE, 409, "values.plain", former),
            new Case("\"links\":[\"" + own("people/ada") + "\",\"" + self + "\"]", CYCLE, 409, "values.links.1", self),
            new Case("\"obliged\":\"" + own("people/nobody") + "\"", UNRESOLVED, 422, "values.obliged",
                own("people/nobody")),
            new Case("\"obliged\":\"" + own("people/binned") + "\"", UNRESOLVED, 422, "values.obliged",
                own("people/binned")),
            new Case("\"obliged\":\"" + own("people/ada/gone") + "\"", UNRESOLVED, 422, "values.obliged",
                own("people/ada/gone")));
    }

    @Test
    void every_call_refuses_each_target_its_field_does_not_take_naming_the_path_and_writing_nothing() {
        ready();
        Logger service = Logger.getLogger("ai.kumbuka.documents");
        Level before = service.getLevel();
        service.setLevel(Level.ALL);
        catcher.setLevel(Level.ALL);
        Logger.getLogger("").addHandler(catcher);
        List<String> answers = new ArrayList<>();
        List<String> sent = new ArrayList<>();
        try {
            for (Surface surface : Surface.values()) {
                String s = surface.name().toLowerCase();
                for (Call call : Call.values()) {
                    String self = switch (call) {
                        case CREATE -> own("reports/fresh-" + s);
                        case EDIT -> own("reports/edited-" + s);
                        case WRITE -> own("reports/written-" + s + "/part");
                        case RAISE -> own("drafts/raised-" + s);
                    };
                    String former = switch (call) {
                        case CREATE -> own("reports/fresh-" + s + "-old");
                        case EDIT -> own("reports/edited-" + s + "-old");
                        case WRITE -> own("reports/written-" + s + "/old");
                        case RAISE -> own("drafts/raised-" + s + "-old");
                    };
                    List<String> scopes = new ArrayList<>();
                    for (Case refusal : cases(self, former)) {
                        long edges = ReferenceCalls.edges(scopeId);
                        long documents = documents();
                        String token = token(surface, call);
                        MoveCalls.Answer answer = call(surface, call, "{" + refusal.member() + "}");
                        ValueCalls.refused(surface, answer, refusal.reason(), refusal.status(),
                            List.of(refusal.path()));
                        assertThat(ReferenceCalls.edges(scopeId)).as(surface + " " + call + ": no edge written")
                            .isEqualTo(edges);
                        assertThat(documents()).as(surface + " " + call + ": no document laid down").isEqualTo(
                            documents);
                        assertThat(token(surface, call)).as(surface + " " + call + ": the owner did not move")
                            .isEqualTo(token);
                        answers.add(answer.raw());
                        sent.add(refusal.sent());
                        if (refusal.member().startsWith("\"plain\"") && UNRESOLVED.equals(refusal.reason())) {
                            scopes.add(answer.raw());
                        }
                    }
                    assertThat(scopes).as(surface + " " + call + ": a scope seen, one not seen and one where nothing "
                        + "stands answer alike").hasSize(3).containsOnly(scopes.get(0));
                }
            }
        } finally {
            Logger.getLogger("").removeHandler(catcher);
            service.setLevel(before);
        }
        for (String address : sent) {
            assertThat(answers).as("no refusal carries the address sent").noneMatch(raw -> raw.contains(address));
            assertThat(lines).as("no log line carries the address sent").noneMatch(line -> line.contains(address));
        }
        assertThat(lines).as("the log lines of the refused calls were caught")
            .anyMatch(line -> line.contains("refused: " + UNRESOLVED))
            .anyMatch(line -> line.contains("refused: " + CYCLE));
    }

    @Test
    void every_call_admits_the_targets_its_fields_take_and_stores_their_states() {
        ready();
        for (Surface surface : Surface.values()) {
            String s = surface.name().toLowerCase();
            MoveCalls.Answer created = ValueCalls.create(surface, SCOPE, "reports", "admitted-" + s, "{\"plain\":\""
                + OTHER_SERVICE + "\",\"placed\":\"" + own("people/moved-from") + "\",\"obliged\":\""
                + own("people/moved-from") + "\",\"acyclic\":\"" + own("people/nobody") + "\",\"links\":[\""
                + own("reports/admitted-" + s + "/part") + "\"]}");
            assertThat(created.refused()).as(surface + ": " + created.raw()).isFalse();
            assertThat(ReferenceCalls.stored(scopeId, "reports", "admitted-" + s, null)).as(surface + ": create")
                .containsExactly(own("people/moved-from") + " field obliged unresolved",
                    own("people/moved-from") + " field placed unresolved",
                    own("people/nobody") + " field acyclic unresolved",
                    own("reports/admitted-" + s + "/part") + " field links unresolved",
                    OTHER_SERVICE + " field plain cross-service-unchecked");

            MoveCalls.Answer edited = ValueCalls.edit(surface, SCOPE, "reports", "edited-" + s, token(surface,
                Call.EDIT), null, "{\"plain\":\"" + own("reports/edited-" + s + "/part") + "\",\"obliged\":\""
                + own("people/ada") + "\",\"links\":[\"" + OTHER_SERVICE + "\"]}");
            assertThat(edited.refused()).as(surface + ": a document names its own section: " + edited.raw())
                .isFalse();
            assertThat(ReferenceCalls.stored(scopeId, "reports", "edited-" + s, null)).as(surface + ": edit")
                .containsExactly(own("people/ada") + " field obliged resolved",
                    own("reports/edited-" + s + "/part") + " field plain resolved",
                    OTHER_SERVICE + " field links cross-service-unchecked");

            MoveCalls.Answer written = ValueCalls.write(surface, SCOPE, "reports", "written-" + s, "part",
                token(surface, Call.WRITE), null, "{\"plain\":\"" + own("reports/written-" + s) + "\",\"links\":[\""
                + own("reports/written-" + s + "/sibling") + "\",\"" + OTHER_SERVICE + "\"]}", null);
            assertThat(written.refused()).as(surface + ": a section names its document and a sibling: "
                + written.raw()).isFalse();
            assertThat(ReferenceCalls.stored(scopeId, "reports", "written-" + s, "part")).as(surface + ": write")
                .containsExactly(own("reports/written-" + s) + " field plain resolved",
                    own("reports/written-" + s + "/sibling") + " field links resolved",
                    OTHER_SERVICE + " field links cross-service-unchecked");
        }
    }

    @Test
    void a_raise_refuses_a_standing_value_the_version_it_raises_to_no_longer_takes_and_then_admits_its_values() {
        ready();
        for (Surface surface : Surface.values()) {
            String s = surface.name().toLowerCase();
            String link = ValueCalls.token(ValueCalls.read(surface, SCOPE, "drafts", "standing-link-" + s));
            ValueCalls.refused(surface, ValueCalls.raise(surface, SCOPE, "drafts", "standing-link-" + s, link, null,
                null), UNRESOLVED, 422, List.of("values.link"));
            String needs = ValueCalls.token(ValueCalls.read(surface, SCOPE, "drafts", "standing-needs-" + s));
            ValueCalls.refused(surface, ValueCalls.raise(surface, SCOPE, "drafts", "standing-needs-" + s, needs, null,
                null), UNRESOLVED, 422, List.of("values.needs"));
            assertThat(ValueCalls.token(ValueCalls.read(surface, SCOPE, "drafts", "standing-link-" + s)))
                .as(surface + ": the refused raise moved nothing").isEqualTo(link);

            MoveCalls.Answer raised = ValueCalls.raise(surface, SCOPE, "drafts", "raised-ok-" + s,
                ValueCalls.token(ValueCalls.read(surface, SCOPE, "drafts", "raised-ok-" + s)),
                "{\"obliged\":\"" + own("people/ada") + "\",\"plain\":\"" + OTHER_SERVICE + "\",\"acyclic\":\""
                + own("people/nobody") + "\"}", null);
            assertThat(raised.refused()).as(surface + ": " + raised.raw()).isFalse();
            assertThat(ReferenceCalls.stored(scopeId, "drafts", "raised-ok-" + s, null)).as(surface + ": raise")
                .containsExactly(own("people/ada") + " field obliged resolved",
                    own("people/nobody") + " field acyclic unresolved",
                    OTHER_SERVICE + " field plain cross-service-unchecked");
        }
    }

    @Test
    void acyclic_binds_an_owner_from_the_version_that_adds_it_and_an_owner_of_an_earlier_version_not() {
        String scope = "ref-acyclic-versions";
        String acyclicScope = ReferenceCalls.ready(scope, "cyclic", "{\"part\":{\"type\":\"ref\"}}");
        String value = "{\"part\":\"" + OTHER_SERVICE + "\"}";
        for (Surface surface : Surface.values()) {
            String s = surface.name().toLowerCase();
            ValueCalls.created(surface, scope, "cyclic", "old-" + s, value);
            ValueCalls.created(surface, scope, "cyclic", "kept-" + s, null);
            ValueCalls.written(surface, scope, "cyclic", "kept-" + s, "part", null,
                "{\"title\":\"Part\",\"body\":\"Text.\"}", null);
        }
        assertThat(ValueCalls.declared(scope, "cyclic", "{\"part\":{\"type\":\"ref\",\"acyclic\":true}}"))
            .as("acyclic is added with version 2").isEqualTo(2);
        for (Surface surface : Surface.values()) {
            String s = surface.name().toLowerCase();
            MoveCalls.Answer written = ValueCalls.write(surface, scope, "cyclic", "kept-" + s, "part",
                ValueCalls.token(ValueCalls.readSection(surface, scope, "cyclic", "kept-" + s, "part")), null, value,
                null);
            assertThat(written.refused()).as(surface + ": a section of a document at version 1 takes the address of "
                + "another service: " + written.raw()).isFalse();
            assertThat(ReferenceCalls.stored(acyclicScope, "cyclic", "kept-" + s, "part")).as(surface.name())
                .containsExactly(OTHER_SERVICE + " field part cross-service-unchecked");

            ValueCalls.refused(surface, ValueCalls.create(surface, scope, "cyclic", "new-" + s, value),
                UNRESOLVED, 422, List.of("values.part"));
            MoveCalls.Answer laid = ValueCalls.created(surface, scope, "cyclic", "fresh-" + s, null);
            assertThat(laid.refused()).isFalse();
            ValueCalls.refused(surface, ValueCalls.write(surface, scope, "cyclic", "fresh-" + s, "part", null,
                "{\"title\":\"Part\",\"body\":\"Text.\"}", value, null), UNRESOLVED, 422, List.of("values.part"));

            String token = ValueCalls.token(ValueCalls.read(surface, scope, "cyclic", "old-" + s));
            ValueCalls.refused(surface, ValueCalls.raise(surface, scope, "cyclic", "old-" + s, token, null, null),
                UNRESOLVED, 422, List.of("values.part"));
            assertThat(ValueCalls.token(ValueCalls.read(surface, scope, "cyclic", "old-" + s)))
                .as(surface + ": the refused raise moved nothing").isEqualTo(token);
            assertThat(ReferenceCalls.stored(acyclicScope, "cyclic", "old-" + s, null)).as(surface.name())
                .containsExactly(OTHER_SERVICE + " field part cross-service-unchecked");
        }
    }

    /** The call {@code call} on {@code surface} with {@code values}, on the owner the call writes. */
    private static MoveCalls.Answer call(Surface surface, Call call, String values) {
        String s = surface.name().toLowerCase();
        return switch (call) {
            case CREATE -> ValueCalls.create(surface, SCOPE, "reports", "fresh-" + s, values);
            case EDIT -> ValueCalls.edit(surface, SCOPE, "reports", "edited-" + s, token(surface, call), null, values);
            case WRITE -> ValueCalls.write(surface, SCOPE, "reports", "written-" + s, "part", token(surface, call), null,
                values, null);
            case RAISE -> ValueCalls.raise(surface, SCOPE, "drafts", "raised-" + s, token(surface, call), values, null);
        };
    }

    /** The conflict token of the owner {@code call} writes on {@code surface}; empty for a create. */
    private static String token(Surface surface, Call call) {
        String s = surface.name().toLowerCase();
        return switch (call) {
            case CREATE -> "";
            case EDIT -> ValueCalls.token(ValueCalls.read(surface, SCOPE, "reports", "edited-" + s));
            case WRITE -> ValueCalls.token(ValueCalls.readSection(surface, SCOPE, "reports", "written-" + s, "part"));
            case RAISE -> ValueCalls.token(ValueCalls.read(surface, SCOPE, "drafts", "raised-" + s));
        };
    }

    /** How many documents the scope holds, past every policy. */
    private static long documents() {
        return DatabaseResource.countPastPolicies("SELECT count(*) FROM documents.document WHERE scope_id = '"
            + scopeId + "'");
    }
}
