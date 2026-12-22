/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The bounds of a page of the outline and of the full document (REA-0001 S8,
 * A4): at most 100 sections, and in the full document at most 262144 bytes of
 * body besides, whichever is reached first; at least one section a page,
 * whatever its size; a section is never split.
 */
class ProjectionTest {

    @Test
    void the_outline_cuts_at_100_sections_whatever_their_size() {
        List<SectionLine> candidates = lines(150, 65_536);

        assertThat(Projection.OUTLINE.page(candidates)).hasSize(100).isEqualTo(candidates.subList(0, 100));
    }

    @Test
    void the_full_document_cuts_at_262144_bytes_of_body_or_at_100_sections_whichever_comes_first() {
        assertThat(Projection.FULLDOCUMENT.page(lines(5, 65_536))).as("four at the hard bound fill a page")
            .hasSize(4);
        List<SectionLine> oneByteMore = new ArrayList<>(lines(1, 1));
        oneByteMore.addAll(lines(4, 65_536));
        assertThat(Projection.FULLDOCUMENT.page(oneByteMore)).as("one byte past the bound starts the next page")
            .hasSize(4);
        assertThat(Projection.FULLDOCUMENT.page(lines(150, 10))).as("small sections fill 100").hasSize(100);
        assertThat(Projection.FULLDOCUMENT.page(List.of())).isEmpty();
    }

    @Test
    void a_page_holds_at_least_one_section_even_where_it_alone_passes_the_bound() {
        List<SectionLine> candidates = lines(3, 300);

        assertThat(Projection.cut(candidates, 100, 200)).containsExactly(candidates.get(0));
        assertThat(Projection.cut(candidates, 100, 600)).containsExactly(candidates.get(0), candidates.get(1));
    }

    @Test
    void the_views_of_a_whole_document_are_outline_and_fulldocument_and_refs_is_none_of_them() {
        assertThat(Projection.spelled("outline")).contains(Projection.OUTLINE);
        assertThat(Projection.spelled("fulldocument")).contains(Projection.FULLDOCUMENT);
        assertThat(Projection.spelled("meta")).isEmpty();
        assertThat(Projection.spelled("refs")).as("refs reads the edges, of a document and of a section, and pages "
            + "by a cursor of its own").isEmpty();
    }

    private static List<SectionLine> lines(int count, long size) {
        List<SectionLine> lines = new ArrayList<>();
        for (int i = 1; i <= count; i++) {
            lines.add(new SectionLine(UUID.randomUUID(), "part-" + size + "-" + i, "Part " + i, i, size, "active",
                Optional.empty(), 1));
        }
        return lines;
    }
}
