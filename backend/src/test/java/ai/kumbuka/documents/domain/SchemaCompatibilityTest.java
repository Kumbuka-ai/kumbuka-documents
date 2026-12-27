/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Stages (b) and (c) of a folder declaration (REA-0002 S2, D1; DEC-0060 C1):
 * every type of the community catalogue is admitted, and record,
 * versioned_ref and every other name -- integer among them -- are refused
 * with ARGUMENT_INVALID naming the path of the type; the modifiers of every
 * field are held against the meta-schema, every field that breaks a rule named
 * in one refusal. The types are written here from the order, never read from
 * the catalogue under test.
 */
class SchemaCompatibilityTest {

    private static final TypeCatalogue COMMUNITY = new CommunityTypeCatalogue();

    @Test
    void every_type_of_the_community_catalogue_is_admitted() {
        for (String type : List.of("boolean", "number", "date", "datetime", "time", "duration", "text", "choice",
                "ref", "secret_ref")) {
            assertThatCode(() -> SchemaCompatibility.types(draft(field("f", type)), COMMUNITY)).as(type)
                .doesNotThrowAnyException();
        }
        assertThat(COMMUNITY.types()).as("and nothing else").hasSize(10);
    }

    @Test
    void record_versioned_ref_and_any_other_name_are_refused_with_the_path_of_the_type() {
        for (String type : List.of("record", "versioned_ref", "integer", "decimal", "enum", "timestamp", "Text")) {
            refused(() -> SchemaCompatibility.types(draft(field("f", type)), COMMUNITY),
                DocumentsException.Reason.ARGUMENT_INVALID, "fields.f.type");
        }
        refused(() -> SchemaCompatibility.types(draft(field("a", "integer"), field("b", "text"),
            field("c", "record")), COMMUNITY), DocumentsException.Reason.ARGUMENT_INVALID, "fields.a.type",
            "fields.c.type");
    }

    @Test
    void every_field_that_breaks_a_rule_is_named_with_both_sides() {
        FieldDeclaration machineRequired = new FieldDeclaration("a", "text", false, true, Optional.empty(), "machine",
            List.of(), List.of(), Optional.empty(), false, false);
        FieldDeclaration pairedWithoutTarget = new FieldDeclaration("b", "ref", false, false, Optional.empty(),
            "caller", List.of(), List.of(), Optional.of("children"), false, false);
        refused(() -> SchemaCompatibility.modifiers(draft(machineRequired, field("ok", "text"), pairedWithoutTarget),
            MetaSchema.current()), DocumentsException.Reason.ARGUMENT_INVALID, "fields.a.maintained",
            "fields.a.required", "fields.b.inverse", "fields.b.target");
        assertThatCode(() -> SchemaCompatibility.modifiers(draft(field("ok", "text")), MetaSchema.current()))
            .doesNotThrowAnyException();
        refused(() -> SchemaCompatibility.modifiers(draft(field("tags", "text")), MetaSchema.current()),
            DocumentsException.Reason.ARGUMENT_INVALID, "fields.tags");
    }

    private static FieldDeclaration field(String name, String type) {
        return new FieldDeclaration(name, type, false, false, Optional.empty(), "caller", List.of(), List.of(),
            Optional.empty(), false, false);
    }

    private static SchemaDraft draft(FieldDeclaration... fields) {
        return new SchemaDraft("t", "p", Optional.empty(), List.of(fields));
    }

    private static void refused(org.assertj.core.api.ThrowableAssert.ThrowingCallable call,
                                DocumentsException.Reason reason, String... offenders) {
        assertThatThrownBy(call).isInstanceOfSatisfying(DocumentsException.class, refused -> {
            assertThat(refused.reason()).isEqualTo(reason);
            assertThat(refused.offenders()).containsExactly(offenders);
        });
    }
}
