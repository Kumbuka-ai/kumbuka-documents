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
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import static ai.kumbuka.documents.contract.AdministrationCalls.counted;
import static ai.kumbuka.documents.contract.AdministrationCalls.empty;
import static ai.kumbuka.documents.contract.AdministrationCalls.emptyIn;
import static ai.kumbuka.documents.contract.AdministrationCalls.id;
import static ai.kumbuka.documents.contract.AdministrationCalls.trashed;
import static ai.kumbuka.documents.contract.LifecycleCalls.documentRow;
import static ai.kumbuka.documents.contract.LifecycleCalls.hanging;
import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The emptying of the trash over an explicit list on the administration
 * surface, against the running service and PostgreSQL under the real roles
 * (C22.3; REA-0001 S12, A5), by the owner from the console without a delegated
 * identity: each document goes with its sections, its tag attachments --
 * attached through {@code tag_attach} --, its
 * edges and its attachment references, counted before and after, by the
 * cascades of V3 and V4; the redirects stay; every other document stays as it
 * was; the address is free for a create; an edge that names the document
 * reads {@code unresolved}; the answer names the deleted addresses in the
 * order of the call. Atomic: a list with one live, one absent or one former
 * address deletes none of them. A document moved into the trash after the
 * list was drawn up stays, a repeated emptying is {@code NOT_FOUND}, every
 * form the list may not take is refused before anything is deleted, and a
 * conflict token or an idempotency key sent along is not read.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
@OidcSecurity(claims = @Claim(key = "azp", value = WithoutRealm.CONSOLE))
class TrashEmptyIT {

    @Test
    void an_emptying_deletes_the_document_and_everything_that_hangs_on_it_and_nothing_else() {
        String document = "empty-one";
        String target = "empty-one-target";
        String source = "empty-one-source";
        String bystander = "empty-one-bystander";
        SectionCalls.document(target);
        SectionCalls.document(bystander);
        SectionCalls.laid(bystander, "intro", "Intro", "Body of a bystander.");
        SectionCalls.document(document);
        SectionCalls.laid(document, "intro", "Intro", "See " + MoveCalls.address(target) + " and ![x](/attachments/"
            + SectionCalls.SCOPE + "/image/" + "e5".repeat(32) + ").");
        SectionCalls.laid(document, "usage", "Usage", "See " + MoveCalls.address(target + "/intro") + ".");
        TagCalls.declared("empty-tag");
        for (String path : List.of(document, document + "/intro", document + "/usage")) {
            TagCalls.tagged(OutlineCalls.Surface.REST, TagCalls.attach(OutlineCalls.Surface.REST, path, "empty-tag"),
                List.of("empty-tag"));
        }
        SectionCalls.document(source);
        SectionCalls.laid(source, "intro", "Intro", "Names " + MoveCalls.address(document) + ".");
        MoveCalls.redirect(document + "-former", document);
        String id = id(document);
        assertThat(counted(id)).as("the document, two sections, three tag attachments, two edges and one "
            + "attachment reference").isEqualTo("1|2|3|2|1");
        String redirects = redirects();
        String bystanderRows = documentRow(bystander) + " " + hanging(bystander);
        String sourceRows = documentRow(source) + " " + hanging(source);
        String token = LifecycleCalls.answered(OutlineCalls.Surface.REST, LifecycleCalls.trash(
            OutlineCalls.Surface.REST, document, SectionCalls.head(document).getString("conflict_token"))).body()
            .getString("conflict_token");
        assertThat(token).isNotEmpty();
        assertThat(edgeState(source)).as("an edge to a document in the trash").isEqualTo("trashed");

        MoveCalls.Answer emptied = empty(List.of(document));

        assertThat(emptied.status()).as(emptied.raw()).isEqualTo(200);
        assertThat(emptied.body().getList("addresses")).containsExactly(MoveCalls.address(document));
        assertThat(emptied.raw()).as("the answer is the list alone")
            .isEqualTo("{\"addresses\":[\"" + MoveCalls.address(document) + "\"]}");
        assertThat(counted(id)).as("nothing of the document is left").isEqualTo("0|0|0|0|0");
        assertThat(redirects()).as("the redirects stay").isEqualTo(redirects);
        assertThat(documentRow(bystander) + " " + hanging(bystander)).as("another document is untouched")
            .isEqualTo(bystanderRows);
        assertThat(documentRow(source) + " " + hanging(source)).as("the source of the edge is untouched")
            .isEqualTo(sourceRows);
        Response read = given().queryParam("include", "meta").get(SectionCalls.FOLDER + "/" + document);
        assertThat(read.statusCode()).as(read.asString()).isEqualTo(404);
        assertThat(edgeState(source)).as("the edge to the deleted document reads unresolved")
            .isEqualTo("unresolved");
        MoveCalls.Answer created = MoveCalls.create(OutlineCalls.Surface.REST, document);
        assertThat(created.status()).as("the address is free for a create: " + created.raw()).isEqualTo(201);
    }

