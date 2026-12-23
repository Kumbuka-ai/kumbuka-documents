/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import ai.kumbuka.documents.repository.DocumentRepository;
import ai.kumbuka.documents.repository.EdgeRepository;
import ai.kumbuka.documents.repository.MachineFieldRepository;
import ai.kumbuka.documents.repository.SectionRepository;
import ai.kumbuka.documents.repository.TagAttachmentRepository;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The expansion of a query where an object vanishes between two statements of
 * the call (REA-0001 S8; the concept of the documents, section 6), against
 * mocked repositories, the one way to place a change between two statements:
 * an outgoing edge whose target the computation of the states found standing
 * and the read of the objects no longer finds reads {@code unresolved}, never
 * {@code resolved} without an object; and an incoming edge whose source the
 * read of the objects no longer finds is left out, its edge spent from the
 * budget and counted neither under {@code edges} nor under {@code remaining}.
 * No call fails on either.
 */
class EdgeExpansionModuleTest {

    private static final UUID SCOPE_ID = UUID.fromString("00000000-0000-4000-8000-000000000010");
    private static final String SCOPE = "probe-documents";
    private static final String PREFIX = "documents://probe-documents/";
    private static final Instant NOW = Instant.parse("2026-12-23T06:00:00.000001Z");

    private final EdgeRepository edges = mock(EdgeRepository.class);
    private final DocumentRepository documents = mock(DocumentRepository.class);
    private final SectionRepository sections = mock(SectionRepository.class);
    private final EdgeExpansion expansion = new EdgeExpansion(edges, documents, sections,
        mock(TagAttachmentRepository.class), mock(MachineFieldRepository.class), new EdgeIndex(edges, documents));

    @Test
    void an_outgoing_edge_to_an_object_gone_before_it_is_read_is_unresolved_and_carries_no_object() {
        UUID page = UUID.randomUUID();
        DocumentPath gone = new DocumentPath("default", "gone", Optional.empty());
        EdgeLine line = new EdgeLine(EdgeLine.OUTGOING, new DocumentPath("default", "page", Optional.of("s")),
            PREFIX + "default/gone", Edge.PROSE, Edge.RESOLVED);
        when(edges.countOut(eq(SCOPE_ID), eq(true), anyCollection())).thenReturn(Map.of(page.toString(), 1L));
        when(edges.readOut(eq(SCOPE_ID), eq(true), anyCollection(), any(), anyInt()))
            .thenReturn(List.of(new OwnedEdge(page.toString(), line)));
        when(edges.standing(eq(SCOPE_ID), anyCollection())).thenReturn(Set.of(gone));
        when(documents.at(eq(SCOPE_ID), anyList())).thenReturn(List.of());

        Map<DocumentPath, Expanded> found = expansion.expand(SCOPE, SCOPE_ID, PREFIX, List.of(new EdgeExpansion.Node(
            new DocumentPath("default", "page", Optional.empty()), page)), List.of(new Expand.Reach(Relation.OUTGOING,
            1)), NOW);

        Expanded.Branch branch = found.get(new DocumentPath("default", "page", Optional.empty())).branches().get(0);
        assertThat(branch.edges()).hasSize(1);
        assertThat(branch.edges().get(0).line().state()).as("found standing, gone at the read").isEqualTo("unresolved");
        assertThat(branch.edges().get(0).object()).isEmpty();
        assertThat(branch.remaining()).isZero();
    }

    @Test
    void an_incoming_edge_whose_source_is_gone_before_it_is_read_is_left_out_and_counted_nowhere() {
        UUID page = UUID.randomUUID();
        DocumentPath target = new DocumentPath("default", "page", Optional.empty());
        EdgeLine line = new EdgeLine(EdgeLine.INCOMING, new DocumentPath("default", "source", Optional.of("s")),
            PREFIX + "default/page", Edge.PROSE, Edge.RESOLVED);
        when(edges.countIn(eq(SCOPE_ID), eq(true), anyCollection())).thenReturn(Map.of(PREFIX + "default/page", 1L));
        when(edges.readIn(eq(SCOPE_ID), eq(true), anyCollection(), any(), anyInt()))
            .thenReturn(List.of(new OwnedEdge(PREFIX + "default/page", line)));
        when(edges.standing(eq(SCOPE_ID), anyCollection())).thenReturn(Set.of(target));
        when(sections.at(eq(SCOPE_ID), anyList())).thenReturn(List.of());

        Map<DocumentPath, Expanded> found = expansion.expand(SCOPE, SCOPE_ID, PREFIX, List.of(new EdgeExpansion.Node(
            target, page)), List.of(new Expand.Reach(Relation.INCOMING, 2)), NOW);

        Expanded.Branch branch = found.get(target).branches().get(0);
        assertThat(branch.relation()).isEqualTo(Relation.INCOMING);
        assertThat(branch.edges()).as("the source is gone: no incoming edge any more").isEmpty();
        assertThat(branch.remaining()).as("read and spent, so not remaining either").isZero();
    }
}
