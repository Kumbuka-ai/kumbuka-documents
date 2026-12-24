/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.contract;

import ai.kumbuka.documents.DatabaseResource;
import ai.kumbuka.documents.ObjectStoreResource;
import ai.kumbuka.documents.WithoutRealm;
import ai.kumbuka.documents.contract.OutlineCalls.Surface;
import ai.kumbuka.documents.platform.CallerPermissions;
import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.ClaimType;
import io.quarkus.test.security.oidc.OidcSecurity;
import io.restassured.response.Response;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static ai.kumbuka.documents.contract.AdministrationCalls.empty;
import static ai.kumbuka.documents.contract.AdministrationCalls.restore;
import static ai.kumbuka.documents.contract.AdministrationCalls.unprotect;
import static ai.kumbuka.documents.contract.LifecycleCalls.documentRow;
import static ai.kumbuka.documents.contract.LifecycleCalls.hanging;
import static ai.kumbuka.documents.contract.LifecycleCalls.sectionRow;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The reserved path of the five calls of the administration surface that take
 * it (REA-0001 S9; DEC-0053 C1 to C3; ADR-0050 C14, C21; ADR-0053 C5, C6,
 * C10), against the running service and SeaweedFS, the claims of the caller's
 * token handed on by the bearer path as a verified token's are: a token with
 * {@code act} from the console, a token of another client without
 * {@code act}, and a token without {@code azp} are each refused with
 * {@code ACTOR_DELEGATED} on restore, unprotect, empty, the query of the
 * unreferenced objects of the attachment store and the erasure of one,
 * though the caller holds {@code owner}, and nothing is written or erased; a
 * token of the console without {@code act} is admitted; the reader from the
 * console is refused with {@code SCOPE_READ_ONLY}, the permission before the
 * reserved path. A content verb is not touched by it: the same token without
 * {@code azp} moves a document into the trash.
 *
 * <p>The objects of each case are laid down past every policy, as the
 * superuser, in the trash and protected, so that the cases do not depend on
 * the calls of the caller under test.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@WithTestResource(ObjectStoreResource.class)
@TestProfile(WithoutRealm.class)
class ReservedPathIT {

    private static final String TOKEN = "2026-12-21T06:00:00Z";
    private static final List<String> CASES = List.of("actor", "client", "unnamed", "console", "reader");

