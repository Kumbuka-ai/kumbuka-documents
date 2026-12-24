/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import ai.kumbuka.documents.repository.DocumentRepository;
import ai.kumbuka.documents.repository.EdgeCondition;
import ai.kumbuka.documents.repository.EdgeRepository;
import ai.kumbuka.documents.repository.MachineFieldRepository;
import ai.kumbuka.documents.repository.SectionRepository;
import ai.kumbuka.documents.repository.TagAttachmentRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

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
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The expansion of a query where an object vanishes between two statements of
 * the call (REA-0001 S8; the concept of the documents, section 6), against
 * mocked repositories, the one way to place a change between two statements:
 * an outgoing edge whose target the computation of the states found standing
 * and the read of the objects no longer finds reads {@code unresolved}, never
 * {@code resolved} without an object, and one whose target the computation
 * found standing and the read of the objects finds in the trash reads
 * {@code trashed}, never {@code resolved} without an object; and an incoming
 * edge whose source the read of the objects no longer finds is left out, its
 * edge spent from the budget and counted neither under {@code edges} nor under
 * {@code remaining}. No call fails on any of them. And the selection of a
 * relation: the object at the other end carries the members it chooses for its
 * kind, and the tags, the state of the summary and the sums are read only
 * where it chooses them -- with {@code select=title} none of them, with
 * {@code *} each once. And the filter of a relation: without it, the
 * statements that count and read the edges carry no condition
 * ({@link EdgeCondition#none}); with it, both carry the same condition, and
 * an object that met it in those statements and is gone at the read of the
 * objects keeps the rule above -- the edge reads {@code unresolved}, without
 * an object.
 */
class EdgeExpansionModuleTest {

    private static final UUID SCOPE_ID = UUID.fromString("00000000-0000-4000-8000-000000000010");
    private static final String SCOPE = "probe-documents";
    private static final String PREFIX = "documents://probe-documents/";
    private static final Instant NOW = Instant.parse("2026-12-23T06:00:00.000001Z");

    private final EdgeRepository edges = mock(EdgeRepository.class);
    private final DocumentRepository documents = mock(DocumentRepository.class);
    private final SectionRepository sections = mock(SectionRepository.class);
    private final TagAttachmentRepository tags = mock(TagAttachmentRepository.class);
    private final MachineFieldRepository machineFields = mock(MachineFieldRepository.class);
    private final EdgeExpansion expansion = new EdgeExpansion(edges, documents, sections, tags, machineFields,
        new EdgeIndex(edges, documents));

    @Test
    void an_outgoing_edge_to_an_object_gone_before_it_is_read_is_unresolved_and_carries_no_object() {
        UUID page = UUID.randomUUID();
        DocumentPath gone = new DocumentPath("default", "gone", Optional.empty());
        EdgeLine line = new EdgeLine(EdgeLine.OUTGOING, new DocumentPath("default", "page", Optional.of("s")),
            PREFIX + "default/gone", Edge.PROSE, Edge.RESOLVED);
        when(edges.countOut(eq(SCOPE_ID), eq(true), anyCollection(), any())).thenReturn(Map.of(page.toString(), 1L));
        when(edges.readOut(eq(SCOPE_ID), eq(true), anyCollection(), any(), anyInt(), any()))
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
        when(edges.countIn(eq(SCOPE_ID), eq(true), anyCollection(), any())).thenReturn(Map.of(PREFIX + "default/page", 1L));
        when(edges.readIn(eq(SCOPE_ID), eq(true), anyCollection(), any(), anyInt(), any()))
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
    @Test
    void an_outgoing_edge_to_a_target_found_standing_and_in_the_trash_at_the_read_is_trashed_without_object() {
        UUID page = UUID.randomUUID();
        DocumentPath binned = new DocumentPath("default", "binned", Optional.empty());
        EdgeLine line = new EdgeLine(EdgeLine.OUTGOING, new DocumentPath("default", "page", Optional.of("s")),
            PREFIX + "default/binned", Edge.PROSE, Edge.RESOLVED);
        when(edges.countOut(eq(SCOPE_ID), eq(true), anyCollection(), any())).thenReturn(Map.of(page.toString(), 1L));
        when(edges.readOut(eq(SCOPE_ID), eq(true), anyCollection(), any(), anyInt(), any()))
            .thenReturn(List.of(new OwnedEdge(page.toString(), line)));
        when(edges.standing(eq(SCOPE_ID), anyCollection())).thenReturn(Set.of(binned));
        Document trashed = new Document(UUID.randomUUID(), SCOPE_ID, new DocumentDraft("default", "binned", "t", "p",
            "en"), new Stamp("probe-writer", NOW));
        trashed.trash(new Stamp("someone", NOW));
        when(documents.at(eq(SCOPE_ID), anyList())).thenReturn(List.of(trashed));

        Map<DocumentPath, Expanded> found = expansion.expand(SCOPE, SCOPE_ID, PREFIX, List.of(new EdgeExpansion.Node(
            new DocumentPath("default", "page", Optional.empty()), page)), List.of(new Expand.Reach(Relation.OUTGOING,
            1)), NOW);

        Expanded.Branch branch = found.get(new DocumentPath("default", "page", Optional.empty())).branches().get(0);
        assertThat(branch.edges()).hasSize(1);
        assertThat(branch.edges().get(0).line().state()).as("found standing, in the trash at the read")
            .isEqualTo("trashed");
        assertThat(branch.edges().get(0).object()).as("never resolved without an object").isEmpty();
        assertThat(branch.remaining()).isZero();
    }

    @Test
    void without_a_filter_the_count_and_the_read_carry_no_condition() {
        reached("outgoing(levels=1;select=title)");
        verify(edges).countOut(eq(SCOPE_ID), eq(true), anyCollection(), eq(EdgeCondition.none()));
        verify(edges).readOut(eq(SCOPE_ID), eq(true), anyCollection(), any(), anyInt(), eq(EdgeCondition.none()));
    }

    @Test
    void with_a_filter_the_count_and_the_read_carry_one_condition_and_a_vanished_object_keeps_the_rule() {
        UUID page = UUID.randomUUID();
        DocumentPath gone = new DocumentPath("default", "gone", Optional.empty());
        EdgeLine line = new EdgeLine(EdgeLine.OUTGOING, new DocumentPath("default", "page", Optional.of("s")),
            PREFIX + "default/gone", Edge.PROSE, Edge.RESOLVED);
        when(edges.countOut(eq(SCOPE_ID), eq(true), anyCollection(), any())).thenReturn(Map.of(page.toString(), 1L));
        when(edges.readOut(eq(SCOPE_ID), eq(true), anyCollection(), any(), anyInt(), any()))
            .thenReturn(List.of(new OwnedEdge(page.toString(), line)));
        when(edges.standing(eq(SCOPE_ID), anyCollection())).thenReturn(Set.of(gone));
        when(documents.at(eq(SCOPE_ID), anyList())).thenReturn(List.of());

        Map<DocumentPath, Expanded> found = expansion.expand(SCOPE, SCOPE_ID, PREFIX, List.of(new EdgeExpansion.Node(
            new DocumentPath("default", "page", Optional.empty()), page)),
            Expand.read("outgoing(levels=1;filter=title eq 'Gone')").orElseThrow().reaches(), NOW);

        ArgumentCaptor<EdgeCondition> counted = ArgumentCaptor.forClass(EdgeCondition.class);
        ArgumentCaptor<EdgeCondition> read = ArgumentCaptor.forClass(EdgeCondition.class);
        verify(edges).countOut(eq(SCOPE_ID), eq(true), anyCollection(), counted.capture());
        verify(edges).readOut(eq(SCOPE_ID), eq(true), anyCollection(), any(), anyInt(), read.capture());
        assertThat(counted.getValue()).as("the count carries a condition, not the empty one; what it lets through "
            + "the integration tests of the filter show against the database").isNotEqualTo(EdgeCondition.none());
        assertThat(read.getValue()).as("the read carries the same").isSameAs(counted.getValue());
        Expanded.Branch branch = found.get(new DocumentPath("default", "page", Optional.empty())).branches().get(0);
        assertThat(branch.edges()).hasSize(1);
        assertThat(branch.edges().get(0).line().state()).as("met the filter, gone at the read")
            .isEqualTo("unresolved");
        assertThat(branch.edges().get(0).object()).isEmpty();
        assertThat(branch.remaining()).isZero();
    }

    @Test
    void the_selection_title_reads_no_tags_no_state_and_no_sums_and_shows_the_title_alone() {
        Expanded.Link link = reached("outgoing(levels=1;select=title)");
        DocumentHit object = (DocumentHit) link.object().orElseThrow();
        assertThat(object.fields()).containsExactly(Map.entry("title", "Target"));
        assertThat(object.omitted()).containsExactly("purpose", "language", "summary", "existence",
            "trashed_by", "trashed_at", "version", "created_at", "updated_at", "creator", "contributor", "tags",
            "derived_summary_state", "totals");
        verify(tags, never()).ofDocuments(any(), anyCollection());
        verify(machineFields, never()).summariesOfDocuments(any(), anyCollection());
        verify(sections, never()).totals(any(), anyCollection());
    }

    @Test
    void a_selection_of_section_members_alone_leaves_a_document_with_empty_fields_and_every_member_omitted() {
        Expanded.Link link = reached("outgoing(levels=1;select=slug,ordinal)");
        DocumentHit object = (DocumentHit) link.object().orElseThrow();
        assertThat(object.fields()).as("the object stands, with empty fields").isEmpty();
        assertThat(object.omitted()).containsExactly("title", "purpose", "language", "summary", "existence",
            "trashed_by", "trashed_at", "version", "created_at", "updated_at", "creator", "contributor", "tags",
            "derived_summary_state", "totals");
        verify(tags, never()).ofDocuments(any(), anyCollection());
        verify(machineFields, never()).summariesOfDocuments(any(), anyCollection());
        verify(sections, never()).totals(any(), anyCollection());
    }

    @Test
    void the_selection_every_reads_the_tags_the_state_and_the_sums_once_each() {
        Expanded.Link link = reached("outgoing(levels=1;select=*)");
        DocumentHit object = (DocumentHit) link.object().orElseThrow();
        assertThat(object.omitted()).isEmpty();
        assertThat(object.fields()).containsKeys("title", "tags", "derived_summary_state", "totals");
        verify(tags, times(1)).ofDocuments(eq(SCOPE_ID), anyCollection());
        verify(machineFields, times(1)).summariesOfDocuments(eq(SCOPE_ID), anyCollection());
        verify(sections, times(1)).totals(eq(SCOPE_ID), anyCollection());
    }

    /**
     * The one edge of the document page to the live document target, read
     * under {@code expand}, with the object at its other end.
     */
    private Expanded.Link reached(String expand) {
        UUID page = UUID.randomUUID();
        DocumentPath target = new DocumentPath("default", "target", Optional.empty());
        EdgeLine line = new EdgeLine(EdgeLine.OUTGOING, new DocumentPath("default", "page", Optional.of("s")),
            PREFIX + "default/target", Edge.PROSE, Edge.RESOLVED);
        when(edges.countOut(eq(SCOPE_ID), eq(true), anyCollection(), any())).thenReturn(Map.of(page.toString(), 1L));
        when(edges.readOut(eq(SCOPE_ID), eq(true), anyCollection(), any(), anyInt(), any()))
            .thenReturn(List.of(new OwnedEdge(page.toString(), line)));
        when(edges.standing(eq(SCOPE_ID), anyCollection())).thenReturn(Set.of(target));
        when(documents.at(eq(SCOPE_ID), anyList())).thenReturn(List.of(new Document(UUID.randomUUID(), SCOPE_ID,
            new DocumentDraft("default", "target", "Target", "p", "en"), new Stamp("probe-writer", NOW))));

        Map<DocumentPath, Expanded> found = expansion.expand(SCOPE, SCOPE_ID, PREFIX, List.of(new EdgeExpansion.Node(
            new DocumentPath("default", "page", Optional.empty()), page)), Expand.read(expand).orElseThrow().reaches(),
            NOW);

        Expanded.Branch branch = found.get(new DocumentPath("default", "page", Optional.empty())).branches().get(0);
        assertThat(branch.edges()).hasSize(1);
        assertThat(branch.edges().get(0).line().state()).isEqualTo("resolved");
        return branch.edges().get(0);
    }
}
