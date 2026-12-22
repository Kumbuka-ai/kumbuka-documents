/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.adapter.payload;

import ai.kumbuka.documents.domain.Derivation;
import ai.kumbuka.documents.surface.Arguments;
import ai.kumbuka.documents.surface.Caller;
import ai.kumbuka.documents.surface.RefusalCode;
import ai.kumbuka.documents.surface.SurfaceException;
import ai.kumbuka.documents.surface.Verb;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The form checks of {@code derive}, once for both adapters (C1.2, C7.4,
 * C7.8; REA-0001 A2; the concept of the documents, section 4): the address of
 * a document or a section, the fields, the model and the input version
 * required, the node free, and nothing else; the summary a text of 1 to 1500
 * characters, the bound of the summary of an edit; the tag suggestions 1 to
 * 20 tokens in the form of a tag, kept once each and in byte order; {@code null}
 * deletes a field; the model and the node 1 to 200 characters; the input
 * version a whole number from 1.
 */
class DeriveFormTest {

    private static final Caller ASSISTANT = new Caller("probe-writer", Set.of("owner"), true);
    private static final String DOCUMENT = "documents://probe-documents/default/guide";

    @Test
    void a_derive_takes_the_summary_and_the_suggestions_on_a_document_or_a_section() {
        for (String address : List.of(DOCUMENT, DOCUMENT + "/intro")) {
            Map<String, Object> fields = new LinkedHashMap<>();
            fields.put("summary", "s".repeat(1500));
            fields.put("tag_suggestions", List.of("zeta", "alpha", "status:open", "zeta"));
            Map<String, Object> sent = sent(address, fields);
            sent.put("node", "n".repeat(200));
            sent.put("model", "m".repeat(200));
            sent.put("input_version", 3L);
            Arguments arguments = ArgumentForm.close(Verb.DERIVE, sent, ASSISTANT);
            Derivation derivation = arguments.derived();
            assertThat(arguments.target().toString()).isEqualTo(address);
            assertThat(derivation.values()).containsEntry("summary", Optional.of("s".repeat(1500)))
                .containsEntry("tag_suggestions", Optional.of(List.of("alpha", "status:open", "zeta")));
            assertThat(derivation.model()).hasSize(200);
            assertThat(derivation.node()).contains("n".repeat(200));
            assertThat(derivation.inputVersion()).isEqualTo(3);
            assertThat(arguments.conflictToken()).isEmpty();
            assertThat(arguments.idempotencyKey()).isEmpty();
        }
        Derivation one = ArgumentForm.close(Verb.DERIVE, sent(DOCUMENT, fields("summary", "A summary.")), ASSISTANT)
            .derived();
        assertThat(one.values()).containsOnlyKeys("summary");
        assertThat(one.node()).as("no node sent, none kept").isEmpty();
    }

    @Test
    void null_deletes_a_field_and_an_empty_fields_is_missing() {
        Map<String, Object> deleted = new HashMap<>();
        deleted.put("summary", null);
        deleted.put("tag_suggestions", null);
        Derivation derivation = ArgumentForm.close(Verb.DERIVE, sent(DOCUMENT, deleted), ASSISTANT).derived();
        assertThat(derivation.values()).containsEntry("summary", Optional.empty())
            .containsEntry("tag_suggestions", Optional.empty());
        refused(() -> ArgumentForm.close(Verb.DERIVE, sent(DOCUMENT, Map.of()), ASSISTANT),
            RefusalCode.ARGUMENT_MISSING, List.of("fields"));
        Map<String, Object> absent = sent(DOCUMENT, Map.of());
        absent.remove("fields");
        refused(() -> ArgumentForm.close(Verb.DERIVE, absent, ASSISTANT), RefusalCode.ARGUMENT_MISSING,
            List.of("fields"));
        Map<String, Object> notAnObject = sent(DOCUMENT, Map.of());
        notAnObject.put("fields", List.of("summary"));
        refused(() -> ArgumentForm.close(Verb.DERIVE, notAnObject, ASSISTANT), RefusalCode.ARGUMENT_INVALID,
            List.of("fields"));
    }

