/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.adapter.payload;

import ai.kumbuka.documents.domain.DocumentsException;
import ai.kumbuka.documents.domain.SentValues;
import ai.kumbuka.documents.surface.Caller;
import ai.kumbuka.documents.surface.RefusalCode;
import ai.kumbuka.documents.surface.SurfaceException;
import ai.kumbuka.documents.surface.Verb;
import org.assertj.core.api.ThrowableAssert;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.math.BigInteger;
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
 * The form of {@code values} on create and edit (REA-0002 S3), decided before
 * any scope is looked at and before the tree of {@code values} is copied: an object of at most
 * 200 fields, each value a scalar or a list of at most 1000 scalars, else
 * {@code ARGUMENT_INVALID} naming the path; a field sent as {@code null} kept
 * as a removal; every whole number widened to an exact decimal. The bounds
 * are the order's literals. The domain's {@link SentValues} holds the same
 * shape on its own.
 */
class ValuesFormTest {

    private static final Caller ASSISTANT = new Caller("probe-writer", Set.of("owner"), true);

    private static Map<String, Object> create(Object values) {
        Map<String, Object> sent = new HashMap<>();
        sent.put("scope", "probe-documents");
        sent.put("folder", "reports");
        sent.put("slug", "guide");
        sent.put("fields", Map.of("title", "The guide", "purpose", "How to begin", "language", "en"));
        sent.put("values", values);
        return sent;
    }