    @Test
    void an_emptying_of_several_documents_answers_them_in_the_order_of_the_call() {
        trashed("empty-many-b");
        trashed("empty-many-a");
        trashed("empty-many-c");
        List<String> ids = List.of(id("empty-many-b"), id("empty-many-a"), id("empty-many-c"));

        MoveCalls.Answer emptied = empty(List.of("empty-many-c", "empty-many-a", "empty-many-b"));

        assertThat(emptied.status()).as(emptied.raw()).isEqualTo(200);
        assertThat(emptied.body().getList("addresses")).containsExactly(MoveCalls.address("empty-many-c"),
            MoveCalls.address("empty-many-a"), MoveCalls.address("empty-many-b"));
        for (String id : ids) {
            assertThat(counted(id)).isEqualTo("0|0|0|0|0");
        }
    }

    @Test
    void a_list_with_one_live_one_absent_or_one_former_address_deletes_none() {
        trashed("empty-atomic-a");
        trashed("empty-atomic-b");
        SectionCalls.document("empty-atomic-live");
        MoveCalls.redirect("empty-atomic-former", "empty-atomic-b");
        String rows = rows("empty-atomic-a", "empty-atomic-b", "empty-atomic-live");

        AdministrationCalls.refused(empty(List.of("empty-atomic-a", "empty-atomic-live", "empty-atomic-b")),
            "TRANSITION_REFUSED", 409, "empty");
        assertThat(rows("empty-atomic-a", "empty-atomic-b", "empty-atomic-live")).as("a live one: none deleted")
            .isEqualTo(rows);
        MoveCalls.Answer absent = empty(List.of("empty-atomic-a", "empty-atomic-absent", "empty-atomic-b"));
        AdministrationCalls.refused(absent, "NOT_FOUND", 404, "empty");
        assertThat(absent.body().getMap("data")).as("NOT_FOUND names no address").isNull();
        assertThat(rows("empty-atomic-a", "empty-atomic-b", "empty-atomic-live")).as("an absent one: none deleted")
            .isEqualTo(rows);
        MoveCalls.Answer former = empty(List.of("empty-atomic-a", "empty-atomic-former"));
        AdministrationCalls.refused(former, "ADDRESS_MOVED", 409, "empty");
        assertThat(rows("empty-atomic-a", "empty-atomic-b", "empty-atomic-live")).as("a former one: none deleted")
            .isEqualTo(rows);
    }

    @Test
    void a_document_moved_into_the_trash_after_the_list_was_drawn_up_stays_and_a_repeat_is_not_found() {
        trashed("empty-listed");
        List<String> list = List.of("empty-listed");
        trashed("empty-later");
        String later = documentRow("empty-later") + " " + hanging("empty-later");

        MoveCalls.Answer emptied = empty(list);

        assertThat(emptied.status()).as(emptied.raw()).isEqualTo(200);
        assertThat(documentRow("empty-later") + " " + hanging("empty-later")).as("the document the list does not "
            + "name stays in the trash").isEqualTo(later);
        AdministrationCalls.refused(empty(list), "NOT_FOUND", 404, "empty");
    }

