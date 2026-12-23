/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.repository;

import ai.kumbuka.documents.domain.DigestCursor;
import ai.kumbuka.documents.domain.DigestRequest;
import ai.kumbuka.documents.domain.PageCursor;
import ai.kumbuka.documents.domain.PageRequest;
import ai.kumbuka.documents.domain.SortKey;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The keyset clause of a page (C9.3, ADR-0049 C11, C17): one more row than the
 * page, no condition on the first page, and after the cursor by the sort key
 * with the slug as the last key, in the direction asked for; for a page of
 * sections after the sort key, the folder with {@code *}, the slug of the
 * document and the slug of the section; and the clause of
 * the catalogue of a scope, after the folder and the slug of the last
 * document, both ascending, its count without a page.
 */
class KeysetClauseTest {

    private static final PageCursor AFTER = new PageCursor(UUID.fromString("00000000-0000-4000-8000-000000000001"),
        "probe-documents", "default", "document", SortKey.SLUG, false, PageCursor.UNFILTERED,
        Instant.parse("2026-12-14T06:00:00Z"), "default", "guide");

    @Test
    void the_first_page_has_no_condition_and_fetches_one_more_than_it_holds() {
        KeysetClause clause = KeysetClause.of(new PageRequest(50, SortKey.SLUG, false, Optional.empty()), false);

        assertThat(clause.where("d")).isEmpty();
        assertThat(clause.fetch()).isEqualTo(51);
        assertThat(clause.order("d")).isEqualTo(" ORDER BY d.slug ASC");
    }

    @Test
    void by_slug_the_page_goes_on_after_the_slug_of_the_cursor() {
        assertThat(KeysetClause.of(new PageRequest(3, SortKey.SLUG, false, Optional.of(AFTER)), false).where("d"))
            .isEqualTo(" AND d.slug > :afterSlug");
        KeysetClause descending = KeysetClause.of(new PageRequest(3, SortKey.SLUG, true, Optional.of(AFTER)),
            false);
        assertThat(descending.where("d")).isEqualTo(" AND d.slug < :afterSlug");
        assertThat(descending.order("d")).isEqualTo(" ORDER BY d.slug DESC");
    }

    @Test
    void by_creation_time_the_slug_breaks_every_tie() {
        KeysetClause ascending = KeysetClause.of(new PageRequest(3, SortKey.CREATED_AT, false, Optional.of(AFTER)),
            false);
        assertThat(ascending.where("d")).isEqualTo(" AND (d.createdAt > :afterCreated OR (d.createdAt = :afterCreated"
            + " AND d.slug > :afterSlug))");
        assertThat(ascending.order("d")).isEqualTo(" ORDER BY d.createdAt ASC, d.slug ASC");
        KeysetClause descending = KeysetClause.of(new PageRequest(3, SortKey.CREATED_AT, true, Optional.of(AFTER)),
            false);
        assertThat(descending.where("d")).isEqualTo(" AND (d.createdAt < :afterCreated OR (d.createdAt = :afterCreated"
            + " AND d.slug < :afterSlug))");
        assertThat(descending.order("d")).isEqualTo(" ORDER BY d.createdAt DESC, d.slug DESC");
    }

    @Test
    void over_every_folder_the_folder_follows_the_sort_key_and_comes_before_the_slug() {
        KeysetClause bySlug = KeysetClause.of(new PageRequest(3, SortKey.SLUG, false, Optional.of(AFTER)), true);
        assertThat(bySlug.where("d")).isEqualTo(" AND (d.slug > :afterSlug OR (d.slug = :afterSlug"
            + " AND d.folder > :afterFolder))");
        assertThat(bySlug.order("d")).isEqualTo(" ORDER BY d.slug ASC, d.folder ASC");
        KeysetClause byTime = KeysetClause.of(new PageRequest(3, SortKey.CREATED_AT, true, Optional.of(AFTER)),
            true);
        assertThat(byTime.where("d")).isEqualTo(" AND (d.createdAt < :afterCreated OR (d.createdAt = :afterCreated"
            + " AND (d.folder < :afterFolder OR (d.folder = :afterFolder AND d.slug < :afterSlug))))");
        assertThat(byTime.order("d")).isEqualTo(" ORDER BY d.createdAt DESC, d.folder DESC, d.slug DESC");
        assertThat(KeysetClause.of(new PageRequest(3, SortKey.SLUG, false, Optional.empty()), true).where("d"))
            .as("the first page").isEmpty();
    }

