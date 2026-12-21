/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.adapter.payload;

import ai.kumbuka.documents.surface.AddressParser;
import ai.kumbuka.documents.surface.Arguments;
import ai.kumbuka.documents.surface.Emptying;
import ai.kumbuka.documents.surface.RefusalCode;
import ai.kumbuka.documents.surface.SurfaceException;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The form checks of the calls of the administration surface (C1.2, C1.3;
 * REA-0001 S12), decided without a scope: a restore and an unprotect read
 * their address and their idempotency key as the verbs do; an emptying takes
 * {@code addresses} alone, 1 to 200 complete addresses of documents of the
 * scope of its path, each once, and refuses every other form, naming
 * {@code addresses} and never an address.
 */
class AdministrationFormTest {

    private static final String SCOPE = "probe-documents";
    private static final String PREFIX = "documents://" + SCOPE + "/default/";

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

    private static void refused(ThrowingCallable call, RefusalCode code,
                                String offender) {
        assertThatThrownBy(call).isInstanceOfSatisfying(SurfaceException.class, refused -> {
            assertThat(refused.code()).isEqualTo(code);
            assertThat(refused.offenders()).containsExactly(offender);
        });
    }
}
