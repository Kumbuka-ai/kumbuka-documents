/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.adapter.payload;

import ai.kumbuka.documents.domain.FolderDraft;
import ai.kumbuka.documents.surface.FolderAddressing;
import ai.kumbuka.documents.surface.FolderCreation;
import ai.kumbuka.documents.surface.RefusalCode;
import ai.kumbuka.documents.surface.SurfaceException;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The form of the body of {@code folder_create} and of the path of the other
 * calls on folders (REA-0002 S1; C1.2), decided before any scope is looked at.
 * The bounds are written here as literals, never read from the classes under
 * test: a title of 1 to 200 characters and a purpose of 1 to 1500, as a
 * document's, from the order that builds the calls, and a selector of at most
 * 63 characters in the selector grammar, the bound of a folder in the address
 * grammar the README of the service states.
 */
class FolderFormTest {

    private static final String SCOPE = "probe-documents";

    @Test
    void a_body_with_the_three_members_in_their_form_is_a_declaration() {
        FolderCreation creation = create(Map.of("selector", "reports", "title", "Reports", "purpose", "Monthly."),
            Optional.of("key-1"));

        assertThat(creation.scope()).isEqualTo(SCOPE);
        assertThat(creation.draft()).isEqualTo(new FolderDraft("reports", "Reports", "Monthly."));
        assertThat(creation.idempotencyKey()).contains("key-1");
    }

    @Test
    void a_missing_member_is_named_and_a_member_of_null_is_missing() {
        refused(() -> create(Map.of(), Optional.empty()), RefusalCode.ARGUMENT_MISSING, "selector", "title",
            "purpose");
        refused(() -> create(Map.of("selector", "reports"), Optional.empty()), RefusalCode.ARGUMENT_MISSING, "title",
            "purpose");
        refused(() -> create(Map.of("selector", "reports", "title", "t"), Optional.empty()),
            RefusalCode.ARGUMENT_MISSING, "purpose");
        Map<String, Object> nulled = new HashMap<>(Map.of("selector", "reports", "purpose", "p"));
        nulled.put("title", null);
        refused(() -> create(nulled, Optional.empty()), RefusalCode.ARGUMENT_MISSING, "title");
    }

    @Test
    void a_member_beyond_the_three_and_a_parameter_of_the_query_are_unknown() {
        assertThatThrownBy(() -> create(Map.of("selector", "reports", "title", "t", "purpose", "p", "withdrawn", false),
            Optional.empty())).isInstanceOfSatisfying(SurfaceException.class, refused -> {
                assertThat(refused.code()).isEqualTo(RefusalCode.ARGUMENT_UNKNOWN);
                assertThat(refused.accepts()).containsExactly("selector", "title", "purpose");
            });
        assertThatThrownBy(() -> AdministrationForm.folderCreate(SCOPE, Map.of("force", List.of("true")),
            Map.of("selector", "reports", "title", "t", "purpose", "p"), Optional.empty()))
            .isInstanceOfSatisfying(SurfaceException.class, refused ->
                assertThat(refused.code()).isEqualTo(RefusalCode.ARGUMENT_UNKNOWN));
        Map<String, Object> nulled = new HashMap<>(Map.of("selector", "reports", "title", "t", "purpose", "p"));
        nulled.put("extra", null);
        assertThat(create(nulled, Optional.empty()).draft().selector()).as("a member of null is absent (C7.4)")
            .isEqualTo("reports");
    }

    @Test
    void a_selector_outside_the_grammar_or_reserved_is_invalid() {
        String longest = "a".repeat(63);
        for (String selector : List.of("A", "1x", "a b", "a/b", "*", longest + "b", "admin", "trash", "", "-a")) {
            refused(() -> create(Map.of("selector", selector, "title", "t", "purpose", "p"), Optional.empty()),
                RefusalCode.ARGUMENT_INVALID, "selector");
        }
        refused(() -> create(Map.of("selector", 7, "title", "t", "purpose", "p"), Optional.empty()),
            RefusalCode.ARGUMENT_INVALID, "selector");
        assertThat(create(Map.of("selector", longest, "title", "t", "purpose", "p"), Optional.empty()).draft()
            .selector()).as("63 characters").isEqualTo(longest);
        assertThat(create(Map.of("selector", "default", "title", "t", "purpose", "p"), Optional.empty()).draft()
            .selector()).as("default is in its form; that the scope has it is decided later").isEqualTo("default");
        assertThat(create(Map.of("selector", "a1_b-c", "title", "t", "purpose", "p"), Optional.empty()).draft()
            .selector()).isEqualTo("a1_b-c");
    }

