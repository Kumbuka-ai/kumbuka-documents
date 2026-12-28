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
import org.junit.jupiter.api.function.Executable;

import java.lang.reflect.Field;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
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
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The rules of the domain service for former addresses and the markers
 * against mocked repositories (REA-0001 S4, S8, A1, A5): the read resolves an
 * address by the rule of resolution; edit, write and remove on a former
 * address are refused with {@code ADDRESS_MOVED} and change nothing; a free
 * section address a redirect holds is never laid down; a create on a slug a
 * redirect holds is refused as occupied; the state of a line of the edges is
 * computed for the whole page, the trash and the redirect markers among them;
 * a section of a document in the trash reports the state of its document. The
 * paths through the store are the integration tests'.
 */
class RedirectServiceModuleTest {

    private static final Instant LAID = Instant.parse("2026-12-14T05:00:00.000001Z");
    private static final Instant NOW = Instant.parse("2026-12-14T06:00:00.000001Z");
    private static final UUID TENANT = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final UUID SCOPE_ID = UUID.fromString("00000000-0000-4000-8000-000000000010");
    private static final String SCOPE = "probe-documents";
    private static final String WRITER = "probe-writer";
    private static final String OWN = "documents://" + SCOPE + "/";
    private static final String TOKEN = "2026-12-14T05:00:00.000001Z";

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
    private final Document guide = new Document(UUID.randomUUID(), SCOPE_ID,
        new DocumentDraft("default", "guide", "The guide", "How to begin", "en"), new Stamp(WRITER, LAID));

    /** What stands in the store, by address within the scope. */
    private final Map<DocumentPath, Occupancy> store = new HashMap<>();

    /** The redirects of the scope, former address to current address. */
    private final Map<String, String> redirects = new HashMap<>();

    @BeforeEach
    void anOpenScopeTheGuideAndAStoreOfAddresses() {
        when(tenants.current()).thenReturn(TENANT);
        when(scope.id()).thenReturn(SCOPE_ID);
        when(scopes.stateNow(SCOPE_ID)).thenReturn(ScopeState.WRITABLE);
        when(scopes.find(SCOPE)).thenReturn(Optional.of(scope));
        when(documents.find(SCOPE_ID, "default", "guide")).thenReturn(Optional.of(guide));
        when(documents.lock(SCOPE_ID, "default", "guide")).thenReturn(Optional.of(guide));
        when(documents.occupancy(eq(SCOPE_ID), anyCollection())).thenAnswer(call -> {
            Map<DocumentPath, Occupancy> held = new HashMap<>();
            for (DocumentPath path : call.<Collection<DocumentPath>>getArgument(1)) {
                Optional.ofNullable(store.get(path)).ifPresent(state -> held.put(path, state));
            }
            return held;
        });
        when(documents.redirects(eq(SCOPE_ID), anyCollection())).thenAnswer(call -> {
            Map<String, String> found = new HashMap<>();
            for (String former : call.<Collection<String>>getArgument(1)) {
                Optional.ofNullable(redirects.get(former)).ifPresent(current -> found.put(former, current));
            }
            return found;
        });
        when(edges.standing(eq(SCOPE_ID), anyCollection())).thenAnswer(call -> {
            Set<DocumentPath> standing = new HashSet<>();
            for (DocumentPath path : call.<Collection<DocumentPath>>getArgument(1)) {
                if (store.get(path) == Occupancy.LIVE) {
                    standing.add(path);
                }
            }
            return standing;
        });
        store.put(path("default/guide"), Occupancy.LIVE);
    }

    @Test
    void every_line_of_a_page_is_computed_onto_its_marker_with_one_lookup_of_the_redirects() {
        store.put(path("default/trash"), Occupancy.TRASHED);
        store.put(path("default/trash/kept"), Occupancy.TRASHED);
        store.put(path("default/trash/absent"), Occupancy.DOCUMENT_ONLY);
        store.put(path("default/live"), Occupancy.LIVE);
        store.put(path("default/live/intro"), Occupancy.LIVE);
        redirects.put("default/old", "default/live");
        redirects.put("default/old-trash", "default/trash/kept");
        redirects.put("default/old-nowhere", "default/nowhere");
        List<String> targets = List.of("default/live", "default/trash", "default/trash/kept", "default/trash/absent",
            "default/old", "default/old/intro", "default/old-trash", "default/old-nowhere");
        when(edges.outOfDocument(guide.id())).thenReturn(targets.stream().map(target -> new EdgeLine(
            EdgeLine.OUTGOING, path("default/guide/s"), OWN + target, Edge.PROSE, Edge.RESOLVED)).toList());
        when(edges.into(SCOPE_ID, OWN + "default/guide", true)).thenReturn(List.of(new EdgeLine(EdgeLine.INCOMING,
            path("default/other/s"), OWN + "default/guide", Edge.PROSE, Edge.CROSS_SERVICE_UNCHECKED)));

        EdgePage page = service.refs(SCOPE, SCOPE_ID, new EdgeRequest("default", "guide", Optional.empty(),
            OWN + "default/guide", Optional.empty()));

        assertThat(page.edges()).extracting(line -> line.target().substring(OWN.length()) + " " + line.state() + " "
            + line.current().map(DocumentPath::text).orElse("-")).containsExactly(
                "default/live resolved -",
                "default/old moved default/live",
                "default/old-nowhere unresolved -",
                "default/old-trash trashed default/trash/kept",
                "default/old/intro moved default/live/intro",
                "default/trash trashed -",
                "default/trash/absent unresolved -",
                "default/trash/kept trashed -",
                "default/guide cross-service-unchecked -");
        verify(documents, times(1)).redirects(eq(SCOPE_ID), anyCollection());
        verify(documents, times(2)).occupancy(eq(SCOPE_ID), anyCollection());
    }

