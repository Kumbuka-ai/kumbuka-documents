/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.adapter.payload;

import ai.kumbuka.documents.domain.AttachmentKind;
import ai.kumbuka.documents.domain.DigestCursor;
import ai.kumbuka.documents.domain.UnreferencedCursor;
import ai.kumbuka.documents.surface.AddressParser;
import ai.kumbuka.documents.surface.Arguments;
import ai.kumbuka.documents.surface.Emptying;
import ai.kumbuka.documents.surface.Erasure;
import ai.kumbuka.documents.surface.Unreferencing;
import ai.kumbuka.documents.surface.RefusalCode;
import ai.kumbuka.documents.surface.SurfaceException;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The form checks of the calls of the administration surface (C1.2, C1.3;
 * REA-0001 S12), decided without a scope: a restore and an unprotect read
 * their address and their idempotency key as the verbs do; an emptying takes
 * {@code addresses} alone, 1 to 200 complete addresses of documents of the
 * scope of its path, each once, and refuses every other form, naming
 * {@code addresses} and never an address. The query of the unreferenced
 * objects of the attachment store takes {@code page_size} and {@code after}
 * from the query alone, the page size from 1 to 200 and 50 where absent, the
 * cursor of its own form, any key under {@code file/} or {@code image/} of at
 * most 1024 bytes and without U+0000, a cursor of another call foreign and
 * any other text malformed; an erasure takes the kind and the digest of its path, a
 * kind {@code image} or {@code file} and a digest of 64 lower-case
 * hexadecimal digits, and refuses every other path with
 * {@code ADDRESS_MALFORMED} naming the part. The bounds and forms are written
 * here from the order that builds the two calls; the form of the key of the
 * cursor from the first review of that order, which widened it from the key
 * of an object to any key under the two kinds so that every call moves on
 * unless the last key it considers holds U+0000, in which case the call
 * fails.
 */
class AdministrationFormTest {

    private static final String SCOPE = "probe-documents";
    private static final String PREFIX = "documents://" + SCOPE + "/default/";
    private static final UUID TENANT = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final String DIGEST = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";

    @Test
    void a_restore_and_an_unprotect_read_their_address_token_and_key() {
        Arguments restore = AdministrationForm.restore(PREFIX + "guide", Optional.of("t"), Optional.of("key-1"));
        assertThat(restore.target()).isEqualTo(new AddressParser.Address(SCOPE, "default", "guide",
            Optional.empty()));
        assertThat(restore.conflictToken()).contains("t");
        assertThat(restore.idempotencyKey()).contains("key-1");

        Arguments unprotect = AdministrationForm.unprotect(PREFIX + "guide/intro", Optional.empty(),
            Optional.empty());
        assertThat(unprotect.section()).isEqualTo("intro");
        assertThat(unprotect.conflictToken()).as("a missing token is the object rule, decided later").isEmpty();
    }

    @Test
    void a_restore_and_an_unprotect_refuse_an_address_outside_the_grammar_and_a_key_outside_its_form() {
        refused(() -> AdministrationForm.restore(PREFIX + "Guide", Optional.empty(), Optional.empty()),
            RefusalCode.ADDRESS_MALFORMED, "address");
        refused(() -> AdministrationForm.unprotect(PREFIX + "guide/In-tro", Optional.empty(), Optional.empty()),
            RefusalCode.ADDRESS_MALFORMED, "address");
        refused(() -> AdministrationForm.restore(PREFIX + "guide", Optional.empty(), Optional.of("")),
            RefusalCode.ARGUMENT_INVALID, "idempotency_key");
        refused(() -> AdministrationForm.unprotect(PREFIX + "guide/intro", Optional.empty(),
            Optional.of("x".repeat(256))), RefusalCode.ARGUMENT_INVALID, "idempotency_key");
    }

    @Test
    void an_emptying_reads_its_addresses_in_the_order_of_the_call() {
        Emptying emptying = AdministrationForm.empty(SCOPE, Map.of("addresses", List.of(PREFIX + "b", PREFIX + "a")));

        assertThat(emptying.scope()).isEqualTo(SCOPE);
        assertThat(emptying.addresses()).extracting(AddressParser.Address::slug).containsExactly("b", "a");
        Map<String, Object> withNull = new HashMap<>();
        withNull.put("addresses", List.of(PREFIX + "a"));
        withNull.put("reason", null);
        assertThat(AdministrationForm.empty(SCOPE, withNull).addresses()).as("null is an absent member (C7.4)")
            .hasSize(1);
        List<String> most = IntStream.range(0, 200).mapToObj(n -> PREFIX + "d" + n).toList();
        assertThat(AdministrationForm.empty(SCOPE, Map.of("addresses", most)).addresses()).hasSize(200);
    }

