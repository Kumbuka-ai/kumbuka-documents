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
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The rules of the lifecycle on the content surface against mocked
 * repositories, with the clock standing still (REA-0001 S10, A3, A5): the
 * availability a read computes at the time of the clock, expired exactly at
 * {@code valid_until} and not a microsecond before, archived kept, the stored
 * value before {@code valid_from}; a curate, a protect and a trash move the
 * time and the token and not the version, and one that changes nothing moves
 * nothing and writes nothing; the state refusals, decided before the token;
 * a window that is not half open refused before anything is written. The
 * paths through the store are the integration tests'.
 */
class LifecycleServiceModuleTest {

    private static final Instant NOW = Instant.parse("2026-12-21T12:00:00.000001Z");
    private static final Instant LAID = Instant.parse("2026-12-21T06:00:00.000001Z");
    private static final UUID SCOPE_ID = UUID.fromString("00000000-0000-4000-8000-000000000010");
    private static final String SCOPE = "probe-documents";
    private static final String WRITER = "probe-writer";

    private final DocumentRepository documents = mock(DocumentRepository.class);
    private final SectionRepository sections = mock(SectionRepository.class);
    private final ScopeAccessRepository scopes = mock(ScopeAccessRepository.class);
    private final Scope scope = mock(Scope.class);
    private final Document document = new Document(UUID.randomUUID(), SCOPE_ID,
        new DocumentDraft("default", "guide", "The guide", "How to begin", "en"), new Stamp(WRITER, LAID));
    private final Section section = new Section(UUID.randomUUID(), document, "intro", 1, "Intro", "Body", new Stamp(WRITER, LAID));

    @BeforeEach
    void anOpenScopeADocumentAndASection() {
        when(scope.id()).thenReturn(SCOPE_ID);
        when(scopes.find(SCOPE)).thenReturn(Optional.of(scope));
        when(documents.lock(SCOPE_ID, "default", "guide")).thenReturn(Optional.of(document));
        when(documents.find(SCOPE_ID, "default", "guide")).thenReturn(Optional.of(document));
        when(sections.lock(document.id(), "intro")).thenReturn(Optional.of(section));
        when(sections.find(document.id(), "intro")).thenReturn(Optional.of(section));
    }

    @Test
    void a_read_computes_expired_at_valid_until_and_not_a_microsecond_before() {
        section.curate(curation(Optional.empty(), Optional.empty(), Optional.of(NOW)), new Stamp(WRITER, LAID));

        assertThat(at(NOW).readSection(SCOPE, SCOPE_ID, "default", "guide", "intro").availability())
            .isEqualTo(Availability.EXPIRED);
        assertThat(at(NOW.minus(1, ChronoUnit.MICROS)).readSection(SCOPE, SCOPE_ID, "default", "guide", "intro")
            .availability()).isEqualTo(Availability.ACTIVE);
        assertThat(new SectionLine(UUID.randomUUID(), "intro", "Intro", 1, 4, Availability.INACTIVE,
                Optional.of(NOW), 1)
            .fields(NOW, List.of()))
            .as("a row of the outline").containsEntry("availability", Availability.EXPIRED);
        assertThat(section.availability()).as("the read stores nothing").isEqualTo(Availability.ACTIVE);
        verify(sections, never()).save(any());
    }

    @Test
    void a_read_keeps_archived_and_reports_the_stored_value_before_valid_from() {
        section.curate(curation(Optional.of(Availability.INACTIVE), Optional.of(NOW.plusSeconds(60)),
            Optional.empty()), new Stamp(WRITER, LAID));
        assertThat(at(NOW).readSection(SCOPE, SCOPE_ID, "default", "guide", "intro").availability())
            .as("before valid_from").isEqualTo(Availability.INACTIVE);

        section.curate(new SectionCuration(Optional.of(Availability.ARCHIVED),
            Optional.of(new SectionCuration.Limit(Optional.empty())),
            Optional.of(new SectionCuration.Limit(Optional.of(NOW.minusSeconds(60))))), new Stamp(WRITER, LAID));
        assertThat(section.validFrom()).as("a limit sent without a time clears it").isEmpty();
        assertThat(at(NOW).readSection(SCOPE, SCOPE_ID, "default", "guide", "intro").availability())
            .as("archived past valid_until").isEqualTo(Availability.ARCHIVED);
    }

