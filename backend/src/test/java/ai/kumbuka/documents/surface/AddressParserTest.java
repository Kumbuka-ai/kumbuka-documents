/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.surface;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The grammar of an address and of its parts (ADR-0009, C3.2, REA-0001 S4). */
class AddressParserTest {

    @Test
    void an_address_is_read_back_from_the_text_it_renders() {
        AddressParser.Address address = AddressParser.read(AddressParser.render("probe-documents", "default",
            "release-notes"));

        assertThat(address).isEqualTo(new AddressParser.Address("probe-documents", "default", "release-notes",
            Optional.empty()));
        assertThat(address.toString()).isEqualTo("documents://probe-documents/default/release-notes");
    }

    @Test
    void a_section_address_is_in_the_grammar() {
        assertThat(AddressParser.read("documents://probe-documents/default/guide/setup").section())
            .contains("setup");
    }

    @Test
    void an_upper_case_part_is_refused_and_never_folded() {
        for (String text : List.of("documents://Probe/default/guide", "documents://probe/Default/guide",
                "documents://probe/default/Guide", "DOCUMENTS://probe/default/guide")) {
            assertThatThrownBy(() -> AddressParser.read(text)).as(text)
                .isInstanceOfSatisfying(SurfaceException.class, refused -> {
                    assertThat(refused.code()).isEqualTo(RefusalCode.ADDRESS_MALFORMED);
                    assertThat(refused.offenders()).containsExactly("address");
                });
        }
        assertThat(AddressParser.isSlug("Guide")).isFalse();
    }

    @Test
    void a_slug_takes_the_selector_grammar_and_at_most_63_characters() {
        assertThat(AddressParser.isSlug("a")).isTrue();
        assertThat(AddressParser.isSlug("release_notes-2026")).isTrue();
        assertThat(AddressParser.isSlug("a".repeat(63))).isTrue();
        assertThat(AddressParser.isSlug("a".repeat(64))).isFalse();
        assertThat(AddressParser.isSlug("2026-notes")).as("a slug starts with a letter").isFalse();
        assertThat(AddressParser.isSlug("release notes")).isFalse();
        assertThat(AddressParser.isSlug("")).isFalse();
        assertThatThrownBy(() -> AddressParser.slug("Release"))
            .isInstanceOfSatisfying(SurfaceException.class, refused -> {
                assertThat(refused.code()).isEqualTo(RefusalCode.ADDRESS_MALFORMED);
                assertThat(refused.offenders()).containsExactly("slug");
            });
    }

    @Test
    void the_reserved_names_are_no_scope() {
        assertThat(AddressParser.isScope("declaration")).isFalse();
        assertThat(AddressParser.isScope("whoami")).isFalse();
        assertThat(AddressParser.isScope("probe-documents")).isTrue();
        assertThat(AddressParser.isScope("a".repeat(64))).isFalse();
    }

    @Test
    void an_address_without_its_document_is_truncated_and_names_what_it_carries() {
        assertThat(AddressParser.truncated("documents://probe-documents/default")).contains(List.of(Verb.CREATE, Verb.QUERY));
        assertThat(AddressParser.truncated("documents://probe-documents/default/")).contains(List.of(Verb.CREATE, Verb.QUERY));
        assertThat(AddressParser.truncated("documents://probe-documents")).contains(List.of(Verb.DIGEST));
        assertThat(AddressParser.truncated("documents://probe-documents/default/guide")).isEmpty();
        assertThat(AddressParser.truncated("documents://Probe/default")).isEmpty();
        assertThat(AddressParser.truncated("other://probe-documents/default")).isEmpty();
    }
}
