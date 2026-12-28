/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.adapter.payload;

import ai.kumbuka.documents.domain.SentValues;
import ai.kumbuka.documents.surface.Arguments;
import ai.kumbuka.documents.surface.Caller;
import ai.kumbuka.documents.surface.RefusalCode;
import ai.kumbuka.documents.surface.SurfaceException;
import ai.kumbuka.documents.surface.Verb;
import org.assertj.core.api.ThrowableAssert;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The form of a write with {@code values} and of a raise (REA-0002 S3, S4),
 * decided before any scope is looked at: a write takes {@code values} in the
 * form of an edit, with or without {@code fields}; a raise takes the address
 * of a document, its conflict token, {@code values} and the idempotency key,
 * and nothing else -- no version, no {@code fields} --, and its address names
 * no section. The bounds, names and codes are the order's literals.
 */
class RaiseAndSectionValuesFormTest {

    private static final Caller ASSISTANT = new Caller("probe-writer", Set.of("owner"), true);
    private static final String DOCUMENT = "documents://probe-documents/reports/guide";

    private static Map<String, Object> write(Map<String, Object> fields, Object values) {
        Map<String, Object> sent = new HashMap<>();
        sent.put("address", DOCUMENT + "/intro");
        if (fields != null) {
            sent.put("fields", fields);
        }
        sent.put("values", values);
        return sent;
    }

    private static Map<String, Object> raise(Object values) {
        Map<String, Object> sent = new HashMap<>();
        sent.put("address", DOCUMENT);
        sent.put("conflict_token", "2026-12-28T06:00:00.123456Z");
        sent.put("idempotency_key", "raise-1");
        sent.put("values", values);
        return sent;
    }

    private static void refused(ThrowableAssert.ThrowingCallable call, RefusalCode code, List<String> offenders) {
        assertThatThrownBy(call).isInstanceOfSatisfying(SurfaceException.class, refused -> {
            assertThat(refused.code()).isEqualTo(code);
            assertThat(refused.offenders()).isEqualTo(offenders);
        });
    }

    @Test
    void a_write_takes_values_with_and_without_fields_and_refuses_a_call_with_neither() {
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("count", 7);
        values.put("note", null);
        Arguments alone = ArgumentForm.close(Verb.WRITE, write(null, values), ASSISTANT);
        assertThat(alone.written().values().fields()).containsEntry("count", Optional.of(new BigDecimal("7")))
            .containsEntry("note", Optional.empty());
        assertThat(alone.written().title()).isEmpty();

        Arguments both = ArgumentForm.close(Verb.WRITE, write(Map.of("title", "Intro"), Map.of("note", "n")),
            ASSISTANT);
        assertThat(both.written().title()).contains("Intro");
        assertThat(both.written().values().fields()).containsOnlyKeys("note");

        refused(() -> ArgumentForm.close(Verb.WRITE, write(null, null), ASSISTANT), RefusalCode.ARGUMENT_MISSING,
            List.of("fields"));
    }

    @Test
    void the_values_of_a_write_hold_the_bounds_of_an_edit() {
        Map<String, Object> many = new LinkedHashMap<>();
        for (int n = 0; n <= 200; n++) {
            many.put("f" + n, n);
        }
        refused(() -> ArgumentForm.close(Verb.WRITE, write(null, many), ASSISTANT), RefusalCode.ARGUMENT_INVALID,
            List.of("values"));
        List<Object> long1001 = new ArrayList<>(Collections.nCopies(1001, "x"));
        refused(() -> ArgumentForm.close(Verb.WRITE, write(null, Map.of("labels", long1001)), ASSISTANT),
            RefusalCode.ARGUMENT_INVALID, List.of("values.labels"));
        refused(() -> ArgumentForm.close(Verb.WRITE, write(null, List.of("x")), ASSISTANT),
            RefusalCode.ARGUMENT_INVALID, List.of("values"));
        List<Object> thousand = new ArrayList<>(Collections.nCopies(1000, "x"));
        assertThat(ArgumentForm.close(Verb.WRITE, write(null, Map.of("labels", thousand)), ASSISTANT).written()
            .values().fields()).containsOnlyKeys("labels");
    }

    @Test
    void a_raise_takes_its_address_token_values_and_key_and_its_values_in_the_form_of_an_edit() {
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("extra", "set");
        values.put("old", null);
        Arguments arguments = ArgumentForm.close(Verb.RAISE, raise(values), ASSISTANT);

        assertThat(arguments.target().section()).isEmpty();
        assertThat(arguments.conflictToken()).contains("2026-12-28T06:00:00.123456Z");
        assertThat(arguments.idempotencyKey()).contains("raise-1");
        assertThat(arguments.raised().fields()).containsEntry("extra", Optional.of("set"))
            .containsEntry("old", Optional.empty());

        assertThat(ArgumentForm.close(Verb.RAISE, raise(null), ASSISTANT).raised()).isEqualTo(SentValues.NONE);
        refused(() -> ArgumentForm.close(Verb.RAISE, raise(List.of(1)), ASSISTANT), RefusalCode.ARGUMENT_INVALID,
            List.of("values"));
    }

    @Test
    void a_raise_names_no_version_and_takes_no_fields() {
        for (String other : List.of("version", "schema_version", "fields")) {
            Map<String, Object> sent = raise(null);
            sent.put(other, other.equals("fields") ? Map.of("title", "t") : 2);
            assertThatThrownBy(() -> ArgumentForm.close(Verb.RAISE, sent, ASSISTANT)).as(other)
                .isInstanceOfSatisfying(SurfaceException.class, refused -> {
                    assertThat(refused.code()).isEqualTo(RefusalCode.ARGUMENT_UNKNOWN);
                    assertThat(refused.accepts()).containsExactly("address", "conflict_token", "values",
                        "idempotency_key");
                });
        }
        Map<String, Object> missing = raise(null);
        missing.remove("address");
        refused(() -> ArgumentForm.close(Verb.RAISE, missing, ASSISTANT), RefusalCode.ARGUMENT_MISSING,
            List.of("address"));
    }

    @Test
    void the_address_of_a_section_carries_no_raise() {
        Map<String, Object> sent = raise(null);
        sent.put("address", DOCUMENT + "/intro");
        assertThatThrownBy(() -> ArgumentForm.close(Verb.RAISE, sent, ASSISTANT))
            .isInstanceOfSatisfying(SurfaceException.class, refused -> {
                assertThat(refused.code()).isEqualTo(RefusalCode.VERB_NOT_CARRIED);
                assertThat(refused.accepts()).containsExactly("documents_read", "documents_write",
                    "documents_remove", "documents_curate", "documents_protect", "documents_tag_attach",
                    "documents_tag_detach", "documents_derive");
            });
    }
}