    @Test
    void every_other_form_of_a_field_is_refused_naming_it() {
        for (Object summary : List.of("", "   ", "s".repeat(1501), 7, true, List.of("s"), Map.of("text", "s"))) {
            refused(() -> ArgumentForm.close(Verb.DERIVE, sent(DOCUMENT, fields("summary", summary)), ASSISTANT),
                RefusalCode.ARGUMENT_INVALID, List.of("fields.summary"));
        }
        List<String> twentyOne = IntStream.range(0, 21).mapToObj(i -> "t" + i).toList();
        for (Object suggestions : List.of(List.of(), twentyOne, List.of("Status"), List.of("status_open"),
                List.of("-status"), List.of("a".repeat(64)), List.of("ok", 7), "status", Map.of("tag", "status"))) {
            refused(() -> ArgumentForm.close(Verb.DERIVE, sent(DOCUMENT, fields("tag_suggestions", suggestions)),
                ASSISTANT), RefusalCode.ARGUMENT_INVALID, List.of("fields.tag_suggestions"));
        }
        assertThat(ArgumentForm.close(Verb.DERIVE, sent(DOCUMENT, fields("tag_suggestions",
            IntStream.range(0, 20).mapToObj(i -> "t" + i).toList())), ASSISTANT).derived().values()
            .get("tag_suggestions")).as("twenty suggestions").hasValueSatisfying(value ->
                assertThat((List<?>) value).hasSize(20));
        for (String other : List.of("embedding", "title", "tags", "body")) {
            assertThatThrownBy(() -> ArgumentForm.close(Verb.DERIVE, sent(DOCUMENT, fields(other, "x")), ASSISTANT))
                .as(other).isInstanceOfSatisfying(SurfaceException.class, refused -> {
                    assertThat(refused.code()).isEqualTo(RefusalCode.ARGUMENT_UNKNOWN);
                    assertThat(refused.accepts()).containsExactly("fields.summary", "fields.tag_suggestions");
                });
        }
    }

    @Test
    void every_other_form_of_the_model_the_node_and_the_input_version_is_refused_naming_it() {
        for (String member : List.of("model", "node")) {
            for (Object value : List.of("", "  ", "m".repeat(201), 7, List.of("m"))) {
                Map<String, Object> sent = sent(DOCUMENT, fields("summary", "s"));
                sent.put(member, value);
                refused(() -> ArgumentForm.close(Verb.DERIVE, sent, ASSISTANT), RefusalCode.ARGUMENT_INVALID,
                    List.of(member));
            }
        }
        for (Object value : List.of(0, -1, 0L, 1.0, 1.5, "1", List.of(1), true)) {
            Map<String, Object> sent = sent(DOCUMENT, fields("summary", "s"));
            sent.put("input_version", value);
            refused(() -> ArgumentForm.close(Verb.DERIVE, sent, ASSISTANT), RefusalCode.ARGUMENT_INVALID,
                List.of("input_version"));
        }
        Map<String, Object> nothing = new HashMap<>();
        refused(() -> ArgumentForm.close(Verb.DERIVE, nothing, ASSISTANT), RefusalCode.ARGUMENT_MISSING,
            List.of("address", "fields", "model", "input_version"));
    }

    @Test
    void a_derive_takes_no_conflict_token_and_no_idempotency_key() {
        for (String other : List.of("conflict_token", "idempotency_key", "tag", "scope", "include")) {
            Map<String, Object> sent = sent(DOCUMENT, fields("summary", "s"));
            sent.put(other, "x");
            assertThatThrownBy(() -> ArgumentForm.close(Verb.DERIVE, sent, ASSISTANT)).as(other)
                .isInstanceOfSatisfying(SurfaceException.class, refused -> {
                    assertThat(refused.code()).isEqualTo(RefusalCode.ARGUMENT_UNKNOWN);
                    assertThat(refused.accepts()).containsExactly("address", "fields", "model", "node",
                        "input_version");
                });
        }
    }

    @Test
    void an_address_that_names_a_folder_is_truncated() {
        assertThatThrownBy(() -> ArgumentForm.close(Verb.DERIVE, sent("documents://probe-documents/default",
                fields("summary", "s")), ASSISTANT))
            .isInstanceOfSatisfying(SurfaceException.class, refused -> {
                assertThat(refused.code()).isEqualTo(RefusalCode.ADDRESS_TRUNCATED);
                assertThat(refused.accepts()).containsExactly("documents_create", "documents_query");
            });
        refused(() -> ArgumentForm.close(Verb.DERIVE, sent("documents://probe-documents/default/Guide",
            fields("summary", "s")), ASSISTANT), RefusalCode.ADDRESS_MALFORMED, List.of("address"));
    }

    private static Map<String, Object> fields(String name, Object value) {
        Map<String, Object> fields = new HashMap<>();
        fields.put(name, value);
        return fields;
    }

    private static Map<String, Object> sent(String address, Map<String, Object> fields) {
        Map<String, Object> sent = new HashMap<>();
        sent.put("address", address);
        sent.put("fields", fields);
        sent.put("model", "probe-model");
        sent.put("input_version", 1);
        return sent;
    }

    private static void refused(ThrowingCallable call, RefusalCode code, List<String> offenders) {
        assertThatThrownBy(call).isInstanceOfSatisfying(SurfaceException.class, refused -> {
            assertThat(refused.code()).isEqualTo(code);
            assertThat(refused.offenders()).containsExactlyElementsOf(offenders);
        });
    }
}
