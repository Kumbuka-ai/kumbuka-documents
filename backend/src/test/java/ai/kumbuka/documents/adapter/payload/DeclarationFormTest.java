/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.adapter.payload;

import ai.kumbuka.documents.domain.ChoiceValue;
import ai.kumbuka.documents.domain.FieldDeclaration;
import ai.kumbuka.documents.surface.FolderDeclaring;
import ai.kumbuka.documents.surface.RefusalCode;
import ai.kumbuka.documents.surface.SurfaceException;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The form of {@code folder_declare} (REA-0002 S2, stage (a); C1.2), decided
 * before any scope is looked at. The bounds are written here as literals from
 * the order that builds the call, never read from the classes under test: at
 * most 200 fields, 200 values of a choice and 50 target folders, a
 * description of 1 to 1500 characters, the name of a value of 1 to 200, a
 * field name {@code [a-z][a-z0-9_]{0,62}}, and the title and the purpose as
 * folder_create bounds them.
 */
class DeclarationFormTest {

    private static final String SCOPE = "probe-documents";

    @Test
    void a_whole_declaration_in_its_form_is_read_with_its_defaults() {
        Map<String, Object> status = new LinkedHashMap<>();
        status.put("type", "choice");
        status.put("required", true);
        status.put("choices", List.of(Map.of("name", "open"), Map.of("name", "done", "description", "Finished.")));
        Map<String, Object> parent = new LinkedHashMap<>();
        parent.put("type", "ref");
        parent.put("target", List.of("default", "reports"));
        parent.put("inverse", "children");
        parent.put("acyclic", true);
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("status", status);
        fields.put("parent", parent);
        fields.put("note", Map.of("type", "text", "many", true, "description", "A note.", "maintained", "machine"));

        FolderDeclaring declaring = declare(body(fields, "renamed"));

        assertThat(declaring.scope()).isEqualTo(SCOPE);
        assertThat(declaring.folder()).isEqualTo("reports");
        assertThat(declaring.conflictToken()).contains("token");
        assertThat(declaring.draft().title()).isEqualTo("Reports");
        assertThat(declaring.draft().purpose()).isEqualTo("The reports.");
        assertThat(declaring.draft().selector()).contains("renamed");
        assertThat(declaring.draft().fields()).containsExactly(
            new FieldDeclaration("status", "choice", false, true, Optional.empty(), "caller",
                List.of(new ChoiceValue("open", Optional.empty()), new ChoiceValue("done", Optional.of("Finished."))),
                List.of(), Optional.empty(), false, false),
            new FieldDeclaration("parent", "ref", false, false, Optional.empty(), "caller", List.of(),
                List.of("default", "reports"), Optional.of("children"), true, false),
            new FieldDeclaration("note", "text", true, false, Optional.of("A note."), "machine", List.of(), List.of(),
                Optional.empty(), false, false));
    }

    @Test
    void an_empty_declaration_without_a_selector_is_read() {
        FolderDeclaring declaring = declare(body(Map.of(), null));

        assertThat(declaring.draft().fields()).isEmpty();
        assertThat(declaring.draft().selector()).isEmpty();
    }

    @Test
    void a_missing_member_is_named_and_a_member_of_null_is_missing() {
        refused(() -> declare(Map.of()), RefusalCode.ARGUMENT_MISSING, "title", "purpose", "fields");
        refused(() -> declare(Map.of("title", "t", "purpose", "p")), RefusalCode.ARGUMENT_MISSING, "fields");
        Map<String, Object> nulled = new HashMap<>(body(Map.of(), null));
        nulled.put("purpose", null);
        refused(() -> declare(nulled), RefusalCode.ARGUMENT_MISSING, "purpose");
    }

    @Test
    void a_member_beyond_the_four_and_a_parameter_of_the_query_are_unknown() {
        Map<String, Object> extra = new HashMap<>(body(Map.of(), null));
        extra.put("withdrawn", false);
        unknown(() -> declare(extra), "title", "purpose", "fields", "selector");
        unknown(() -> DeclarationForm.folderDeclare(SCOPE, "reports", Map.of("force", List.of("1")),
            body(Map.of(), null), Optional.of("token")), "title", "purpose", "fields", "selector");
        Map<String, Object> nulled = new HashMap<>(body(Map.of(), null));
        nulled.put("extra", null);
        assertThat(declare(nulled).draft().fields()).as("a member of null is absent (C7.4)").isEmpty();
    }

    @Test
    void the_title_the_purpose_and_the_selector_take_their_form() {
        Map<String, Object> blank = new HashMap<>(body(Map.of(), null));
        blank.put("title", " ");
        refused(() -> declare(blank), RefusalCode.ARGUMENT_INVALID, "title");
        Map<String, Object> longTitle = new HashMap<>(body(Map.of(), null));
        longTitle.put("title", "t".repeat(201));
        refused(() -> declare(longTitle), RefusalCode.ARGUMENT_INVALID, "title");
        Map<String, Object> longPurpose = new HashMap<>(body(Map.of(), null));
        longPurpose.put("purpose", "p".repeat(1501));
        refused(() -> declare(longPurpose), RefusalCode.ARGUMENT_INVALID, "purpose");
        for (String selector : List.of("Upper", "admin", "trash", "a/b")) {
            refused(() -> declare(body(Map.of(), selector)), RefusalCode.ARGUMENT_INVALID, "selector");
        }
        assertThat(declare(body(Map.of(), "default")).draft().selector())
            .as("default is in the form; that it is occupied is decided later").contains("default");
    }

