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
import ai.kumbuka.documents.repository.FolderRepository;
import ai.kumbuka.documents.repository.IdempotencyRepository;
import ai.kumbuka.documents.repository.MachineFieldRepository;
import ai.kumbuka.documents.repository.SchemaRepository;
import ai.kumbuka.documents.repository.ScopeAccessRepository;
import ai.kumbuka.documents.repository.SectionRepository;
import ai.kumbuka.documents.repository.TagAttachmentRepository;
import ai.kumbuka.documents.tenancy.TenantContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.lang.reflect.Field;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The rules of the domain service for the edges against mocked repositories
 * (REA-0001 S7, S8): a write that lays a section down or changes its body
 * replaces its edges and attachment references with their states, and a write
 * that leaves the body as it stands touches neither; a read of the edges
 * merges equal lines, orders them, pages them by the key of the cursor,
 * computes the state of every line of its page but those that cross into
 * another service or scope, and refuses a cursor of another document at the
 * same address. The paths through the store are the integration tests'.
 */
class EdgeServiceModuleTest {

    private static final Instant LAID = Instant.parse("2026-12-14T05:00:00.000001Z");
    private static final Instant NOW = Instant.parse("2026-12-14T06:00:00.000001Z");
    private static final UUID TENANT = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final UUID SCOPE_ID = UUID.fromString("00000000-0000-4000-8000-000000000010");
    private static final String SCOPE = "probe-documents";
    private static final String WRITER = "probe-writer";
    private static final String GUIDE = "documents://probe-documents/default/guide";
    private static final DocumentPath OTHER = new DocumentPath("default", "other", Optional.empty());

    private final DocumentRepository documents = mock(DocumentRepository.class);
    private final SectionRepository sections = mock(SectionRepository.class);
    private final EdgeRepository edges = mock(EdgeRepository.class);
    private final ScopeAccessRepository scopes = mock(ScopeAccessRepository.class);
    private final TenantContext tenants = mock(TenantContext.class);
    private final Scope scope = mock(Scope.class);
    private final DocumentService service = new DocumentService(documents, sections, edges,
        mock(IdempotencyRepository.class), scopes, mock(TagAttachmentRepository.class),
            mock(MachineFieldRepository.class), mock(FolderRepository.class), mock(SchemaRepository.class),
        CommunityFieldValues.of(), tenants, Clock.fixed(NOW, ZoneOffset.UTC));
    private final Document document = new Document(UUID.randomUUID(), SCOPE_ID,
        new DocumentDraft("default", "guide", "The guide", "How to begin", "en"), new Stamp(WRITER, LAID));

    @BeforeEach
    void aDocumentInAnOpenScope() {
        when(tenants.current()).thenReturn(TENANT);
        when(scope.id()).thenReturn(SCOPE_ID);
        when(scopes.find(SCOPE)).thenReturn(Optional.of(scope));
        when(scopes.stateNow(SCOPE_ID)).thenReturn(ScopeState.WRITABLE);
        when(documents.lock(SCOPE_ID, "default", "guide")).thenReturn(Optional.of(document));
        when(documents.find(SCOPE_ID, "default", "guide")).thenReturn(Optional.of(document));
        when(sections.insert(any())).thenAnswer(call -> call.getArgument(0));
    }

    @Test
    void a_write_on_a_free_address_lays_down_an_edge_per_address_in_its_state_and_a_reference_per_object()
            throws ReflectiveOperationException {
        ProseReference standing = internal("documents://probe-documents/default/other", OTHER);
        ProseReference absent = internal("documents://probe-documents/default/absent",
            new DocumentPath("default", "absent", Optional.empty()));
        ProseReference otherScope = new ProseReference("documents://elsewhere/default/other", "elsewhere",
            Optional.of(OTHER));
        ProseReference otherService = new ProseReference("memory-like-address", "example", Optional.empty());
        when(edges.standing(eq(SCOPE_ID), anyCollection())).thenReturn(Set.of(OTHER));
        AttachmentObject image = new AttachmentObject("image", "a".repeat(64));

        write(Optional.empty(), new BodyReferences(List.of(standing, absent, otherScope, otherService, standing),
            Set.of(image)));

        ArgumentCaptor<List<Edge>> laid = edgesCaptor();
        ArgumentCaptor<List<AttachmentReference>> referenced = referencesCaptor();
        verify(edges).replace(any(), laid.capture(), referenced.capture());
        List<String> states = new ArrayList<>();
        for (Edge edge : laid.getValue()) {
            states.add(field(edge, "targetAddress") + " " + field(edge, "state") + " " + field(edge, "origin"));
        }
        assertThat(states).containsExactly(
            "documents://probe-documents/default/other resolved prose",
            "documents://probe-documents/default/absent unresolved prose",
            "documents://elsewhere/default/other cross-service-unchecked prose",
            "memory-like-address cross-service-unchecked prose",
            "documents://probe-documents/default/other resolved prose");
        assertThat(field(laid.getValue().get(2), "targetScope")).isEqualTo("elsewhere");
        assertThat(field(laid.getValue().get(0), "fieldDefinitionId")).isNull();
        assertThat(field(laid.getValue().get(0), "createdAt")).isEqualTo(NOW);
        assertThat(referenced.getValue()).hasSize(1);
        assertThat(field(referenced.getValue().get(0), "sha256")).isEqualTo("a".repeat(64));
    }