    @Test
    void a_title_takes_1_to_200_characters_and_a_purpose_1_to_1500() {
        refused(() -> create(Map.of("selector", "s", "title", "", "purpose", "p"), Optional.empty()),
            RefusalCode.ARGUMENT_INVALID, "title");
        refused(() -> create(Map.of("selector", "s", "title", "   ", "purpose", "p"), Optional.empty()),
            RefusalCode.ARGUMENT_INVALID, "title");
        assertThat(create(Map.of("selector", "s", "title", "t".repeat(200), "purpose", "p"), Optional.empty())
            .draft().title()).hasSize(200);
        refused(() -> create(Map.of("selector", "s", "title", "t".repeat(201), "purpose", "p"), Optional.empty()),
            RefusalCode.ARGUMENT_INVALID, "title");
        refused(() -> create(Map.of("selector", "s", "title", 1, "purpose", "p"), Optional.empty()),
            RefusalCode.ARGUMENT_INVALID, "title");

        refused(() -> create(Map.of("selector", "s", "title", "t", "purpose", ""), Optional.empty()),
            RefusalCode.ARGUMENT_INVALID, "purpose");
        assertThat(create(Map.of("selector", "s", "title", "t", "purpose", "p".repeat(1500)), Optional.empty())
            .draft().purpose()).hasSize(1500);
        refused(() -> create(Map.of("selector", "s", "title", "t", "purpose", "p".repeat(1501)), Optional.empty()),
            RefusalCode.ARGUMENT_INVALID, "purpose");
        refused(() -> create(Map.of("selector", "s", "title", "t", "purpose", "a\u0000b"), Optional.empty()),
            RefusalCode.ARGUMENT_INVALID, "purpose");
    }

    @Test
    void the_scope_and_the_idempotency_key_are_held_in_their_form() {
        assertThatThrownBy(() -> AdministrationForm.folderCreate("Upper", Map.of(), Map.of("selector", "s", "title",
            "t", "purpose", "p"), Optional.empty())).isInstanceOfSatisfying(SurfaceException.class, refused -> {
                assertThat(refused.code()).isEqualTo(RefusalCode.ADDRESS_MALFORMED);
                assertThat(refused.offenders()).containsExactly("scope");
            });
        refused(() -> create(Map.of("selector", "s", "title", "t", "purpose", "p"), Optional.of("")),
            RefusalCode.ARGUMENT_INVALID, "idempotency_key");
    }

    @Test
    void the_folder_of_a_path_is_held_in_the_selector_grammar_and_the_query_takes_nothing() {
        FolderAddressing addressing = AdministrationForm.folder(SCOPE, "reports", Map.of(), Optional.of("t"));
        assertThat(addressing).isEqualTo(new FolderAddressing(SCOPE, "reports", Optional.of("t")));
        for (String folder : List.of("Upper", "1x", "a".repeat(64))) {
            assertThatThrownBy(() -> AdministrationForm.folder(SCOPE, folder, Map.of(), Optional.empty()))
                .as(folder).isInstanceOfSatisfying(SurfaceException.class, refused -> {
                    assertThat(refused.code()).isEqualTo(RefusalCode.ADDRESS_MALFORMED);
                    assertThat(refused.offenders()).containsExactly("folder");
                });
        }
        assertThatThrownBy(() -> AdministrationForm.folder(SCOPE, "reports", Map.of("include", List.of("x")),
            Optional.empty())).isInstanceOfSatisfying(SurfaceException.class, refused ->
                assertThat(refused.code()).isEqualTo(RefusalCode.ARGUMENT_UNKNOWN));
    }

    private static FolderCreation create(Map<String, Object> members, Optional<String> key) {
        return AdministrationForm.folderCreate(SCOPE, Map.of(), members, key);
    }

    private static void refused(ThrowingCallable call, RefusalCode code, String... offenders) {
        assertThatThrownBy(call).isInstanceOfSatisfying(SurfaceException.class, refused -> {
            assertThat(refused.code()).isEqualTo(code);
            assertThat(refused.offenders()).containsExactly(offenders);
        });
    }
}