    @Test
    void a_field_name_outside_its_form_is_invalid_and_never_named() {
        for (String name : List.of("A", "1x", "a-b", "a" + "b".repeat(63), "")) {
            refused(() -> declare(body(Map.of(name, Map.of("type", "text")), null)), RefusalCode.ARGUMENT_INVALID,
                "fields");
        }
        String longest = "a" + "b".repeat(62);
        assertThat(declare(body(Map.of(longest, Map.of("type", "text")), null)).draft().fields())
            .as("a name of 63 characters is in its form").extracting(FieldDeclaration::name).containsExactly(longest);
        refused(() -> declare(body(Map.of("status", "text"), null)), RefusalCode.ARGUMENT_INVALID, "fields.status");
        Map<String, Object> notAnObject = new HashMap<>(body(Map.of(), null));
        notAnObject.put("fields", List.of());
        refused(() -> declare(notAnObject), RefusalCode.ARGUMENT_INVALID, "fields");
    }

    @Test
    void more_than_two_hundred_fields_are_invalid() {
        Map<String, Object> fields = new LinkedHashMap<>();
        for (int index = 0; index < 200; index++) {
            fields.put("f" + index, Map.of("type", "text"));
        }
        assertThat(declare(body(fields, null)).draft().fields()).hasSize(200);
        fields.put("f200", Map.of("type", "text"));
        refused(() -> declare(body(fields, null)), RefusalCode.ARGUMENT_INVALID, "fields");
    }

    @Test
    void the_type_is_required_and_a_text() {
        refused(() -> declare(body(Map.of("status", Map.of("many", true)), null)), RefusalCode.ARGUMENT_MISSING,
            "fields.status.type");
        refused(() -> declare(body(Map.of("status", Map.of("type", 7)), null)), RefusalCode.ARGUMENT_INVALID,
            "fields.status.type");
    }

    @Test
    void a_member_at_a_type_that_does_not_admit_it_is_unknown_with_its_path() {
        unknown(() -> declare(body(Map.of("status", Map.of("type", "text", "choices", List.of(Map.of("name", "a")))),
            null)), "fields.status.type", "fields.status.many", "fields.status.required", "fields.status.description",
            "fields.status.maintained");
        unknown(() -> declare(body(Map.of("count", Map.of("type", "number", "target", List.of("default"))), null)),
            "fields.count.type", "fields.count.many", "fields.count.required", "fields.count.description",
            "fields.count.maintained");
        unknown(() -> declare(body(Map.of("count", Map.of("type", "number", "colour", "red")), null)),
            "fields.count.type", "fields.count.many", "fields.count.required", "fields.count.description",
            "fields.count.maintained");
        unknown(() -> declare(body(Map.of("status", Map.of("type", "choice", "choices", List.of(Map.of("name", "a")),
            "inverse", "x")), null)), "fields.status.type", "fields.status.many", "fields.status.required",
            "fields.status.description", "fields.status.maintained", "fields.status.choices");
    }

    @Test
    void a_choice_takes_its_values() {
        refused(() -> declare(body(Map.of("status", Map.of("type", "choice")), null)), RefusalCode.ARGUMENT_MISSING,
            "fields.status.choices");
        refused(() -> declare(body(Map.of("status", Map.of("type", "choice", "choices", List.of())), null)),
            RefusalCode.ARGUMENT_INVALID, "fields.status.choices");
        refused(() -> declare(body(Map.of("status", Map.of("type", "choice", "choices",
            List.of(Map.of("name", "open"), Map.of("name", "open")))), null)), RefusalCode.ARGUMENT_INVALID,
            "fields.status.choices[1].name");
        for (String name : List.of("", " open", "open ", "op\u0007en", "n".repeat(201))) {
            refused(() -> declare(body(Map.of("status", Map.of("type", "choice", "choices",
                List.of(Map.of("name", name)))), null)), RefusalCode.ARGUMENT_INVALID, "fields.status.choices[0].name");
        }
        refused(() -> declare(body(Map.of("status", Map.of("type", "choice", "choices",
            List.of(Map.of("description", "d")))), null)), RefusalCode.ARGUMENT_MISSING,
            "fields.status.choices[0].name");
        unknown(() -> declare(body(Map.of("status", Map.of("type", "choice", "choices",
            List.of(Map.of("name", "a", "colour", "red")))), null)), "fields.status.choices[0].name",
            "fields.status.choices[0].description");
        assertThat(declare(body(Map.of("status", Map.of("type", "choice", "choices",
            List.of(Map.of("name", "n".repeat(200), "description", "d".repeat(1500))))), null)).draft().fields())
            .as("a name of 200 and a description of 1500 characters are in their form").hasSize(1);
        refused(() -> declare(body(Map.of("status", Map.of("type", "choice", "choices",
            List.of(Map.of("name", "a", "description", "d".repeat(1501))))), null)), RefusalCode.ARGUMENT_INVALID,
            "fields.status.choices[0].description");
    }

