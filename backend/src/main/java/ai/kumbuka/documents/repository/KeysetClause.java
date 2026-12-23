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
 * {@code created_at} by {@code idx_document_folder_created_at}. A listing of
 * every folder of a scope (the folder {@code *}) orders by the sort key, then
 * the folder, then the slug, so that its order is total over the scope, and
 * its keyset carries the folder of the last document.
 *
 * <p>The catalogue of a scope ({@code digest}, REA-0001 S8) is cut by keyset
 * too, in a clause of its own here, {@link Catalogue}: it runs over the
 * folders of the scope in one fixed order and takes no sort, so a listing
 * gains no sort key by it.
 *
 * @param sort        the key the listing sorts by
 * @param after       the cursor of the page before; empty for the first page
 * @param descending  whether the listing runs from the last to the first
 * @param everyFolder whether the listing runs over every folder of the scope
 * @param fetch       how many rows the query fetches: the page size and one more
 */
public record KeysetClause(SortKey sort, Optional<PageCursor> after, boolean descending, boolean everyFolder,
                           int fetch) {

    private static final String ORDER_BY = " ORDER BY ";
    private static final String SLUG_ATTRIBUTE = ".slug";
    private static final String FOLDER_ATTRIBUTE = ".folder";
    private static final String AND_OPEN = " AND (";

    /** The clause of {@code request}, over one folder or, where {@code everyFolder}, over every folder of the scope. */
    public static KeysetClause of(PageRequest request, boolean everyFolder) {
        return new KeysetClause(request.sort(), request.after(), request.descending(), everyFolder,
            request.size() + 1);
    }

    /** The condition after the cursor, for the entity named {@code alias}; empty for the first page. */
    public String where(String alias) {
        if (after.isEmpty()) {
            return "";
        }
        String beyond = descending ? " < " : " > ";
        String slug = alias + SLUG_ATTRIBUTE + beyond + ":afterSlug";
        String folder = alias + FOLDER_ATTRIBUTE + beyond + ":afterFolder";
        String tail = everyFolder
            ? "(" + folder + " OR (" + alias + FOLDER_ATTRIBUTE + " = :afterFolder AND " + slug + "))" : slug;
        return switch (sort) {
            case SLUG -> everyFolder
                ? AND_OPEN + slug + " OR (" + alias + SLUG_ATTRIBUTE + " = :afterSlug AND " + folder + "))"
                : " AND " + slug;
            case CREATED_AT -> AND_OPEN + alias + ".createdAt" + beyond + ":afterCreated OR (" + alias
                + ".createdAt = :afterCreated AND " + tail + "))";
        };
    }

    /** The order of the page, for the entity named {@code alias}. */
    public String order(String alias) {
        String direction = descending ? " DESC" : " ASC";
        String folder = everyFolder ? ", " + alias + FOLDER_ATTRIBUTE + direction : "";
        return switch (sort) {
            case SLUG -> ORDER_BY + alias + SLUG_ATTRIBUTE + direction + folder;
            case CREATED_AT -> ORDER_BY + alias + ".createdAt" + direction + folder + ", " + alias + SLUG_ATTRIBUTE
                + direction;
        };
    }

    /** Binds the parameters of {@link #where} to {@code query}. */
    public void bind(TypedQuery<?> query) {
        after.ifPresent(cursor -> {
            query.setParameter("afterSlug", cursor.lastSlug());
            if (everyFolder) {
                query.setParameter("afterFolder", cursor.lastFolder());
            }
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
            return AND_OPEN + alias + FOLDER_ATTRIBUTE + " > :afterFolder OR (" + alias + FOLDER_ATTRIBUTE
                + " = :afterFolder AND " + alias + SLUG_ATTRIBUTE + " > :afterSlug))";
        }

        /** The order of the page, for the entity named {@code alias}. */
        public String order(String alias) {
            return ORDER_BY + alias + FOLDER_ATTRIBUTE + " ASC, " + alias + SLUG_ATTRIBUTE + " ASC";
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