    @Test
    void a_curate_moves_the_time_and_the_token_and_not_the_version_and_one_without_change_moves_nothing() {
        SectionView curated = at(NOW).curate(SCOPE, WRITER, "default", "guide", "intro", Optional.of(token()),
            curation(Optional.of(Availability.ARCHIVED), Optional.empty(), Optional.of(NOW.plusSeconds(60))),
            Optional.empty());

        assertThat(curated.availability()).isEqualTo(Availability.ARCHIVED);
        assertThat(curated.validUntil()).contains(NOW.plusSeconds(60));
        assertThat(curated.version()).isEqualTo(1);
        assertThat(curated.conflictToken()).isEqualTo(NOW);
        assertThat(curated.updatedAt()).isEqualTo(NOW);
        assertThat(document.conflictToken()).as("the document is not touched").isEqualTo(LAID);
        verify(sections).save(section);

        SectionView again = at(NOW.plusSeconds(1)).curate(SCOPE, WRITER, "default", "guide", "intro",
            Optional.of(curated.token()), curation(Optional.of(Availability.ARCHIVED), Optional.empty(),
                Optional.of(NOW.plusSeconds(60))), Optional.empty());
        assertThat(again.conflictToken()).as("nothing moves").isEqualTo(NOW);
        verify(sections, times(1)).save(any());
    }

    @Test
    void a_curate_on_a_protected_section_or_in_the_trash_is_refused_before_the_token_and_writes_nothing() {
        section.protect(new Stamp(WRITER, LAID));
        refused(() -> at(NOW).curate(SCOPE, WRITER, "default", "guide", "intro", Optional.of("stale"),
            curation(Optional.of(Availability.INACTIVE), Optional.empty(), Optional.empty()), Optional.empty()),
            DocumentsException.Reason.TRANSITION_REFUSED);

        Section open = new Section(UUID.randomUUID(), document, "open", 2, "Open", "Body", new Stamp(WRITER, LAID));
        when(sections.lock(document.id(), "open")).thenReturn(Optional.of(open));
        document.trash(new Stamp(WRITER, LAID));
        refused(() -> at(NOW).curate(SCOPE, WRITER, "default", "guide", "open", Optional.of("stale"),
            curation(Optional.of(Availability.INACTIVE), Optional.empty(), Optional.empty()), Optional.empty()),
            DocumentsException.Reason.TRANSITION_REFUSED);
        verify(sections, never()).save(any());
        assertThat(open.availability()).isEqualTo(Availability.ACTIVE);
    }

    @Test
    void a_curate_on_an_archived_section_is_admitted() {
        section.curate(curation(Optional.of(Availability.ARCHIVED), Optional.empty(), Optional.empty()), new Stamp(WRITER, LAID));

        SectionView unarchived = at(NOW).curate(SCOPE, WRITER, "default", "guide", "intro", Optional.of(token()),
            curation(Optional.of(Availability.ACTIVE), Optional.empty(), Optional.empty()), Optional.empty());

        assertThat(unarchived.availability()).isEqualTo(Availability.ACTIVE);
    }

