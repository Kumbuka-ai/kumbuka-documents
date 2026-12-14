/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.repository;

import ai.kumbuka.documents.domain.PageCursor;
import ai.kumbuka.documents.domain.PageRequest;
import ai.kumbuka.documents.domain.SortKey;
import jakarta.persistence.TypedQuery;

import java.util.Optional;

/**
 * The keyset clause of a page of documents, in the one class C9.3 names: after
 * the last document of the page before by the sort key and the slug, in the
 * direction asked for, and one more than the page holds, so that a further
 * page is known to exist. The slug is unique in its scope and folder, so it
 * ends every order and makes it total (ADR-0049 C17, C20); a sort by
 * {@code slug} is served by {@code uq_document_address}, a sort by
 * {@code created_at} by {@code idx_document_folder_created_at}.
 *
 * @param sort       the key the listing sorts by
 * @param after      the cursor of the page before; empty for the first page
 * @param descending whether the listing runs from the last to the first
 * @param fetch      how many rows the query fetches: the page size and one more
 */
public record KeysetClause(SortKey sort, Optional<PageCursor> after, boolean descending, int fetch) {

    /** The clause of {@code request}. */
    public static KeysetClause of(PageRequest request) {
        return new KeysetClause(request.sort(), request.after(), request.descending(), request.size() + 1);
    }

    /** The condition after the cursor, for the entity named {@code alias}; empty for the first page. */
    public String where(String alias) {
        if (after.isEmpty()) {
            return "";
        }
        String beyond = descending ? "<" : ">";
        return switch (sort) {
            case SLUG -> " AND " + alias + ".slug " + beyond + " :afterSlug";
            case CREATED_AT -> " AND (" + alias + ".createdAt " + beyond + " :afterCreated OR (" + alias
                + ".createdAt = :afterCreated AND " + alias + ".slug " + beyond + " :afterSlug))";
        };
    }

    /** The order of the page, for the entity named {@code alias}. */
    public String order(String alias) {
        String direction = descending ? " DESC" : " ASC";
        return switch (sort) {
            case SLUG -> " ORDER BY " + alias + ".slug" + direction;
            case CREATED_AT -> " ORDER BY " + alias + ".createdAt" + direction + ", " + alias + ".slug" + direction;
        };
    }

    /** Binds the parameters of {@link #where} to {@code query}. */
    public void bind(TypedQuery<?> query) {
        after.ifPresent(cursor -> {
            query.setParameter("afterSlug", cursor.lastSlug());
            if (sort == SortKey.CREATED_AT) {
                query.setParameter("afterCreated", cursor.lastCreated());
            }
        });
    }
}