    @Test
    void a_write_that_leaves_the_body_as_it_stands_or_changes_the_title_alone_touches_no_edge() {
        Section intro = new Section(UUID.randomUUID(), document, "intro", 1, "Intro", "Body", new Stamp(WRITER, LAID));
        when(sections.lock(document.id(), "intro")).thenReturn(Optional.of(intro));

        service.write(SCOPE, WRITER, "default", "guide", "intro", Optional.of(LAID.toString()),
            new SectionWrite(Optional.of("Intro"), Optional.of("Body"), BodyReferences.NONE), Optional.empty());
        service.write(SCOPE, WRITER, "default", "guide", "intro", Optional.of(LAID.toString()),
            new SectionWrite(Optional.of("Other"), Optional.empty(), BodyReferences.NONE), Optional.empty());

        verify(edges, never()).replace(any(), any(), any());
    }

    @Test
    void a_write_that_changes_the_body_replaces_the_edges_of_the_section() {
        Section intro = new Section(UUID.randomUUID(), document, "intro", 1, "Intro", "Body", new Stamp(WRITER, LAID));
        when(sections.lock(document.id(), "intro")).thenReturn(Optional.of(intro));

        service.write(SCOPE, WRITER, "default", "guide", "intro", Optional.of(LAID.toString()),
            new SectionWrite(Optional.empty(), Optional.of("New body"), BodyReferences.NONE), Optional.empty());

        verify(edges).replace(intro.id(), List.of(), List.of());
    }

    @Test
    void equal_lines_are_one_and_the_lines_run_outgoing_first_each_by_source_target_and_origin() {
        when(edges.outOfDocument(document.id())).thenReturn(List.of(
            line(EdgeLine.OUTGOING, "default/guide/usage", "documents://probe-documents/default/b", "unresolved"),
            line(EdgeLine.OUTGOING, "default/guide/intro", "documents://probe-documents/default/b", "unresolved"),
            line(EdgeLine.OUTGOING, "default/guide/intro", "documents://probe-documents/default/b", "unresolved"),
            line(EdgeLine.OUTGOING, "default/guide/intro", "x://elsewhere", Edge.CROSS_SERVICE_UNCHECKED)));
        when(edges.into(SCOPE_ID, GUIDE, true)).thenReturn(List.of(
            line(EdgeLine.INCOMING, "default/a/x", GUIDE + "/intro", "resolved"),
            line(EdgeLine.INCOMING, "default/a/x", GUIDE + "/intro", "resolved")));
        when(edges.standing(eq(SCOPE_ID), anyCollection())).thenReturn(Set.of(
            new DocumentPath("default", "guide", Optional.of("intro"))));

        EdgePage page = refs(Optional.empty(), Optional.empty());

        assertThat(page.edges()).extracting(line -> line.direction() + " " + line.source().text() + " "
            + line.target() + " " + line.state()).containsExactly(
            "outgoing default/guide/intro documents://probe-documents/default/b unresolved",
            "outgoing default/guide/intro x://elsewhere cross-service-unchecked",
            "outgoing default/guide/usage documents://probe-documents/default/b unresolved",
            "incoming default/a/x " + GUIDE + "/intro resolved");
        assertThat(page.remaining()).isZero();
        assertThat(page.nextCursor()).isEmpty();
    }

    @Test
    void the_state_is_computed_on_the_read_and_a_stored_state_is_not_taken_over() {
        when(edges.outOfDocument(document.id())).thenReturn(List.of(
            line(EdgeLine.OUTGOING, "default/guide/intro", "documents://probe-documents/default/other", "unresolved"),
            line(EdgeLine.OUTGOING, "default/guide/intro", "documents://probe-documents/default/gone", "resolved")));
        when(edges.standing(eq(SCOPE_ID), anyCollection())).thenReturn(Set.of(OTHER));

        EdgePage page = refs(Optional.empty(), Optional.empty());

        assertThat(page.edges()).extracting(EdgeLine::state).containsExactly("unresolved", "resolved");
        assertThat(page.edges()).extracting(EdgeLine::target).containsExactly(
            "documents://probe-documents/default/gone", "documents://probe-documents/default/other");
    }