    @Test
    void a_page_of_sections_orders_by_the_sort_key_then_the_folder_then_the_document_then_the_section() {
        PageCursor after = new PageCursor(UUID.fromString("00000000-0000-4000-8000-000000000001"),
            "probe-documents", "*", "section", SortKey.SLUG, false, PageCursor.UNFILTERED,
            Instant.parse("2026-12-14T06:00:00Z"), "default", "handbuch", "intro");
        KeysetClause first = KeysetClause.ofSections(new PageRequest(3, SortKey.SLUG, false, Optional.empty()), false);
        assertThat(first.where("d")).isEmpty();
        assertThat(first.fetch()).isEqualTo(4);
        assertThat(first.order("d")).isEqualTo(" ORDER BY s.slug ASC, d.slug ASC");

        KeysetClause bySlug = KeysetClause.ofSections(new PageRequest(3, SortKey.SLUG, false, Optional.of(after)),
            false);
        assertThat(bySlug.where("d")).isEqualTo(" AND (s.slug > :afterSlug OR (s.slug = :afterSlug"
            + " AND d.slug > :afterDocument))");
        KeysetClause everyBySlug = KeysetClause.ofSections(new PageRequest(3, SortKey.SLUG, true,
            Optional.of(after)), true);
        assertThat(everyBySlug.where("d")).isEqualTo(" AND (s.slug < :afterSlug OR (s.slug = :afterSlug"
            + " AND (d.folder < :afterFolder OR (d.folder = :afterFolder AND d.slug < :afterDocument))))");
        assertThat(everyBySlug.order("d")).isEqualTo(" ORDER BY s.slug DESC, d.folder DESC, d.slug DESC");

        KeysetClause byTime = KeysetClause.ofSections(new PageRequest(3, SortKey.CREATED_AT, false,
            Optional.of(after)), true);
        assertThat(byTime.where("d")).isEqualTo(" AND (s.createdAt > :afterCreated OR (s.createdAt = :afterCreated"
            + " AND (d.folder > :afterFolder OR (d.folder = :afterFolder AND (d.slug > :afterDocument"
            + " OR (d.slug = :afterDocument AND s.slug > :afterSlug))))))");
        assertThat(byTime.order("d")).isEqualTo(" ORDER BY s.createdAt ASC, d.folder ASC, d.slug ASC, s.slug ASC");
        assertThat(KeysetClause.ofSections(new PageRequest(3, SortKey.CREATED_AT, false, Optional.empty()), false)
            .order("d")).isEqualTo(" ORDER BY s.createdAt ASC, d.slug ASC, s.slug ASC");
    }

    @Test
    void the_catalogue_goes_on_after_the_folder_and_the_slug_of_its_cursor_by_both_ascending() {
        KeysetClause.Catalogue first = KeysetClause.Catalogue.of(new DigestRequest(50, Optional.empty()));
        assertThat(first.where("d")).isEmpty();
        assertThat(first.fetch()).isEqualTo(51);
        assertThat(first.order("d")).isEqualTo(" ORDER BY d.folder ASC, d.slug ASC");

        DigestCursor after = new DigestCursor(UUID.fromString("00000000-0000-4000-8000-000000000001"),
            "probe-documents", "default", "guide");
        KeysetClause.Catalogue next = KeysetClause.Catalogue.of(new DigestRequest(3, Optional.of(after)));
        assertThat(next.where("d")).isEqualTo(" AND (d.folder > :afterFolder OR (d.folder = :afterFolder"
            + " AND d.slug > :afterSlug))");
        assertThat(next.fetch()).isEqualTo(4);
        assertThat(KeysetClause.Catalogue.following(Optional.of(after)).where("d")).as("the count after a page")
            .isEqualTo(next.where("d"));
        assertThat(KeysetClause.Catalogue.following(Optional.empty()).where("d")).isEmpty();
    }
}
