/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.adapter.payload;

import ai.kumbuka.documents.domain.SectionCuration;
import ai.kumbuka.documents.surface.Arguments;
import ai.kumbuka.documents.surface.Caller;
import ai.kumbuka.documents.surface.RefusalCode;
import ai.kumbuka.documents.surface.SurfaceException;
import ai.kumbuka.documents.surface.Verb;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The form checks of curate, protect and trash, once for both adapters (C1.2,
 * C7.4, C7.8; REA-0001 S10): what a curate sends under {@code fields}, a
 * {@code null} limit clearing it and a {@code null} availability left out;
 * the values and times it refuses; the address form each call takes, the
 * other one refused as for write and edit.
 */
class LifecycleFormTest {

    private static final Caller ASSISTANT = new Caller("probe-writer", Set.of("owner"), true);
    private static final String DOCUMENT = "documents://probe-documents/default/guide";
    private static final String SECTION = DOCUMENT + "/intro";
    private static final String TOKEN = "2026-12-21T06:00:00.000001Z";

    @Test
    void a_curate_reads_its_fields_a_null_limit_clearing_it_and_a_null_availability_left_out() {
        Map<String, Object> fields = new HashMap<>();
        fields.put("availability", "archived");
        fields.put("valid_from", "2026-12-21T09:00:00Z");
        fields.put("valid_until", null);
        Arguments arguments = ArgumentForm.close(Verb.CURATE, curate(fields), ASSISTANT);

        SectionCuration curation = arguments.curated();
        assertThat(curation.availability()).contains("archived");
        assertThat(curation.validFrom()).contains(new SectionCuration.Limit(Optional.of(
            Instant.parse("2026-12-21T09:00:00Z"))));
        assertThat(curation.validUntil()).as("null clears the limit")
            .contains(new SectionCuration.Limit(Optional.empty()));
        assertThat(arguments.conflictToken()).contains(TOKEN);
        assertThat(arguments.section()).isEqualTo("intro");

        Map<String, Object> left = new HashMap<>();
        left.put("availability", null);
        left.put("valid_until", "2026-12-21T09:00:00.123456Z");
        SectionCuration only = ArgumentForm.close(Verb.CURATE, curate(left), ASSISTANT).curated();
        assertThat(only.availability()).as("a null availability is one left out (C7.4)").isEmpty();
        assertThat(only.validFrom()).isEmpty();
    }

    @Test
    void a_curate_refuses_what_lies_outside_its_form() {
        for (Object availability : List.of("expired", "ACTIVE", "gone", 1, List.of("active"))) {
            refused(() -> ArgumentForm.close(Verb.CURATE, curate(Map.of("availability", availability)), ASSISTANT),
                RefusalCode.ARGUMENT_INVALID, List.of("fields.availability"));
        }
        for (Object time : List.of("2026-12-21", "2026-12-21T09:00:00+01:00", "2026-12-21T09:00:00",
                "2026-12-21T09:00:00.0000001Z", "soon", 0)) {
            refused(() -> ArgumentForm.close(Verb.CURATE, curate(Map.of("valid_until", time)), ASSISTANT),
                RefusalCode.ARGUMENT_INVALID, List.of("fields.valid_until"));
        }
        for (String from : List.of("2026-12-21T09:00:00Z", "2026-12-21T10:00:00Z")) {
            refused(() -> ArgumentForm.close(Verb.CURATE, curate(Map.of("valid_from", from, "valid_until",
                    "2026-12-21T09:00:00Z")), ASSISTANT),
                RefusalCode.ARGUMENT_INVALID, List.of("fields.valid_from", "fields.valid_until"));
        }
        Map<String, Object> nothing = new HashMap<>();
        nothing.put("availability", null);
        for (Map<String, Object> empty : List.of(Map.<String, Object>of(), nothing)) {
            refused(() -> ArgumentForm.close(Verb.CURATE, curate(empty), ASSISTANT), RefusalCode.ARGUMENT_MISSING,
                List.of("fields"));
        }
        assertThatThrownBy(() -> ArgumentForm.close(Verb.CURATE, curate(Map.of("title", "t")), ASSISTANT))
            .isInstanceOfSatisfying(SurfaceException.class, refused -> {
                assertThat(refused.code()).isEqualTo(RefusalCode.ARGUMENT_UNKNOWN);
                assertThat(refused.accepts()).containsExactly("fields.availability", "fields.valid_from",
                    "fields.valid_until");
            });
    }