    @Test
    void a_read_resolves_a_former_address_and_answers_nothing_where_an_object_stands() {
        redirects.put("default/old", "default/new");
        redirects.put("default/guide", "default/elsewhere");

        assertThat(service.moved(SCOPE, SCOPE_ID, path("default/old")))
            .contains(new Moved(SCOPE, path("default/old"), path("default/new")));
        assertThat(service.moved(SCOPE, SCOPE_ID, path("default/old/intro")))
            .contains(new Moved(SCOPE, path("default/old/intro"), path("default/new/intro")));
        assertThat(service.moved(SCOPE, SCOPE_ID, path("default/guide"))).as("the object goes first").isEmpty();
        assertThat(service.moved(SCOPE, SCOPE_ID, path("default/absent"))).isEmpty();
    }

    @Test
    void edit_write_and_remove_on_a_former_address_are_refused_with_address_moved_and_change_nothing() {
        redirects.put("default/old", "default/new");

        moved(() -> service.edit(SCOPE, WRITER, "default", "old", Optional.of(TOKEN),
            new DocumentEdit(Optional.of("Changed"), Optional.empty(), Optional.empty()), Optional.empty()),
            "default/old", "default/new");
        moved(() -> service.write(SCOPE, WRITER, "default", "old", "intro", Optional.empty(),
            new SectionWrite(Optional.of("T"), Optional.of("B"), new BodyReferences(List.of(), Set.of())),
            Optional.empty()), "default/old/intro", "default/new/intro");
        moved(() -> service.remove(SCOPE, WRITER, "default", "old", "intro", Optional.of(TOKEN), Optional.empty()),
            "default/old/intro", "default/new/intro");

        verify(documents, never()).save(any());
        verify(sections, never()).insert(any());
        verify(sections, never()).delete(any());
    }

    @Test
    void a_free_section_address_a_redirect_holds_is_never_laid_down_and_an_absent_one_is_not_found() {
        redirects.put("default/guide/gone", "default/guide/kept");
        when(sections.lock(guide.id(), "gone")).thenReturn(Optional.empty());

        moved(() -> service.write(SCOPE, WRITER, "default", "guide", "gone", Optional.empty(),
            new SectionWrite(Optional.of("T"), Optional.of("B"), new BodyReferences(List.of(), Set.of())),
            Optional.empty()), "default/guide/gone", "default/guide/kept");
        verify(sections, never()).insert(any());
        assertThatThrownBy(() -> service.remove(SCOPE, WRITER, "default", "guide", "absent", Optional.of(TOKEN),
            Optional.empty())).isInstanceOfSatisfying(DocumentsException.class, refused ->
                assertThat(refused.reason()).isEqualTo(DocumentsException.Reason.NOT_FOUND));
    }

    @Test
    void a_create_on_a_slug_a_redirect_holds_is_refused_as_occupied_by_the_redirect() {
        redirects.put("default/old", "default/new");

        assertThatThrownBy(() -> service.create(SCOPE, WRITER, new DocumentDraft("default", "old", "T", "P", "en"),
            Optional.empty())).isInstanceOfSatisfying(DocumentsException.class, refused -> {
                assertThat(refused.reason()).isEqualTo(DocumentsException.Reason.ADDRESS_OCCUPIED);
                assertThat(refused.occupant()).isEmpty();
                assertThat(refused.occupyingRedirect()).contains(new Moved(SCOPE, path("default/old"),
                    path("default/new")));
            });
        verify(documents).lockAddress(SCOPE_ID, "default", "old");
        verify(documents, never()).insert(any());
    }

    @Test
    void a_section_of_a_document_in_the_trash_reports_the_state_of_its_document()
            throws ReflectiveOperationException {
        Section intro = new Section(UUID.randomUUID(), guide, "intro", 1, "Intro", "Body", new Stamp(WRITER, LAID));
        assertThat(SectionView.of(SCOPE, guide, intro, List.of(), LAID).fields(false))
            .containsEntry("existence", "live");

        Field existence = Document.class.getDeclaredField("existence");
        existence.setAccessible(true);
        existence.set(guide, Document.TRASHED);

        assertThat(SectionView.of(SCOPE, guide, intro, List.of(), LAID).fields(true))
            .containsEntry("existence", "trashed");
        assertThat(intro.existence()).as("the row of the section is not changed").isEqualTo("live");
    }

    private static void moved(Executable call, String former, String current) {
        assertThatThrownBy(call::execute).isInstanceOfSatisfying(DocumentsException.class, refused -> {
            assertThat(refused.reason()).isEqualTo(DocumentsException.Reason.ADDRESS_MOVED);
            assertThat(refused.redirect()).contains(new Moved(SCOPE, path(former), path(current)));
        });
    }

    private static DocumentPath path(String text) {
        return DocumentPath.within(text);
    }
}