    @Test
    void four_hundred_fifty_incoming_edges_come_on_three_pages_each_once() {
        List<EdgeLine> incoming = new ArrayList<>();
        for (int i = 0; i < 450; i++) {
            incoming.add(line(EdgeLine.INCOMING, String.format("default/source-%03d/part", i), GUIDE, "resolved"));
        }
        when(edges.into(SCOPE_ID, GUIDE, true)).thenReturn(incoming);
        when(edges.standing(eq(SCOPE_ID), anyCollection())).thenReturn(Set.of(
            new DocumentPath("default", "guide", Optional.empty())));

        Set<String> seen = new HashSet<>();
        List<Long> remaining = new ArrayList<>();
        List<Integer> sizes = new ArrayList<>();
        Optional<EdgeCursor> after = Optional.empty();
        do {
            EdgePage page = refs(Optional.empty(), after);
            page.edges().forEach(line -> assertThat(seen.add(line.source().text())).as(line.toString()).isTrue());
            sizes.add(page.edges().size());
            remaining.add(page.remaining());
            after = page.nextCursor().map(EdgeCursor::read);
        } while (after.isPresent());

        assertThat(sizes).containsExactly(200, 200, 50);
        assertThat(remaining).containsExactly(250L, 50L, 0L);
        assertThat(seen).hasSize(450);
    }

    @Test
    void a_cursor_of_another_document_at_the_same_address_is_foreign_and_an_absent_section_is_not_found() {
        EdgeCursor other = new EdgeCursor(TENANT, SCOPE, "default", "guide", UUID.randomUUID(), Optional.empty(),
            new EdgeKey(EdgeLine.OUTGOING, "default/guide", "t", "prose"));

        assertThatThrownBy(() -> refs(Optional.empty(), Optional.of(other)))
            .isInstanceOfSatisfying(DocumentsException.class, refused -> {
                assertThat(refused.reason()).isEqualTo(DocumentsException.Reason.CURSOR_FOREIGN);
                assertThat(refused.offenders()).containsExactly("after");
            });
        assertThatThrownBy(() -> refs(Optional.of("absent"), Optional.empty()))
            .isInstanceOfSatisfying(DocumentsException.class, refused ->
                assertThat(refused.reason()).isEqualTo(DocumentsException.Reason.NOT_FOUND));
    }

    @Test
    void the_edges_of_a_section_are_its_own_and_those_whose_target_is_its_address() {
        Section intro = new Section(UUID.randomUUID(), document, "intro", 1, "Intro", "Body", new Stamp(WRITER, LAID));
        when(sections.find(document.id(), "intro")).thenReturn(Optional.of(intro));
        when(edges.outOfSection(intro.id())).thenReturn(List.of(line(EdgeLine.OUTGOING, "default/guide/intro",
            "x://elsewhere", Edge.CROSS_SERVICE_UNCHECKED)));
        when(edges.into(SCOPE_ID, GUIDE + "/intro", false)).thenReturn(List.of());

        EdgePage page = refs(Optional.of("intro"), Optional.empty());

        assertThat(page.section()).isPresent();
        assertThat(page.edges()).hasSize(1);
        verify(edges, never()).outOfDocument(any());
    }

    private EdgePage refs(Optional<String> section, Optional<EdgeCursor> after) {
        return service.refs(SCOPE, SCOPE_ID, new EdgeRequest("default", "guide", section,
            GUIDE + section.map(slug -> "/" + slug).orElse(""), after));
    }

    private void write(Optional<String> token, BodyReferences references) {
        service.write(SCOPE, WRITER, "default", "guide", "intro", token,
            new SectionWrite(Optional.of("Intro"), Optional.of("Body"), references), Optional.empty());
    }

    private static ProseReference internal(String target, DocumentPath path) {
        return new ProseReference(target, SCOPE, Optional.of(path));
    }

    private static EdgeLine line(String direction, String source, String target, String state) {
        return new EdgeLine(direction, DocumentPath.of("documents://" + SCOPE + "/" + source), target, "prose",
            state);
    }

    @SuppressWarnings("unchecked")
    private static ArgumentCaptor<List<Edge>> edgesCaptor() {
        return ArgumentCaptor.forClass(List.class);
    }

    @SuppressWarnings("unchecked")
    private static ArgumentCaptor<List<AttachmentReference>> referencesCaptor() {
        return ArgumentCaptor.forClass(List.class);
    }

    private static Object field(Object target, String name) throws ReflectiveOperationException {
        Field declared = target.getClass().getDeclaredField(name);
        declared.setAccessible(true);
        return declared.get(target);
    }
}
