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
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The rule of resolution of a former address (REA-0001 A1; the concept of
 * sections, declarations and edges, section 13), without the store: which
 * former addresses are looked up for an address given what stands there, and
 * which current address follows, one hop.
 */
class MovedTest {

    private static final DocumentPath DOCUMENT = new DocumentPath("default", "old", Optional.empty());
    private static final DocumentPath SECTION = new DocumentPath("default", "old", Optional.of("intro"));

    @Test
    void an_object_that_stands_goes_before_every_redirect() {
        Map<String, String> redirects = Map.of("default/old", "default/new", "default/old/intro", "default/x");
        for (Occupancy held : List.of(Occupancy.LIVE, Occupancy.TRASHED)) {
            assertThat(Moved.candidates(DOCUMENT, Optional.of(held))).isEmpty();
            assertThat(Moved.candidates(SECTION, Optional.of(held))).isEmpty();
            assertThat(Moved.current(SECTION, Optional.of(held), redirects)).isEmpty();
        }
    }

    @Test
    void a_document_address_where_no_document_stands_looks_up_itself() {
        assertThat(Moved.candidates(DOCUMENT, Optional.empty())).containsExactly("default/old");
        assertThat(Moved.current(DOCUMENT, Optional.empty(), Map.of("default/old", "default/new")))
            .contains(new DocumentPath("default", "new", Optional.empty()));
        assertThat(Moved.current(DOCUMENT, Optional.empty(), Map.of())).isEmpty();
    }

    @Test
    void a_section_address_under_a_document_that_stands_looks_up_itself_alone() {
        Map<String, String> documentOnly = Map.of("default/old", "default/new");
        assertThat(Moved.candidates(SECTION, Optional.of(Occupancy.DOCUMENT_ONLY))).containsExactly(
            "default/old/intro");
        assertThat(Moved.current(SECTION, Optional.of(Occupancy.DOCUMENT_ONLY), documentOnly))
            .as("the redirect of a document that stands is not followed").isEmpty();
        assertThat(Moved.current(SECTION, Optional.of(Occupancy.DOCUMENT_ONLY), Map.of("default/old/intro",
            "default/other/part"))).contains(new DocumentPath("default", "other", Optional.of("part")));
    }

    @Test
    void a_section_address_under_no_document_takes_its_own_redirect_before_that_of_its_document() {
        assertThat(Moved.candidates(SECTION, Optional.empty())).containsExactly("default/old/intro", "default/old");
        assertThat(Moved.current(SECTION, Optional.empty(), Map.of("default/old", "default/new",
            "default/old/intro", "default/other/part")))
            .contains(new DocumentPath("default", "other", Optional.of("part")));
        assertThat(Moved.current(SECTION, Optional.empty(), Map.of("default/old", "default/new")))
            .contains(new DocumentPath("default", "new", Optional.of("intro")));
    }

    @Test
    void one_hop_the_current_address_is_not_looked_up_again() {
        Map<String, String> chain = Map.of("default/old", "default/new", "default/new", "default/newer");
        assertThat(Moved.current(DOCUMENT, Optional.empty(), chain))
            .contains(new DocumentPath("default", "new", Optional.empty()));
    }

    @Test
    void a_redirect_outside_the_form_of_an_address_within_the_scope_fails_loudly() {
        assertThatThrownBy(() -> Moved.current(DOCUMENT, Optional.empty(), Map.of("default/old", "no-folder")))
            .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> Moved.current(SECTION, Optional.empty(), Map.of("default/old", "default/new/s")))
            .as("a document redirected onto a section has no address for its sections")
            .isInstanceOf(IllegalStateException.class);
    }
}