    @Test
    void a_window_that_is_not_half_open_after_the_curate_is_refused_and_nothing_is_written() {
        section.curate(curation(Optional.empty(), Optional.of(NOW), Optional.empty()), new Stamp(WRITER, LAID));

        assertThatThrownBy(() -> at(NOW).curate(SCOPE, WRITER, "default", "guide", "intro", Optional.of(token()),
            curation(Optional.empty(), Optional.empty(), Optional.of(NOW)), Optional.empty()))
            .isInstanceOfSatisfying(DocumentsException.class, refused -> {
                assertThat(refused.reason()).isEqualTo(DocumentsException.Reason.ARGUMENT_INVALID);
                assertThat(refused.offenders()).containsExactly("fields.valid_from", "fields.valid_until");
            });
        assertThat(section.validUntil()).isEmpty();
        verify(sections, never()).save(any());
    }

    @Test
    void a_protect_sets_the_protection_once_and_is_refused_in_the_trash() {
        SectionView guarded = at(NOW).protect(SCOPE, WRITER, "default", "guide", "intro", Optional.of(token()),
            Optional.empty());
        assertThat(guarded.guarded()).isTrue();
        assertThat(guarded.version()).isEqualTo(1);
        assertThat(guarded.conflictToken()).isEqualTo(NOW);

        SectionView again = at(NOW.plusSeconds(1)).protect(SCOPE, WRITER, "default", "guide", "intro",
            Optional.of(guarded.token()), Optional.empty());
        assertThat(again.conflictToken()).as("a second protect moves nothing").isEqualTo(NOW);
        verify(sections, times(1)).save(any());

        document.trash(new Stamp(WRITER, LAID));
        refused(() -> at(NOW).protect(SCOPE, WRITER, "default", "guide", "intro", Optional.of(guarded.token()),
            Optional.empty()), DocumentsException.Reason.TRANSITION_REFUSED);
    }

    @Test
    void a_trash_moves_the_document_into_the_trash_by_the_caller_and_a_second_is_refused_before_the_token() {
        DocumentView trashed = at(NOW).trash(SCOPE, WRITER, "default", "guide", Optional.of(LAID.toString()),
            Optional.empty());

        assertThat(trashed.existence()).isEqualTo(Document.TRASHED);
        assertThat(trashed.trashedBy()).contains(WRITER);
        assertThat(trashed.trashedAt()).contains(NOW);
        assertThat(trashed.version()).isEqualTo(1);
        assertThat(trashed.conflictToken()).isEqualTo(NOW);
        assertThat(trashed.fields()).containsEntry("trashed_by", WRITER).containsEntry("trashed_at", NOW);
        verify(documents).save(document);

        refused(() -> at(NOW).trash(SCOPE, WRITER, "default", "guide", Optional.of("stale"), Optional.empty()),
            DocumentsException.Reason.TRANSITION_REFUSED);
        verify(documents, times(1)).save(any());
    }

    @Test
    void a_live_document_carries_no_member_of_the_trash() {
        assertThat(DocumentView.of(SCOPE, document, List.of()).fields()).doesNotContainKeys("trashed_by", "trashed_at");
    }

    /** The service with the clock standing at {@code now}. */
    private DocumentService at(Instant now) {
        return new DocumentService(documents, sections, mock(EdgeRepository.class), mock(IdempotencyRepository.class),
            scopes, mock(TagAttachmentRepository.class),
            mock(MachineFieldRepository.class), mock(FolderRepository.class),
            mock(SchemaRepository.class), CommunityFieldValues.of(), mock(TenantContext.class),
            Clock.fixed(now, ZoneOffset.UTC));
    }

    /** The token of the section as it stands. */
    private String token() {
        return section.conflictToken().truncatedTo(ChronoUnit.MICROS).toString();
    }

    private static SectionCuration curation(Optional<String> availability, Optional<Instant> from,
                                            Optional<Instant> until) {
        return new SectionCuration(availability, from.map(at -> new SectionCuration.Limit(Optional.of(at))),
            until.map(at -> new SectionCuration.Limit(Optional.of(at))));
    }

    private static void refused(ThrowingCallable call, DocumentsException.Reason reason) {
        assertThatThrownBy(call).isInstanceOfSatisfying(DocumentsException.class,
            refused -> assertThat(refused.reason()).isEqualTo(reason));
    }
}