    @Test
    void more_than_two_hundred_values_of_a_choice_are_invalid() {
        List<Map<String, Object>> values = new ArrayList<>();
        for (int index = 0; index < 200; index++) {
            values.add(Map.of("name", "v" + index));
        }
        assertThat(declare(body(Map.of("status", Map.of("type", "choice", "choices", values)), null)).draft()
            .fields().get(0).choices()).hasSize(200);
        values.add(Map.of("name", "v200"));
        refused(() -> declare(body(Map.of("status", Map.of("type", "choice", "choices", values)), null)),
            RefusalCode.ARGUMENT_INVALID, "fields.status.choices");
    }

    @Test
    void the_targets_of_a_reference_are_up_to_fifty_selectors_each_once() {
        List<String> targets = new ArrayList<>();
        for (int index = 0; index < 50; index++) {
            targets.add("folder-" + index);
        }
        assertThat(declare(body(Map.of("link", Map.of("type", "ref", "target", targets)), null)).draft().fields()
            .get(0).target()).hasSize(50);
        targets.add("folder-50");
        refused(() -> declare(body(Map.of("link", Map.of("type", "ref", "target", targets)), null)),
            RefusalCode.ARGUMENT_INVALID, "fields.link.target");
        refused(() -> declare(body(Map.of("link", Map.of("type", "ref", "target", List.of("a", "a"))), null)),
            RefusalCode.ARGUMENT_INVALID, "fields.link.target[1]");
        refused(() -> declare(body(Map.of("link", Map.of("type", "ref", "target", List.of("Upper"))), null)),
            RefusalCode.ARGUMENT_INVALID, "fields.link.target[0]");
        assertThat(declare(body(Map.of("link", Map.of("type", "ref", "target", List.of())), null)).draft().fields()
            .get(0).target()).as("an empty list is no target restriction").isEmpty();
    }

    @Test
    void the_flags_the_description_the_maintainer_and_the_inverse_take_their_form() {
        refused(() -> declare(body(Map.of("note", Map.of("type", "text", "many", "yes")), null)),
            RefusalCode.ARGUMENT_INVALID, "fields.note.many");
        refused(() -> declare(body(Map.of("note", Map.of("type", "text", "required", 1)), null)),
            RefusalCode.ARGUMENT_INVALID, "fields.note.required");
        refused(() -> declare(body(Map.of("link", Map.of("type", "ref", "acyclic", "true")), null)),
            RefusalCode.ARGUMENT_INVALID, "fields.link.acyclic");
        refused(() -> declare(body(Map.of("link", Map.of("type", "ref", "resolution", 0)), null)),
            RefusalCode.ARGUMENT_INVALID, "fields.link.resolution");
        refused(() -> declare(body(Map.of("note", Map.of("type", "text", "maintained", "model")), null)),
            RefusalCode.ARGUMENT_INVALID, "fields.note.maintained");
        refused(() -> declare(body(Map.of("link", Map.of("type", "ref", "inverse", "Parent")), null)),
            RefusalCode.ARGUMENT_INVALID, "fields.link.inverse");
        assertThat(declare(body(Map.of("note", Map.of("type", "text", "description", "d".repeat(1500))), null))
            .draft().fields().get(0).description()).as("a description of 1500 characters").isPresent();
        refused(() -> declare(body(Map.of("note", Map.of("type", "text", "description", "d".repeat(1501))), null)),
            RefusalCode.ARGUMENT_INVALID, "fields.note.description");
        refused(() -> declare(body(Map.of("note", Map.of("type", "text", "description", "")), null)),
            RefusalCode.ARGUMENT_INVALID, "fields.note.description");
    }

    private static Map<String, Object> body(Map<String, ?> fields, String selector) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("title", "Reports");
        body.put("purpose", "The reports.");
        body.put("fields", fields);
        if (selector != null) {
            body.put("selector", selector);
        }
        return body;
    }

    private static FolderDeclaring declare(Map<String, Object> members) {
        return DeclarationForm.folderDeclare(SCOPE, "reports", Map.of(), members, Optional.of("token"));
    }

    private static void refused(ThrowingCallable call, RefusalCode code, String... offenders) {
        assertThatThrownBy(call).isInstanceOfSatisfying(SurfaceException.class, refused -> {
            assertThat(refused.code()).isEqualTo(code);
            assertThat(refused.offenders()).containsExactly(offenders);
        });
    }

    private static void unknown(ThrowingCallable call, String... accepts) {
        assertThatThrownBy(call).isInstanceOfSatisfying(SurfaceException.class, refused -> {
            assertThat(refused.code()).isEqualTo(RefusalCode.ARGUMENT_UNKNOWN);
            assertThat(refused.accepts()).containsExactly(accepts);
        });
    }
}
