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
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import static ai.kumbuka.documents.contract.AdministrationCalls.restore;
import static ai.kumbuka.documents.contract.AdministrationCalls.trashed;
import static ai.kumbuka.documents.contract.LifecycleCalls.documentRow;
import static ai.kumbuka.documents.contract.LifecycleCalls.hanging;
import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The restore of a document from the trash on the administration surface,
 * against the running service and PostgreSQL under the real roles, with the
 * platform's read contract staged (C22.3; REA-0001 S10, A5), by the owner from
 * the console without a delegated identity, whose claims the bearer path hands
 * on as it does a verified token's: its existence becomes {@code live}, its
 * {@code trashed_by} and {@code trashed_at} empty, its time and its token move
 * and its version stays; its folder, slug and address stay; no row of its
 * sections, edges, attachment references or of the redirects changes; it is
 * listed by query again and its edges come back among the incoming edges of
 * their targets; a section of it takes a write again. A live document is
 * refused with {@code TRANSITION_REFUSED} and nothing is written. A repeated
 * idempotency key answers the document as it stands and changes nothing a
 * second time, as for a trash.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
@OidcSecurity(claims = @Claim(key = "azp", value = WithoutRealm.CONSOLE))
class DocumentRestoreIT {

    private static final String REPEATED = "restore-repeated";

    @Test
    void a_restore_brings_the_document_back_live_and_keeps_every_row_that_hangs_on_it() {
        String document = "restore-back";
        String target = "restore-back-target";
        SectionCalls.document(target);
        SectionCalls.document(document);
        SectionCalls.laid(document, "intro", "Intro", "See " + MoveCalls.address(target) + " and ![x](/attachments/"
            + SectionCalls.SCOPE + "/image/" + "d4".repeat(32) + ").");
        MoveCalls.redirect(document + "-former", document);
        String incoming = "incoming " + MoveCalls.address(document + "/intro");
        assertThat(edges(target)).contains(incoming);
        JsonPath live = SectionCalls.head(document);
        String token = LifecycleCalls.answered(Surface.REST, LifecycleCalls.trash(Surface.REST, document,
            live.getString("conflict_token"))).body().getString("conflict_token");
        JsonPath inTrash = SectionCalls.head(document);
        String hanging = hanging(document);
        assertThat(listed()).doesNotContain(MoveCalls.address(document));
        assertThat(edges(target)).as("in the trash, its edge leaves the incoming edges").doesNotContain(incoming);

        MoveCalls.Answer restored = restore(document, token, null);

        assertThat(restored.status()).as(restored.raw()).isEqualTo(200);
        assertThat(restored.body().getString("address")).isEqualTo(MoveCalls.address(document));
        assertThat(restored.body().getString("fields.existence")).isEqualTo("live");
        assertThat(restored.body().getMap("fields")).as("a live document carries no member of the trash (C7.2)")
            .doesNotContainKeys("trashed_by", "trashed_at");
        assertThat(restored.body().getLong("fields.version")).as("the version counts the content")
            .isEqualTo(live.getLong("fields.version"));
        assertThat(restored.body().getString("conflict_token")).as("the token moves").isNotEqualTo(token);
        assertThat(restored.body().getString("fields.updated_at")).isNotEqualTo(inTrash.getString("fields.updated_at"));
        assertThat(restored.body().getList("next.call")).containsExactly("read");
        Response raw = given().queryParam("include", "meta").get(SectionCalls.FOLDER + "/" + document);
        assertThat(raw.header("ETag")).isEqualTo("\"" + restored.body().getString("conflict_token") + "\"");
        assertThat(documentRow(document)).startsWith("live|-|-|" + live.getLong("fields.version") + "|");
        assertThat(SectionCalls.head(document).getString("fields.title")).isEqualTo(live.getString("fields.title"));
        assertThat(hanging(document)).as("no section, edge, attachment reference or redirect changed")
            .isEqualTo(hanging);
        assertThat(listed()).as("query lists it again").contains(MoveCalls.address(document));
        assertThat(edges(target)).as("its edge is among the incoming edges of its target again").contains(incoming);

        Response written = SectionCalls.write(document, "intro", SectionCalls.section(document, "intro")
            .getString("conflict_token"), Map.of("title", "Intro, again"));
        assertThat(written.statusCode()).as("a section of it takes a write again: " + written.asString())
            .isEqualTo(200);
    }

    @Test
    void a_live_document_is_refused_and_nothing_is_written() {
        String document = "restore-live";
        String token = SectionCalls.document(document).getString("conflict_token");
        String row = documentRow(document);

        MoveCalls.Answer refused = restore(document, token, null);

        AdministrationCalls.refused(refused, "TRANSITION_REFUSED", 409, "restore");
        assertThat(documentRow(document)).as("the document is untouched").isEqualTo(row);
    }

    @Test
    void a_repeated_key_answers_the_document_as_it_stands_and_restores_nothing_a_second_time() {
        String document = "restore-repeat";
        String token = trashed(document);

        MoveCalls.Answer first = restore(document, token, REPEATED);
        assertThat(first.status()).as(first.raw()).isEqualTo(200);
        String row = documentRow(document);
        MoveCalls.Answer again = restore(document, token, REPEATED);

        assertThat(again.status()).as(again.raw()).isEqualTo(200);
        assertThat(again.body().getString("conflict_token")).isEqualTo(first.body().getString("conflict_token"));
        assertThat(documentRow(document)).as("nothing changed a second time").isEqualTo(row);

        String other = "restore-repeat-other";
        String otherToken = trashed(other);
        MoveCalls.Answer reused = restore(other, otherToken, REPEATED);
        AdministrationCalls.refused(reused, "IDEMPOTENCY_KEY_REUSED", 409, "restore");
        assertThat(documentRow(other)).as("the other document stays in the trash").startsWith("trashed|");
    }

    /** The addresses query lists on the first page of 200 of the folder default, sorted by creation, newest first. */
    private static List<String> listed() {
        Response page = given().queryParam("target", "document").queryParam("page_size", 200)
            .queryParam("sort", "created_at").queryParam("direction", "desc").get(SectionCalls.FOLDER);
        assertThat(page.statusCode()).as(page.asString()).isEqualTo(200);
        return page.jsonPath().getList("objects.address");
    }

    /** The edges of {@code document}'s first page, each as {@code direction source}. */
    private static List<String> edges(String document) {
        Response page = given().queryParam("include", "refs").get(SectionCalls.FOLDER + "/" + document);
        assertThat(page.statusCode()).as(page.asString()).isEqualTo(200);
        List<String> directions = page.jsonPath().getList("fields.edges.direction");
        List<String> sources = page.jsonPath().getList("fields.edges.source");
        return IntStream.range(0, directions.size())
            .mapToObj(i -> directions.get(i) + " " + sources.get(i)).toList();
    }
}