    @Test
    void every_form_the_list_may_not_take_is_refused_and_nothing_is_deleted() {
        trashed("empty-form");
        String rows = rows("empty-form");
        String own = MoveCalls.address("empty-form");

        AdministrationCalls.refused(emptyIn(SectionCalls.SCOPE, Map.of()), "ARGUMENT_MISSING", 400, "empty");
        AdministrationCalls.refused(emptyIn(SectionCalls.SCOPE, Map.of("addresses", List.of())), "ARGUMENT_MISSING",
            400, "empty");
        List<String> tooMany = new ArrayList<>(IntStream.range(0, 200).mapToObj(n -> own + "-" + n).toList());
        tooMany.add(own);
        AdministrationCalls.refused(emptyIn(SectionCalls.SCOPE, Map.of("addresses", tooMany)), "ARGUMENT_INVALID",
            400, "empty");
        AdministrationCalls.refused(emptyIn(SectionCalls.SCOPE, Map.of("addresses", List.of(own, own))),
            "ARGUMENT_INVALID", 400, "empty");
        AdministrationCalls.refused(emptyIn(SectionCalls.SCOPE, Map.of("addresses", List.of(own + "/intro"))),
            "ARGUMENT_INVALID", 400, "empty");
        AdministrationCalls.refused(emptyIn(SectionCalls.SCOPE, Map.of("addresses",
            List.of("documents://" + DatabaseResource.LOCKED + "/default/empty-form"))), "ARGUMENT_INVALID", 400,
            "empty");
        AdministrationCalls.refused(emptyIn(SectionCalls.SCOPE, Map.of("addresses", List.of(own, 7))),
            "ARGUMENT_INVALID", 400, "empty");
        AdministrationCalls.refused(emptyIn(SectionCalls.SCOPE, Map.of("addresses", own)), "ARGUMENT_INVALID", 400,
            "empty");
        MoveCalls.Answer malformed = emptyIn(SectionCalls.SCOPE, Map.of("addresses", List.of(own + "-Upper")));
        AdministrationCalls.refused(malformed, "ADDRESS_MALFORMED", 400, "empty");
        assertThat(malformed.body().getList("data.offenders")).containsExactly("addresses");
        Map<String, Object> all = new HashMap<>();
        all.put("addresses", List.of(own));
        all.put("all", true);
        AdministrationCalls.refused(emptyIn(SectionCalls.SCOPE, all), "ARGUMENT_UNKNOWN", 400, "empty");
        MoveCalls.Answer notJson = MoveCalls.rest(SectionCalls.json().body("[\"" + own + "\"]")
            .post(AdministrationCalls.ADMIN + "/trash:empty"));
        MoveCalls.refused(OutlineCalls.Surface.REST, notJson, "PAYLOAD_MALFORMED", 400);
        MoveCalls.Answer query = MoveCalls.rest(SectionCalls.json().queryParam("all", "true")
            .body(SectionCalls.text(Map.of("addresses", List.of(own)))).post(AdministrationCalls.ADMIN
                + "/trash:empty"));
        AdministrationCalls.refused(query, "ARGUMENT_UNKNOWN", 400, "empty");

        assertThat(rows("empty-form")).as("nothing is deleted").isEqualTo(rows);
    }

    @Test
    void a_conflict_token_and_an_idempotency_key_sent_along_are_not_read() {
        trashed("empty-headers");

        Response emptied = SectionCalls.json().header("If-Match", "\"not-a-token\"").header("Idempotency-Key", "")
            .body(SectionCalls.text(Map.of("addresses", List.of(MoveCalls.address("empty-headers")))))
            .post(AdministrationCalls.ADMIN + "/trash:empty");

        assertThat(emptied.statusCode()).as(emptied.asString()).isEqualTo(200);
        assertThat(emptied.header("ETag")).as("an emptying answers no conflict token").isNull();
    }

    /** The row and what hangs on each of {@code documents}, as the store holds them. */
    private static String rows(String... documents) {
        StringBuilder rows = new StringBuilder();
        for (String document : documents) {
            rows.append(documentRow(document)).append(' ').append(hanging(document)).append('\n');
        }
        return rows.toString();
    }

    /** Every redirect of the scope every member sees, with its identity and both addresses. */
    private static String redirects() {
        return DatabaseResource.textAsRuntime(DatabaseResource.TENANT, DatabaseResource.WRITER, "SELECT count(*) || "
            + "':' || coalesce(string_agg(id || '/' || former_address || '/' || current_address, ',' ORDER BY id), '') "
            + "FROM redirect WHERE scope_id = '" + DatabaseResource.VISIBLE_ID + "'");
    }

    /** The state of the one edge out of the section intro of {@code source}, as a read of its edges computes it. */
    private static String edgeState(String source) {
        Response page = given().queryParam("include", "refs").get(SectionCalls.FOLDER + "/" + source + "/intro");
        assertThat(page.statusCode()).as(page.asString()).isEqualTo(200);
        List<String> states = page.jsonPath().getList("fields.edges.findAll { it.direction == 'outgoing' }.state");
        assertThat(states).as(page.asString()).hasSize(1);
        return states.get(0);
    }
}