    @Test
    void an_emptying_without_addresses_or_with_none_is_missing_them() {
        refused(() -> AdministrationForm.empty(SCOPE, Map.of()), RefusalCode.ARGUMENT_MISSING, "addresses");
        Map<String, Object> nulled = new HashMap<>();
        nulled.put("addresses", null);
        refused(() -> AdministrationForm.empty(SCOPE, nulled), RefusalCode.ARGUMENT_MISSING, "addresses");
        refused(() -> AdministrationForm.empty(SCOPE, Map.of("addresses", List.of())), RefusalCode.ARGUMENT_MISSING,
            "addresses");
    }

    @Test
    void an_emptying_refuses_every_other_form_of_its_list() {
        List<String> tooMany = IntStream.range(0, 201).mapToObj(n -> PREFIX + "d" + n).toList();
        refused(() -> AdministrationForm.empty(SCOPE, Map.of("addresses", tooMany)), RefusalCode.ARGUMENT_INVALID,
            "addresses");
        refused(() -> AdministrationForm.empty(SCOPE, Map.of("addresses", PREFIX + "a")),
            RefusalCode.ARGUMENT_INVALID, "addresses");
        refused(() -> AdministrationForm.empty(SCOPE, Map.of("addresses", List.of(PREFIX + "a", PREFIX + "a"))),
            RefusalCode.ARGUMENT_INVALID, "addresses");
        refused(() -> AdministrationForm.empty(SCOPE, Map.of("addresses", List.of(PREFIX + "a/intro"))),
            RefusalCode.ARGUMENT_INVALID, "addresses");
        refused(() -> AdministrationForm.empty(SCOPE, Map.of("addresses",
            List.of("documents://other-documents/default/a"))), RefusalCode.ARGUMENT_INVALID, "addresses");
        List<Object> notText = new ArrayList<>();
        notText.add(PREFIX + "a");
        notText.add(7);
        refused(() -> AdministrationForm.empty(SCOPE, Map.of("addresses", notText)), RefusalCode.ARGUMENT_INVALID,
            "addresses");
    }

    @Test
    void an_emptying_refuses_an_address_outside_the_grammar_as_the_verbs_do() {
        for (String outside : List.of(PREFIX + "Upper", "documents://" + SCOPE + "/default", "documents://" + SCOPE,
                "elsewhere://" + SCOPE + "/default/a", PREFIX + "a/b/c")) {
            refused(() -> AdministrationForm.empty(SCOPE, Map.of("addresses", List.of(outside))),
                RefusalCode.ADDRESS_MALFORMED, "addresses");
        }
        refused(() -> AdministrationForm.empty("Probe", Map.of("addresses", List.of(PREFIX + "a"))),
            RefusalCode.ADDRESS_MALFORMED, "scope");
    }

    @Test
    void an_emptying_takes_no_other_member() {
        assertThatThrownBy(() -> AdministrationForm.empty(SCOPE, Map.of("addresses", List.of(PREFIX + "a"),
                "all", true)))
            .isInstanceOfSatisfying(SurfaceException.class, refused -> {
                assertThat(refused.code()).isEqualTo(RefusalCode.ARGUMENT_UNKNOWN);
                assertThat(refused.accepts()).containsExactly("addresses");
            });
    }

    @Test
    void the_query_of_the_unreferenced_objects_reads_its_page_size_and_its_cursor_from_the_query() {
        String key = "image/" + DIGEST;
        String cursor = new UnreferencedCursor(TENANT, SCOPE, key).write();

        Unreferencing first = AdministrationForm.unreferenced(SCOPE, Map.of());
        assertThat(first.size()).as("50 where the call names none").isEqualTo(50);
        assertThat(first.after()).isEmpty();
        Unreferencing next = AdministrationForm.unreferenced(SCOPE, Map.of("page_size", List.of("200"),
            "after", List.of(cursor)));
        assertThat(next.size()).isEqualTo(200);
        assertThat(next.after().map(UnreferencedCursor::lastKey)).contains(key);
        assertThat(next.scope()).isEqualTo(SCOPE);
        assertThat(AdministrationForm.unreferenced(SCOPE, Map.of("page_size", List.of("1"))).size()).isEqualTo(1);
    }

