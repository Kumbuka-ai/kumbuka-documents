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
import jakarta.persistence.Query;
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
 * <p>The catalogue of a scope ({@code digest}, REA-0001 S8) is cut by keyset
 * too, in a clause of its own here, {@link Catalogue}: it runs over the
 * folders of the scope in one fixed order and takes no sort, so a listing
 * gains no sort key by it.
 *
 * @param sort       the key the listing sorts by
 * @param after      the cursor of the page before; empty for the first page
 * @param descending whether the listing runs from the last to the first
 * @param fetch      how many rows the query fetches: the page size and one more
 */
public record KeysetClause(SortKey sort, Optional<PageCursor> after, boolean descending, int fetch) {

    private static final String ORDER_BY = " ORDER BY ";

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
            case SLUG -> ORDER_BY + alias + ".slug" + direction;
            case CREATED_AT -> ORDER_BY + alias + ".createdAt" + direction + ", " + alias + ".slug" + direction;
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

    /**
     * The keyset clause of a page of the catalogue of a scope: after the folder
     * and the slug of the last document handed out, both ascending, the order
     * of {@code uq_document_address} (tenant, scope, folder, slug), which
     * serves it and makes it total within the scope; and one more than the page
     * holds. The same condition after the last document of a page counts the
     * documents that follow it.
     *
     * @param after the folder and the slug after which the rows begin; empty for the first page
     * @param fetch how many rows the query fetches: the page size and one more
     */
    public record Catalogue(Optional<DigestCursor> after, int fetch) {

        /** The clause of {@code request}. */
        public static Catalogue of(DigestRequest request) {
            return new Catalogue(request.after(), request.size() + 1);
        }

        /**
         * The clause of the rows after {@code last}, every row where it is
         * empty, which a count reads; it fetches no page.
         */
        public static Catalogue following(Optional<DigestCursor> last) {
            return new Catalogue(last, 0);
        }

        /** The condition after the cursor, for the entity named {@code alias}; empty for the first page. */
        public String where(String alias) {
            if (after.isEmpty()) {
                return "";
            }
            return " AND (" + alias + ".folder > :afterFolder OR (" + alias + ".folder = :afterFolder AND " + alias
                + ".slug > :afterSlug))";
        }

        /** The order of the page, for the entity named {@code alias}. */
        public String order(String alias) {
            return ORDER_BY + alias + ".folder ASC, " + alias + ".slug ASC";
        }

        /** Binds the parameters of {@link #where} to {@code query}. */
        public void bind(Query query) {
            after.ifPresent(cursor -> {
                query.setParameter("afterFolder", cursor.lastFolder());
                query.setParameter("afterSlug", cursor.lastSlug());
            });
        }
    }
}