    @BeforeAll
    static void layDownAnObjectPerCase() {
        for (String name : CASES) {
            AdministrationCalls.seeded(DatabaseResource.TENANT, DatabaseResource.VISIBLE_ID, "reserved-" + name,
                TOKEN);
        }
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    @OidcSecurity(claims = {@Claim(key = "azp", value = WithoutRealm.CONSOLE),
        @Claim(key = "act", value = "{\"sub\":\"probe-agent\"}", type = ClaimType.JSON_OBJECT)})
    void a_token_of_the_console_with_an_actor_is_refused_on_every_call_and_nothing_is_written() {
        delegated("reserved-actor");
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    @OidcSecurity(claims = @Claim(key = "azp", value = WithoutRealm.OTHER_CLIENT))
    void a_token_of_another_client_without_an_actor_is_refused_on_every_call_and_nothing_is_written() {
        delegated("reserved-client");
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    @OidcSecurity(claims = @Claim(key = "scope", value = "openid"))
    void a_token_without_a_client_is_refused_on_every_call_and_takes_a_content_verb_as_before() {
        delegated("reserved-unnamed");

        String document = "reserved-unnamed-verb";
        String token = SectionCalls.document(document).getString("conflict_token");
        MoveCalls.Answer trashed = LifecycleCalls.trash(Surface.REST, document, token);
        assertThat(trashed.status()).as("a content verb is no reserved act: " + trashed.raw()).isEqualTo(200);
        assertThat(documentRow(document)).startsWith("trashed|");
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
    @OidcSecurity(claims = @Claim(key = "azp", value = WithoutRealm.CONSOLE))
    void a_token_of_the_console_without_an_actor_is_admitted_on_every_call() {
        String document = "reserved-console";
        MoveCalls.Answer lifted = unprotect(document + "/intro", TOKEN, null);
        assertThat(lifted.status()).as(lifted.raw()).isEqualTo(409);
        assertThat(lifted.reason()).as("a section of a document in the trash: past the reserved path, the state "
            + "decides").isEqualTo("TRANSITION_REFUSED");
        MoveCalls.Answer restored = restore(document, TOKEN, null);
        assertThat(restored.status()).as(restored.raw()).isEqualTo(200);
        MoveCalls.Answer opened = unprotect(document + "/intro", TOKEN, null);
        assertThat(opened.status()).as(opened.raw()).isEqualTo(200);
        assertThat(opened.body().getBoolean("fields.protected")).isFalse();
        String token = LifecycleCalls.answered(Surface.REST, LifecycleCalls.trash(Surface.REST, document,
            restored.body().getString("conflict_token"))).body().getString("conflict_token");
        assertThat(token).isNotEmpty();
        MoveCalls.Answer emptied = empty(List.of(document));
        assertThat(emptied.status()).as(emptied.raw()).isEqualTo(200);
        assertThat(SectionCalls.count("SELECT count(*) FROM document WHERE slug = '" + document + "'")).isZero();

        String key = laid("console");
        Response listed = AttachmentCalls.unreferenced(DatabaseResource.VISIBLE, Map.of("page_size", 200));
        assertThat(listed.statusCode()).as(listed.asString()).isEqualTo(200);
        Response erased = AttachmentCalls.erased(DatabaseResource.VISIBLE, "file", key.substring("file/".length()));
        assertThat(erased.statusCode()).as(erased.asString()).isEqualTo(200);
        assertThat(ObjectStoreResource.keys(AttachmentCalls.visibleBucket())).doesNotContain(key);
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.READER, augmentors = CallerPermissions.class)
    @OidcSecurity(claims = @Claim(key = "azp", value = WithoutRealm.CONSOLE))
    void the_reader_from_the_console_is_refused_with_scope_read_only_on_every_call() {
        String document = "reserved-reader";
        String rows = rows(document);

        AdministrationCalls.refused(restore(document, TOKEN, null), "SCOPE_READ_ONLY", 403, "restore");
        AdministrationCalls.refused(unprotect(document + "/intro", TOKEN, null), "SCOPE_READ_ONLY", 403,
            "unprotect");
        AdministrationCalls.refused(empty(List.of(document)), "SCOPE_READ_ONLY", 403, "empty");
        assertThat(rows(document)).as("nothing is written").isEqualTo(rows);
        String key = laid("reader");
        AttachmentCalls.refused(AttachmentCalls.unreferenced(DatabaseResource.VISIBLE, Map.of()), "SCOPE_READ_ONLY",
            403, "unreferenced");
        AttachmentCalls.refused(AttachmentCalls.erased(DatabaseResource.VISIBLE, "file",
            key.substring("file/".length())), "SCOPE_READ_ONLY", 403, "erase");
        assertThat(ObjectStoreResource.keys(AttachmentCalls.visibleBucket())).as("nothing is erased").contains(key);
    }

    /**
     * That restore, unprotect and empty of {@code document}, the query of the
     * unreferenced objects and the erasure of an object laid down for it are
     * each refused ACTOR_DELEGATED, with no data, and nothing is written or
     * erased.
     */
    private static void delegated(String document) {
        String rows = rows(document);

        for (MoveCalls.Answer refused : List.of(restore(document, TOKEN, null),
                unprotect(document + "/intro", TOKEN, null), empty(List.of(document)))) {
            MoveCalls.refused(Surface.REST, refused, "ACTOR_DELEGATED", 403);
            assertThat(refused.body().getMap("data")).as("no data beyond attempted (C8.7)").containsOnlyKeys(
                "attempted");
        }
        assertThat(rows(document)).as("nothing is written, though the caller holds owner").isEqualTo(rows);

        String key = laid(document);
        Response listed = AttachmentCalls.unreferenced(DatabaseResource.VISIBLE, Map.of());
        Response erased = AttachmentCalls.erased(DatabaseResource.VISIBLE, "file", key.substring("file/".length()));
        AttachmentCalls.refused(listed, "ACTOR_DELEGATED", 403, "unreferenced");
        AttachmentCalls.refused(erased, "ACTOR_DELEGATED", 403, "erase");
        for (Response refused : List.of(listed, erased)) {
            assertThat(refused.jsonPath().getMap("data")).as("no data beyond attempted (C8.7)")
                .containsOnlyKeys("attempted");
        }
        assertThat(ObjectStoreResource.keys(AttachmentCalls.visibleBucket())).as("nothing is erased").contains(key);
    }

    /** Lays down, past the service, an object of its own in the bucket of the scope every member sees; its key. */
    private static String laid(String unique) {
        byte[] bytes = ("reserved path " + unique).getBytes(StandardCharsets.US_ASCII);
        String key = "file/" + AttachmentCalls.sha256(bytes);
        ObjectStoreResource.lay(AttachmentCalls.visibleBucket(), key, bytes, "text/plain");
        return key;
    }

    /** The document, its section and what hangs on it, as the store holds them. */
    private static String rows(String document) {
        return documentRow(document) + " " + sectionRow(document, "intro") + " " + hanging(document);
    }
}
