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

import java.util.Map;

import static ai.kumbuka.documents.contract.AdministrationCalls.protectedSection;
import static ai.kumbuka.documents.contract.AdministrationCalls.unprotect;
import static ai.kumbuka.documents.contract.LifecycleCalls.answered;
import static ai.kumbuka.documents.contract.LifecycleCalls.curate;
import static ai.kumbuka.documents.contract.LifecycleCalls.sectionRow;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Lifting the protection of a section on the administration surface, against
 * the running service and PostgreSQL under the real roles (C22.3; REA-0001
 * S10), by the owner from the console without a delegated identity: the
 * protection goes, the time and the token move and the version stays, and the
 * section takes a write and a curate again; a section not protected moves
 * nothing and is answered as it stands; an archived section is admitted; a
 * section of a document in the trash is refused with {@code TRANSITION_REFUSED}
 * and nothing is written; a repeated idempotency key answers the section as it
 * stands, as for a protect.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
@OidcSecurity(claims = @Claim(key = "azp", value = WithoutRealm.CONSOLE))
class SectionUnprotectIT {

    private static final String REPEATED = "unprotect-repeated";

    @Test
    void an_unprotect_lifts_the_protection_and_the_section_takes_a_write_and_a_curate_again() {
        String document = "unprotect-lift";
        SectionCalls.document(document);
        String token = protectedSection(document, "intro");
        String before = sectionRow(document, "intro");
        assertThat(before).startsWith("active|-|-|true|live|1|");

        MoveCalls.Answer lifted = unprotect(document + "/intro", token, null);

        assertThat(lifted.status()).as(lifted.raw()).isEqualTo(200);
        assertThat(lifted.body().getString("address")).isEqualTo(MoveCalls.address(document + "/intro"));
        assertThat(lifted.body().getBoolean("fields.protected")).isFalse();
        assertThat(lifted.body().getLong("fields.version")).as("the version counts the content").isEqualTo(1);
        assertThat(lifted.body().getString("conflict_token")).as("the token moves").isNotEqualTo(token);
        assertThat(lifted.body().getList("next.call")).containsExactly("read");
        assertThat(sectionRow(document, "intro")).startsWith("active|-|-|false|live|1|");

        Response written = SectionCalls.write(document, "intro", lifted.body().getString("conflict_token"),
            Map.of("body", "Changed"));
        assertThat(written.statusCode()).as("the section takes a write again: " + written.asString()).isEqualTo(200);
        MoveCalls.Answer curated = answered(Surface.REST, curate(Surface.REST, document + "/intro",
            written.jsonPath().getString("conflict_token"), Map.of("availability", "inactive")));
        assertThat(curated.body().getString("fields.availability")).isEqualTo("inactive");
    }

    @Test
    void a_section_not_protected_moves_nothing_and_is_answered_as_it_stands() {
        String document = "unprotect-open";
        SectionCalls.document(document);
        String token = SectionCalls.laid(document, "intro", "Intro", "Body").getString("conflict_token");
        String before = sectionRow(document, "intro");

        MoveCalls.Answer answered = unprotect(document + "/intro", token, null);

        assertThat(answered.status()).as(answered.raw()).isEqualTo(200);
        assertThat(answered.body().getString("conflict_token")).as("nothing moves").isEqualTo(token);
        assertThat(sectionRow(document, "intro")).isEqualTo(before);
    }

    @Test
    void an_archived_and_protected_section_is_admitted() {
        String document = "unprotect-archived";
        SectionCalls.document(document);
        String token = SectionCalls.laid(document, "intro", "Intro", "Body").getString("conflict_token");
        String archived = answered(Surface.REST, curate(Surface.REST, document + "/intro", token,
            Map.of("availability", "archived"))).body().getString("conflict_token");
        String guarded = answered(Surface.REST, LifecycleCalls.protect(Surface.REST, document + "/intro", archived))
            .body().getString("conflict_token");

        MoveCalls.Answer lifted = unprotect(document + "/intro", guarded, null);

        assertThat(lifted.status()).as(lifted.raw()).isEqualTo(200);
        assertThat(lifted.body().getBoolean("fields.protected")).isFalse();
        assertThat(lifted.body().getString("fields.availability")).as("it stays archived").isEqualTo("archived");
        assertThat(sectionRow(document, "intro")).startsWith("archived|-|-|false|live|1|");
    }

    @Test
    void a_section_of_a_document_in_the_trash_is_refused_and_nothing_is_written() {
        String document = "unprotect-trashed";
        SectionCalls.document(document);
        String token = protectedSection(document, "intro");
        LifecycleCalls.answered(Surface.REST, LifecycleCalls.trash(Surface.REST, document,
            SectionCalls.head(document).getString("conflict_token")));
        String before = sectionRow(document, "intro");

        MoveCalls.Answer refused = unprotect(document + "/intro", token, null);

        AdministrationCalls.refused(refused, "TRANSITION_REFUSED", 409, "unprotect");
        assertThat(sectionRow(document, "intro")).as("the section is untouched").isEqualTo(before);
    }

    @Test
    void a_repeated_key_answers_the_section_as_it_stands_and_changes_nothing_a_second_time() {
        String document = "unprotect-repeat";
        SectionCalls.document(document);
        String token = protectedSection(document, "intro");

        MoveCalls.Answer first = unprotect(document + "/intro", token, REPEATED);
        assertThat(first.status()).as(first.raw()).isEqualTo(200);
        String row = sectionRow(document, "intro");
        MoveCalls.Answer again = unprotect(document + "/intro", token, REPEATED);

        assertThat(again.status()).as(again.raw()).isEqualTo(200);
        assertThat(again.body().getString("conflict_token")).isEqualTo(first.body().getString("conflict_token"));
        assertThat(sectionRow(document, "intro")).as("nothing changed a second time").isEqualTo(row);

        String otherToken = protectedSection(document, "other");
        MoveCalls.Answer reused = unprotect(document + "/other", otherToken, REPEATED);
        AdministrationCalls.refused(reused, "IDEMPOTENCY_KEY_REUSED", 409, "unprotect");
        assertThat(sectionRow(document, "other")).as("the other section stays protected").contains("|true|");
    }
}