    @Test
    void curate_and_protect_name_a_section_and_trash_a_document() {
        for (Verb verb : List.of(Verb.CURATE, Verb.PROTECT)) {
            Map<String, Object> sent = verb == Verb.CURATE ? curate(Map.of("availability", "active"))
                : addressed(SECTION);
            sent.put("address", DOCUMENT);
            accepts(() -> ArgumentForm.close(verb, sent, ASSISTANT), RefusalCode.ADDRESS_TRUNCATED,
                List.of("documents_read", "documents_edit", "documents_trash", "documents_tag_attach",
                    "documents_tag_detach", "documents_derive", "documents_raise"));
        }
        accepts(() -> ArgumentForm.close(Verb.TRASH, addressed(SECTION), ASSISTANT), RefusalCode.VERB_NOT_CARRIED,
            List.of("documents_read", "documents_write", "documents_remove", "documents_curate", "documents_protect",
                "documents_tag_attach", "documents_tag_detach", "documents_derive"));
        Arguments trash = ArgumentForm.close(Verb.TRASH, addressed(DOCUMENT), ASSISTANT);
        assertThat(trash.target().section()).isEmpty();
        assertThat(trash.conflictToken()).contains(TOKEN);
        Arguments protect = ArgumentForm.close(Verb.PROTECT, addressed(SECTION), ASSISTANT);
        assertThat(protect.section()).isEqualTo("intro");
        for (Verb verb : List.of(Verb.PROTECT, Verb.TRASH)) {
            Map<String, Object> sent = addressed(verb == Verb.TRASH ? DOCUMENT : SECTION);
            sent.put("fields", Map.of("protected", true));
            accepts(() -> ArgumentForm.close(verb, sent, ASSISTANT), RefusalCode.ARGUMENT_UNKNOWN, verb.top());
        }
    }

    @Test
    void the_tool_schema_of_a_curate_takes_null_for_a_limit_of_the_window_alone() {
        assertThat(Verb.CURATE.clearable()).containsExactly("valid_from", "valid_until");
        assertThat(Verb.DERIVE.clearable()).as("null deletes a machine field").containsExactly("summary",
            "tag_suggestions");
        for (Verb verb : Verb.values()) {
            if (verb != Verb.CURATE && verb != Verb.DERIVE) {
                assertThat(verb.clearable()).as(verb.tool()).isEmpty();
            }
        }
    }

    private static Map<String, Object> curate(Map<String, Object> fields) {
        Map<String, Object> sent = addressed(SECTION);
        sent.put("fields", fields);
        return sent;
    }

    private static Map<String, Object> addressed(String address) {
        Map<String, Object> sent = new HashMap<>();
        sent.put("address", address);
        sent.put("conflict_token", TOKEN);
        return sent;
    }

    private static void refused(ThrowingCallable call, RefusalCode code, List<String> offenders) {
        assertThatThrownBy(call).isInstanceOfSatisfying(SurfaceException.class, refused -> {
            assertThat(refused.code()).isEqualTo(code);
            assertThat(refused.offenders()).containsExactlyElementsOf(offenders);
        });
    }

    private static void accepts(ThrowingCallable call, RefusalCode code, List<String> accepts) {
        assertThatThrownBy(call).isInstanceOfSatisfying(SurfaceException.class, refused -> {
            assertThat(refused.code()).isEqualTo(code);
            assertThat(refused.accepts()).containsExactlyElementsOf(accepts);
        });
    }
}
