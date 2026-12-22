/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.adapter.payload;

import ai.kumbuka.documents.surface.Arguments;
import ai.kumbuka.documents.surface.Caller;
import ai.kumbuka.documents.surface.RefusalCode;
import ai.kumbuka.documents.surface.SurfaceException;
import ai.kumbuka.documents.surface.Verb;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The form checks of {@code tag_attach} and {@code tag_detach}, once for both
 * adapters (C1.2, C7.4, C7.8; ADR-0054 C17, C18): the address of a document or
 * a section and the token, both required and nothing else; the token a text
 * of the form {@code ^[a-z0-9][a-z0-9:-]{0,62}$}, refused and never folded;
 * an address that names a folder truncated.
 */
class TagFormTest {

    private static final Caller ASSISTANT = new Caller("probe-writer", Set.of("owner"), true);
    private static final String DOCUMENT = "documents://probe-documents/default/guide";
    private static final List<Verb> VERBS = List.of(Verb.TAG_ATTACH, Verb.TAG_DETACH);

    @Test
    void a_tag_call_takes_the_address_of_a_document_or_a_section_and_the_token() {
        for (Verb verb : VERBS) {
            for (String address : List.of(DOCUMENT, DOCUMENT + "/intro")) {
                for (String token : List.of("a", "0", "status:open", "component:api-v2", "a".repeat(63))) {
                    Arguments arguments = ArgumentForm.close(verb, sent(address, token), ASSISTANT);
                    assertThat(arguments.token()).as(verb + " " + token).isEqualTo(token);
                    assertThat(arguments.target().toString()).isEqualTo(address);
                    assertThat(arguments.conflictToken()).isEmpty();
                    assertThat(arguments.idempotencyKey()).isEmpty();
                }
            }
        }
    }

    @Test
    void every_other_form_of_the_token_is_refused_naming_tag() {
        for (Verb verb : VERBS) {
            for (Object token : List.of("", "A", "Status:open", "status_open", "-status", ":status", "status open",
                    "a".repeat(64), "statüs", 7, true, List.of("status"), Map.of("tag", "status"))) {
                refused(() -> ArgumentForm.close(verb, sent(DOCUMENT, token), ASSISTANT), RefusalCode.ARGUMENT_INVALID,
                    List.of("tag"));
            }
            Map<String, Object> missing = sent(DOCUMENT, null);
            refused(() -> ArgumentForm.close(verb, missing, ASSISTANT), RefusalCode.ARGUMENT_MISSING, List.of("tag"));
            missing.remove("tag");
            refused(() -> ArgumentForm.close(verb, missing, ASSISTANT), RefusalCode.ARGUMENT_MISSING, List.of("tag"));
        }
    }

    @Test
    void a_tag_call_takes_no_other_argument() {
        for (Verb verb : VERBS) {
            for (String other : List.of("conflict_token", "idempotency_key", "fields", "tags", "scope")) {
                Map<String, Object> sent = sent(DOCUMENT, "status");
                sent.put(other, "x");
                assertThatThrownBy(() -> ArgumentForm.close(verb, sent, ASSISTANT)).as(verb + " " + other)
                    .isInstanceOfSatisfying(SurfaceException.class, refused -> {
                        assertThat(refused.code()).isEqualTo(RefusalCode.ARGUMENT_UNKNOWN);
                        assertThat(refused.accepts()).containsExactly("address", "tag");
                    });
            }
            Map<String, Object> nothing = new HashMap<>();
            refused(() -> ArgumentForm.close(verb, nothing, ASSISTANT), RefusalCode.ARGUMENT_MISSING,
                List.of("address", "tag"));
        }
    }

    @Test
    void an_address_that_names_a_folder_is_truncated() {
        for (Verb verb : VERBS) {
            assertThatThrownBy(() -> ArgumentForm.close(verb, sent("documents://probe-documents/default",
                    "status"), ASSISTANT))
                .isInstanceOfSatisfying(SurfaceException.class, refused -> {
                    assertThat(refused.code()).isEqualTo(RefusalCode.ADDRESS_TRUNCATED);
                    assertThat(refused.accepts()).containsExactly("documents_create", "documents_query");
                });
            refused(() -> ArgumentForm.close(verb, sent("documents://probe-documents/default/Guide", "status"),
                ASSISTANT), RefusalCode.ADDRESS_MALFORMED, List.of("address"));
        }
    }

    private static Map<String, Object> sent(String address, Object token) {
        Map<String, Object> sent = new HashMap<>();
        sent.put("address", address);
        sent.put("tag", token);
        return sent;
    }

    private static void refused(org.assertj.core.api.ThrowableAssert.ThrowingCallable call, RefusalCode code,
                                List<String> offenders) {
        assertThatThrownBy(call).isInstanceOfSatisfying(SurfaceException.class, refused -> {
            assertThat(refused.code()).isEqualTo(code);
            assertThat(refused.offenders()).containsExactlyElementsOf(offenders);
        });
    }
}