    @Test
    void the_query_of_the_unreferenced_objects_refuses_a_page_size_outside_its_bounds_and_another_argument() {
        for (String size : List.of("0", "201", "-1", "1.5", "fifty", "")) {
            refused(() -> AdministrationForm.unreferenced(SCOPE, Map.of("page_size", List.of(size))),
                RefusalCode.PAGE_SIZE_REJECTED, "page_size");
        }
        assertThatThrownBy(() -> AdministrationForm.unreferenced(SCOPE, Map.of("kind", List.of("image"))))
            .isInstanceOfSatisfying(SurfaceException.class, refused -> {
                assertThat(refused.code()).isEqualTo(RefusalCode.ARGUMENT_UNKNOWN);
                assertThat(refused.accepts()).containsExactly("page_size", "after");
            });
        refused(() -> AdministrationForm.unreferenced("Probe", Map.of()), RefusalCode.ADDRESS_MALFORMED, "scope");
    }

    @Test
    void the_query_of_the_unreferenced_objects_refuses_a_cursor_of_another_call_as_foreign_and_any_other_text() {
        String catalogue = new DigestCursor(TENANT, SCOPE, "default", "guide").write();
        refused(() -> AdministrationForm.unreferenced(SCOPE, Map.of("after", List.of(catalogue))),
            RefusalCode.CURSOR_FOREIGN, "after");
        for (String text : List.of("not a cursor", encode("a2|" + TENANT + "|" + SCOPE + "|export/x"),
                encode("a2|" + TENANT + "|" + SCOPE + "|export/" + DIGEST),
                encode("a2|" + TENANT + "|" + SCOPE + "|files/" + DIGEST),
                encode("a2|" + TENANT + "|" + SCOPE + "|file/" + "a".repeat(1020)),
                encode("a2|" + TENANT + "|" + SCOPE + "|file/z\u0000"),
                encode("a1|" + TENANT + "|" + SCOPE + "|file/" + DIGEST))) {
            refused(() -> AdministrationForm.unreferenced(SCOPE, Map.of("after", List.of(text))),
                RefusalCode.CURSOR_MALFORMED, "after");
        }
    }

    @Test
    void an_erasure_reads_the_kind_and_the_digest_of_its_path() {
        assertThat(AdministrationForm.erasure(SCOPE, "image", DIGEST))
            .isEqualTo(new Erasure(SCOPE, AttachmentKind.IMAGE, DIGEST));
        assertThat(AdministrationForm.erasure(SCOPE, "file", DIGEST))
            .isEqualTo(new Erasure(SCOPE, AttachmentKind.FILE, DIGEST));
    }

    @Test
    void an_erasure_refuses_a_kind_other_than_image_and_file_and_a_digest_outside_its_form() {
        for (String kind : List.of("export", "Image", "files", "")) {
            refused(() -> AdministrationForm.erasure(SCOPE, kind, DIGEST), RefusalCode.ADDRESS_MALFORMED, "kind");
        }
        for (String digest : List.of(DIGEST.substring(1), DIGEST + "0", DIGEST.toUpperCase(java.util.Locale.ROOT),
                DIGEST.substring(0, 63) + "g", "")) {
            refused(() -> AdministrationForm.erasure(SCOPE, "file", digest), RefusalCode.ADDRESS_MALFORMED,
                "sha256");
        }
        refused(() -> AdministrationForm.erasure("Probe", "file", DIGEST), RefusalCode.ADDRESS_MALFORMED, "scope");
    }

    private static String encode(String text) {
        return java.util.Base64.getUrlEncoder().withoutPadding()
            .encodeToString(text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    private static void refused(ThrowingCallable call, RefusalCode code,
                                String offender) {
        assertThatThrownBy(call).isInstanceOfSatisfying(SurfaceException.class, refused -> {
            assertThat(refused.code()).isEqualTo(code);
            assertThat(refused.offenders()).containsExactly(offender);
        });
    }
}