    private static Map<String, Object> edit(Map<String, Object> fields, Object values) {
        Map<String, Object> sent = new HashMap<>();
        sent.put("address", "documents://probe-documents/reports/guide");
        sent.put("conflict_token", "2026-12-14T06:00:00.123456Z");
        if (fields != null) {
            sent.put("fields", fields);
        }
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
    void a_create_carries_its_values_with_every_number_an_exact_decimal() {
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("count", 7);
        values.put("big", new BigInteger("123456789012345678901234567890"));
        values.put("amount", new BigDecimal("1.50"));
        values.put("list", List.of(1L, new BigDecimal("0.10")));
        values.put("gone", null);
        SentValues sent = ArgumentForm.close(Verb.CREATE, create(values), ASSISTANT).laid().values();

        assertThat(sent.fields().keySet()).containsExactly("count", "big", "amount", "list", "gone");
        assertThat(sent.fields().get("count")).contains(new BigDecimal("7"));
        assertThat(sent.fields().get("big")).contains(new BigDecimal("123456789012345678901234567890"));
        assertThat(sent.fields().get("amount")).contains(new BigDecimal("1.50"));
        assertThat(sent.fields().get("list")).contains(List.of(new BigDecimal("1"), new BigDecimal("0.10")));
        assertThat(sent.fields().get("gone")).isEqualTo(Optional.empty());
    }

    @Test
    void a_create_without_values_carries_none_and_a_null_values_is_an_absent_one() {
        Map<String, Object> sent = create(null);
        assertThat(ArgumentForm.close(Verb.CREATE, sent, ASSISTANT).laid().values()).isEqualTo(SentValues.NONE);
        sent.remove("values");
        assertThat(ArgumentForm.close(Verb.CREATE, sent, ASSISTANT).laid().values()).isEqualTo(SentValues.NONE);
    }

    @Test
    void values_that_are_no_object_are_invalid() {
        refused(() -> ArgumentForm.close(Verb.CREATE, create(List.of("a")), ASSISTANT), RefusalCode.ARGUMENT_INVALID,
            List.of("values"));
        refused(() -> ArgumentForm.close(Verb.EDIT, edit(null, "a"), ASSISTANT), RefusalCode.ARGUMENT_INVALID,
            List.of("values"));
    }

    @Test
    void at_most_200_fields_and_1000_elements_a_list_are_taken() {
        Map<String, Object> fields = new LinkedHashMap<>();
        for (int n = 0; n < 200; n++) {
            fields.put("f" + n, "x");
        }
        assertThat(ArgumentForm.close(Verb.CREATE, create(fields), ASSISTANT).laid().values().fields()).hasSize(200);
        fields.put("f200", "x");
        refused(() -> ArgumentForm.close(Verb.CREATE, create(fields), ASSISTANT), RefusalCode.ARGUMENT_INVALID,
            List.of("values"));

        List<Object> thousand = new ArrayList<>(Collections.nCopies(1000, "e"));
        assertThat(ArgumentForm.close(Verb.EDIT, edit(null, Map.of("tags", thousand)), ASSISTANT).changed().values()
            .fields().get("tags")).contains(thousand);
        List<Object> more = new ArrayList<>(Collections.nCopies(1001, "e"));
        refused(() -> ArgumentForm.close(Verb.EDIT, edit(null, Map.of("tags", more)), ASSISTANT),
            RefusalCode.ARGUMENT_INVALID, List.of("values.tags"));
    }

    @Test
    void a_value_nested_deeper_than_a_list_of_scalars_is_invalid_naming_its_field() {
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("plain", List.of("a", 1));
        values.put("object", Map.of("y", "2026"));
        values.put("listed", List.of(List.of("a")));
        values.put("holding", List.of("a", Map.of("y", "2026")));
        refused(() -> ArgumentForm.close(Verb.CREATE, create(values), ASSISTANT), RefusalCode.ARGUMENT_INVALID,
            List.of("values.object", "values.listed", "values.holding"));
        refused(() -> ArgumentForm.close(Verb.EDIT, edit(null, values), ASSISTANT), RefusalCode.ARGUMENT_INVALID,
            List.of("values.object", "values.listed", "values.holding"));
    }

    @Test
    void a_list_nested_1000_fold_and_a_list_of_1001_elements_are_refused_on_create_and_edit() {
        Object nested = "e";
        for (int level = 0; level < 1000; level++) {
            nested = List.of(nested);
        }
        Map<String, Object> deep = Map.of("f", nested);
        refused(() -> ArgumentForm.close(Verb.CREATE, create(deep), ASSISTANT), RefusalCode.ARGUMENT_INVALID,
            List.of("values.f"));
        refused(() -> ArgumentForm.close(Verb.EDIT, edit(null, deep), ASSISTANT), RefusalCode.ARGUMENT_INVALID,
            List.of("values.f"));
        Map<String, Object> long1001 = Map.of("f", new ArrayList<>(Collections.nCopies(1001, "e")));
        refused(() -> ArgumentForm.close(Verb.CREATE, create(long1001), ASSISTANT), RefusalCode.ARGUMENT_INVALID,
            List.of("values.f"));
    }

    @Test
    void the_domain_values_refuse_the_same_shape_before_they_hold_or_fingerprint_anything() {
        Map<String, Optional<Object>> fields = new LinkedHashMap<>();
        fields.put("object", Optional.of(Map.of("y", "2026")));
        fields.put("long", Optional.of(new ArrayList<>(Collections.nCopies(1001, "e"))));
        assertThatThrownBy(() -> new SentValues(fields))
            .isInstanceOfSatisfying(DocumentsException.class, refused -> {
                assertThat(refused.reason()).isEqualTo(DocumentsException.Reason.ARGUMENT_INVALID);
                assertThat(refused.offenders()).containsExactly("values.object", "values.long");
            });
        Map<String, Optional<Object>> many = new LinkedHashMap<>();
        for (int n = 0; n < 201; n++) {
            many.put("f" + n, Optional.of("x"));
        }
        assertThatThrownBy(() -> new SentValues(many))
            .isInstanceOfSatisfying(DocumentsException.class, refused -> assertThat(refused.offenders())
                .containsExactly("values"));
    }

    @Test
    void an_edit_takes_values_without_fields_and_refuses_a_call_with_neither() {
        SentValues sent = ArgumentForm.close(Verb.EDIT, edit(null, Map.of()), ASSISTANT).changed().values();
        assertThat(sent.isEmpty()).isTrue();
        refused(() -> ArgumentForm.close(Verb.EDIT, edit(null, null), ASSISTANT), RefusalCode.ARGUMENT_MISSING,
            List.of("fields"));
    }

    @Test
    void the_fingerprint_of_values_keeps_the_scale_and_ignores_the_order_of_the_fields() {
        Map<String, Optional<Object>> first = new LinkedHashMap<>();
        first.put("a", Optional.of(new BigDecimal("1.50")));
        first.put("b", Optional.empty());
        Map<String, Optional<Object>> reordered = new LinkedHashMap<>();
        reordered.put("b", Optional.empty());
        reordered.put("a", Optional.of(new BigDecimal("1.50")));
        Map<String, Optional<Object>> rescaled = new LinkedHashMap<>(first);
        rescaled.put("a", Optional.of(new BigDecimal("1.5")));

        assertThat(new SentValues(first).fingerprint()).isEqualTo(new SentValues(reordered).fingerprint())
            .isNotEqualTo(new SentValues(rescaled).fingerprint());
    }
}
