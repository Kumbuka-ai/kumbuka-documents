/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The compatibility matrix of the meta-schema (REA-0002 D9), checked directly
 * against the matrix, rule by rule: for each of the seven rules of the order
 * that builds the declaration a declaration that breaks it is refused, both
 * sides of the conflict named -- rules 1 and 3 too, which in the community
 * edition lie behind the refusal of the type versioned_ref and are reached
 * here without the catalogue. The expectations, the rule numbers, the
 * offending paths, the version 1 and the names of the platform fields, are
 * written here from the order, never read from the artefact under test; and
 * an artefact without a rule refuses nothing for it, which shows that the
 * check reads its rules from the artefact.
 */
class MetaSchemaTest {

    private final MetaSchema meta = MetaSchema.current();

    @Test
    void the_artefact_is_version_one_with_the_seven_rules_of_the_order() {
        assertThat(meta.version()).isEqualTo(1);
        assertThat(meta.rules()).containsExactly(1, 2, 3, 4, 5, 6, 7);
    }

    @Test
    void rule_one_versioned_ref_and_the_pairing_exclude_each_other() {
        assertThat(meta.violations(field("versioned_ref", "caller", false, List.of("default"), Optional.of("children"),
            false, true))).containsExactly(new MetaSchema.Violation(1, List.of("fields.f.type", "fields.f.inverse")));
    }

    @Test
    void rule_two_the_pairing_requires_a_target_restriction() {
        assertThat(meta.violations(field("ref", "caller", false, List.of(), Optional.of("children"), false, false)))
            .contains(new MetaSchema.Violation(2, List.of("fields.f.inverse", "fields.f.target")));
        assertThat(meta.violations(field("ref", "caller", false, List.of("default"), Optional.of("children"), false,
            false))).as("with a target restriction").isEmpty();
    }

    @Test
    void rule_three_versioned_ref_requires_the_resolution_obligation() {
        assertThat(meta.violations(field("versioned_ref", "caller", false, List.of(), Optional.empty(), false, false)))
            .containsExactly(new MetaSchema.Violation(3, List.of("fields.f.type", "fields.f.resolution")));
    }

    @Test
    void rule_four_acyclic_the_pairing_and_the_resolution_obligation_require_targets_within_the_service() {
        assertThat(meta.violations(field("ref", "caller", false, List.of(), Optional.of("children"), false, false)))
            .contains(new MetaSchema.Violation(4, List.of("fields.f.inverse", "fields.f.target")));
        assertThat(meta.violations(field("ref", "caller", false, List.of(), Optional.empty(), true, true)))
            .as("acyclic and the resolution obligation without a target restriction are admitted").isEmpty();
        assertThat(meta.violations(field("ref", "caller", false, List.of("default"), Optional.of("children"), true,
            true))).as("a target restriction names folders of the own scope and satisfies the rule").isEmpty();
    }

    @Test
    void rule_five_machine_maintenance_is_excluded_at_the_references() {
        assertThat(meta.violations(field("ref", "machine", false, List.of(), Optional.empty(), false, false)))
            .containsExactly(new MetaSchema.Violation(5, List.of("fields.f.maintained", "fields.f.type")));
        assertThat(meta.violations(field("versioned_ref", "machine", false, List.of(), Optional.empty(), false, true)))
            .containsExactly(new MetaSchema.Violation(5, List.of("fields.f.maintained", "fields.f.type")));
        assertThat(meta.violations(field("text", "machine", false, List.of(), Optional.empty(), false, false)))
            .isEmpty();
    }

    @Test
    void rule_six_machine_maintenance_excludes_required() {
        assertThat(meta.violations(field("text", "machine", true, List.of(), Optional.empty(), false, false)))
            .containsExactly(new MetaSchema.Violation(6, List.of("fields.f.maintained", "fields.f.required")));
        assertThat(meta.violations(field("text", "caller", true, List.of(), Optional.empty(), false, false)))
            .isEmpty();
    }

    @Test
    void rule_seven_no_declared_field_takes_the_name_of_a_platform_field() {
        for (String name : List.of("title", "purpose", "language", "summary", "order", "existence", "trashed_by",
                "trashed_at", "version", "created_at", "updated_at", "creator", "contributor", "tags", "derived",
                "derived_summary_state", "folder", "slug")) {
            FieldDeclaration field = new FieldDeclaration(name, "text", false, false, Optional.empty(), "caller",
                List.of(), List.of(), Optional.empty(), false, false);
            assertThat(meta.violations(field)).as(name)
                .containsExactly(new MetaSchema.Violation(7, List.of("fields." + name)));
        }
        assertThat(meta.violations(new FieldDeclaration("status", "text", false, false, Optional.empty(), "caller",
            List.of(), List.of(), Optional.empty(), false, false))).as("a name of no platform field").isEmpty();
    }

    @Test
    void the_check_reads_its_rules_from_the_artefact() throws IOException {
        FieldDeclaration breaksSix = field("text", "machine", true, List.of(), Optional.empty(), false, false);
        JsonNode root = artefact();
        ArrayNode rules = (ArrayNode) root.get("rules");
        for (int index = 0; index < rules.size(); index++) {
            if (rules.get(index).get("id").asInt() == 6) {
                rules.remove(index);
                break;
            }
        }
        MetaSchema withoutSix = MetaSchema.of(root);

        assertThat(withoutSix.rules()).containsExactly(1, 2, 3, 4, 5, 7);
        assertThat(withoutSix.violations(breaksSix)).as("an artefact without the rule refuses nothing for it")
            .isEmpty();
        assertThat(meta.violations(breaksSix)).as("the artefact of the service refuses it").hasSize(1);
    }

    @Test
    void the_admitted_and_the_required_modifiers_are_read_from_the_artefact() {
        assertThat(meta.members("text")).containsExactly("type", "many", "required", "description", "maintained");
        assertThat(meta.members("choice")).containsExactly("type", "many", "required", "description", "maintained",
            "choices");
        assertThat(meta.members("ref")).containsExactly("type", "many", "required", "description", "maintained",
            "target", "inverse", "acyclic", "resolution");
        assertThat(meta.required("choices")).isTrue();
        assertThat(meta.required("target")).isFalse();
        assertThat(meta.invariants()).containsOnlyKeys("type", "inverse", "acyclic");
        assertThat(meta.invariants()).containsEntry("type", "fixed").containsEntry("inverse", "fixed")
            .containsEntry("acyclic", "addable");
    }

    @Test
    void an_artefact_that_names_a_modifier_without_a_place_is_refused() throws IOException {
        JsonNode root = artefact();
        ((ObjectNode) root.get("modifiers")).putObject("colour").put("types", "*");

        assertThatThrownBy(() -> MetaSchema.of(root)).isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("colour");
    }

    private static JsonNode artefact() throws IOException {
        try (InputStream in = MetaSchemaTest.class.getResourceAsStream("/meta-schema.json")) {
            return new ObjectMapper().readTree(in);
        }
    }

    private static FieldDeclaration field(String type, String maintained, boolean required, List<String> target,
                                          Optional<String> inverse, boolean acyclic, boolean resolution) {
        return new FieldDeclaration("f", type, false, required, Optional.empty(), maintained, List.of(), target,
            inverse, acyclic, resolution);
    }
}
