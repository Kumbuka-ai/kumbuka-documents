/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.adapter.payload;

import ai.kumbuka.documents.domain.DocumentDraft;
import ai.kumbuka.documents.surface.Arguments;
import ai.kumbuka.documents.surface.Caller;
import ai.kumbuka.documents.surface.RefusalCode;
import ai.kumbuka.documents.surface.SurfaceException;
import ai.kumbuka.documents.surface.Verb;
import org.assertj.core.api.ThrowableAssert;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The form checks of the two calls (C1.2): closed against the declaration, in their declared form. */
class ArgumentFormTest {

    private static final Caller ASSISTANT = new Caller("probe-writer", Set.of("owner"), true);

    @Test
    void a_create_in_its_declared_form_is_read_into_its_draft() {
        Arguments arguments = ArgumentForm.close(Verb.CREATE, create(), ASSISTANT);

        assertThat(arguments.scope()).isEqualTo("probe-documents");
        assertThat(arguments.laid()).isEqualTo(new DocumentDraft("default", "guide", "The guide", "How to begin",
            "en"));
        assertThat(arguments.idempotencyKey()).contains("key-1");
    }

    @Test
    void a_create_without_a_folder_is_refused_and_never_given_one() {
        Map<String, Object> sent = create();
        sent.remove("folder");

        refused(() -> ArgumentForm.close(Verb.CREATE, sent, ASSISTANT), RefusalCode.ARGUMENT_MISSING,
            List.of("folder"));
    }

    @Test
    void a_create_without_a_required_field_names_it_by_its_path() {
        Map<String, Object> sent = create();
        sent.put("fields", Map.of("title", "The guide"));

        refused(() -> ArgumentForm.close(Verb.CREATE, sent, ASSISTANT), RefusalCode.ARGUMENT_MISSING,
            List.of("fields.purpose", "fields.language"));
    }

    @Test
    void a_title_over_200_characters_is_refused() {
        Map<String, Object> sent = create();
        sent.put("fields", Map.of("title", "t".repeat(201), "purpose", "p", "language", "en"));

        refused(() -> ArgumentForm.close(Verb.CREATE, sent, ASSISTANT), RefusalCode.ARGUMENT_INVALID,
            List.of("fields.title"));

        sent.put("fields", Map.of("title", "t".repeat(200), "purpose", "p", "language", "en"));
        assertThat(ArgumentForm.close(Verb.CREATE, sent, ASSISTANT).laid().title()).hasSize(200);
    }

    @Test
    void an_upper_case_slug_is_refused_and_never_folded() {
        Map<String, Object> sent = create();
        sent.put("slug", "Guide");

        refused(() -> ArgumentForm.close(Verb.CREATE, sent, ASSISTANT), RefusalCode.ADDRESS_MALFORMED,
            List.of("slug"));
    }

    @Test
    void a_slug_over_63_characters_is_refused() {
        Map<String, Object> sent = create();
        sent.put("slug", "g".repeat(64));

        refused(() -> ArgumentForm.close(Verb.CREATE, sent, ASSISTANT), RefusalCode.ADDRESS_MALFORMED,
            List.of("slug"));
    }

    @Test
    void a_language_outside_the_tag_form_is_refused() {
        Map<String, Object> sent = create();
        sent.put("fields", Map.of("title", "t", "purpose", "p", "language", "English"));

        refused(() -> ArgumentForm.close(Verb.CREATE, sent, ASSISTANT), RefusalCode.ARGUMENT_INVALID,
            List.of("fields.language"));
    }

    @Test
    void an_argument_the_declaration_does_not_name_is_refused_with_what_the_call_accepts() {
        Map<String, Object> sent = create();
        sent.put("as_of", "2026-12-01");

        assertThatThrownBy(() -> ArgumentForm.close(Verb.CREATE, sent, ASSISTANT))
            .isInstanceOfSatisfying(SurfaceException.class, refused -> {
                assertThat(refused.code()).isEqualTo(RefusalCode.ARGUMENT_UNKNOWN);
                assertThat(refused.accepts()).isEqualTo(Verb.CREATE.top());
            });
    }

    @Test
    void a_read_takes_the_complete_address_and_include_meta() {
        Arguments arguments = ArgumentForm.close(Verb.READ, Map.of("address",
            "documents://probe-documents/default/guide", "include", "meta"), ASSISTANT);

        assertThat(arguments.scope()).isEqualTo("probe-documents");
        assertThat(arguments.target().slug()).isEqualTo("guide");
        refused(() -> ArgumentForm.close(Verb.READ, Map.of("address", "documents://probe-documents/default/guide",
            "include", "body"), ASSISTANT), RefusalCode.ARGUMENT_INVALID, List.of("include"));
        refused(() -> ArgumentForm.close(Verb.READ, Map.of("address", "documents://probe-documents/default/guide"),
            ASSISTANT), RefusalCode.ARGUMENT_MISSING, List.of("include"));
    }

    @Test
    void a_read_of_a_truncated_address_is_refused_with_the_calls_carried_there() {
        assertThatThrownBy(() -> ArgumentForm.close(Verb.READ, Map.of("address",
                "documents://probe-documents/default", "include", "meta"), ASSISTANT))
            .isInstanceOfSatisfying(SurfaceException.class, refused -> {
                assertThat(refused.code()).isEqualTo(RefusalCode.ADDRESS_TRUNCATED);
                assertThat(refused.accepts()).containsExactly("documents_create");
            });
        assertThatThrownBy(() -> ArgumentForm.close(Verb.READ, Map.of("address", "documents://probe-documents",
                "include", "meta"), new Caller("probe-writer", Set.of("owner"), false)))
            .isInstanceOfSatisfying(SurfaceException.class, refused -> {
                assertThat(refused.code()).isEqualTo(RefusalCode.ADDRESS_TRUNCATED);
                assertThat(refused.accepts()).isEmpty();
            });
    }

    private static Map<String, Object> create() {
        Map<String, Object> sent = new HashMap<>();
        sent.put("scope", "probe-documents");
        sent.put("folder", "default");
        sent.put("slug", "guide");
        sent.put("fields", Map.of("title", "The guide", "purpose", "How to begin", "language", "en"));
        sent.put("idempotency_key", "key-1");
        sent.put("unused", null);
        return sent;
    }

    private static void refused(ThrowableAssert.ThrowingCallable call, RefusalCode code, List<String> offenders) {
        assertThatThrownBy(call).isInstanceOfSatisfying(SurfaceException.class, refused -> {
            assertThat(refused.code()).isEqualTo(code);
            assertThat(refused.offenders()).isEqualTo(offenders);
        });
    }

    @Test
    void a_null_argument_is_an_absent_one() {
        Map<String, Object> sent = create();
        sent.put("idempotency_key", null);

        assertThat(ArgumentForm.close(Verb.CREATE, sent, ASSISTANT).idempotencyKey()).isEqualTo(Optional.empty());
    }
}
