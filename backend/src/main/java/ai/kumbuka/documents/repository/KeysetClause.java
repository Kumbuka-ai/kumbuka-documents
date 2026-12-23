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
import ai.kumbuka.documents.domain.QueryModel;
import ai.kumbuka.documents.domain.SortKey;
import jakarta.persistence.Query;
import jakarta.persistence.TypedQuery;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * The keyset clause of a page of a query, in the one class C9.3 names: after
 * the last object of the page before by the sort key and the keys that make
 * the order total, in the direction asked for, and one more than the page
 * holds, so that a further page is known to exist.
 *
 * <p>A page of documents orders by the sort key and then the slug. The slug
 * is unique in its scope and folder, so it ends every order and makes it total
 * (ADR-0049 C17, C20); a sort by {@code slug} is served by
 * {@code uq_document_address}, a sort by {@code created_at} by
 * {@code idx_document_folder_created_at}. A listing of every folder of a scope
 * (the folder {@code *}) orders by the sort key, then the folder, then the
 * slug, so that its order is total over the scope, and its keyset carries the
 * folder of the last document.
 *
 * <p>A page of sections (the target {@code section}) orders by the sort key
 * -- the slug of the section, or the time it was laid down --, then, with the
 * folder {@code *}, the folder of its document, then the slug of its document,
 * then the slug of the section where that is not the sort key already. A
 * section's slug is unique in its document, and a document's slug in its
 * folder, so the order is total over the folder and over the scope; the keyset
 * carries the slug of the last document beside the last section's own.
 *
 * <p>The catalogue of a scope ({@code digest}, REA-0001 S8) is cut by keyset
 * too, in a clause of its own here, {@link Catalogue}: it runs over the
 * folders of the scope in one fixed order and takes no sort, so a listing
 * gains no sort key by it.
 *
 * @param target      the kind of object the page lists
 * @param sort        the key the listing sorts by
 * @param after       the cursor of the page before; empty for the first page
 * @param descending  whether the listing runs from the last to the first
 * @param everyFolder whether the listing runs over every folder of the scope
 * @param fetch       how many rows the query fetches: the page size and one more
 */
public record KeysetClause(QueryModel.Target target, SortKey sort, Optional<PageCursor> after, boolean descending,
                           boolean everyFolder, int fetch) {

    private static final String ORDER_BY = " ORDER BY ";
    private static final String SLUG_ATTRIBUTE = ".slug";
    private static final String FOLDER_ATTRIBUTE = ".folder";
    private static final String CREATED_ATTRIBUTE = ".createdAt";
    private static final String AND = " AND ";
    private static final String AND_OPEN = AND + "(";
    private static final String AFTER_SLUG = "afterSlug";
    private static final String AFTER_FOLDER = "afterFolder";
    private static final String AFTER_CREATED = "afterCreated";
    private static final String AFTER_DOCUMENT = "afterDocument";

    /** One key of the order: the path it reads and the parameter of the cursor it is compared with. */
    private record Key(String path, String parameter) {
    }

    /**
     * The clause of a page of documents of {@code request}, over one folder or,
     * where {@code everyFolder}, over every folder of the scope.
     */
    public static KeysetClause of(PageRequest request, boolean everyFolder) {
        return new KeysetClause(QueryModel.Target.DOCUMENT, request.sort(), request.after(), request.descending(),
            everyFolder, request.size() + 1);
    }

    /**
     * The clause of a page of sections of {@code request}, over the documents
     * of one folder or, where {@code everyFolder}, of every folder of the scope.
     */
    public static KeysetClause ofSections(PageRequest request, boolean everyFolder) {
        return new KeysetClause(QueryModel.Target.SECTION, request.sort(), request.after(), request.descending(),
            everyFolder, request.size() + 1);
    }

    /**
     * The condition after the cursor, the document named {@code alias}, and
     * for a page of sections the section named as {@link FilterClause} names
     * it; empty for the first page.
     */
    public String where(String alias) {
        if (after.isEmpty()) {
            return "";
        }
        List<Key> keys = keys(alias);
        String beyond = descending ? " < " : " > ";
        String condition = beyond(keys, keys.size() - 1, beyond);
        for (int at = keys.size() - 2; at >= 0; at--) {
            Key key = keys.get(at);
            String next = at == keys.size() - 2 ? condition : "(" + condition + ")";
            condition = key.path() + beyond + ":" + key.parameter() + " OR (" + key.path() + " = :" + key.parameter()
                + AND + next + ")";
        }
        return keys.size() == 1 ? AND + condition : AND_OPEN + condition + ")";
    }

    /**
     * The order of the page, the document named {@code alias}, and for a page
     * of sections the section named as {@link FilterClause} names it.
     */
    public String order(String alias) {
        String direction = descending ? " DESC" : " ASC";
        return ORDER_BY + String.join(", ", keys(alias).stream().map(key -> key.path() + direction).toList());
    }

    /** Binds the parameters of {@link #where} to {@code query}. */
    public void bind(TypedQuery<?> query) {
        after.ifPresent(cursor -> keys(FilterClause.DOCUMENT).forEach(key -> {
            switch (key.parameter()) {
                case AFTER_SLUG -> query.setParameter(AFTER_SLUG, cursor.lastSlug());
                case AFTER_FOLDER -> query.setParameter(AFTER_FOLDER, cursor.lastFolder());
                case AFTER_CREATED -> query.setParameter(AFTER_CREATED, cursor.lastCreated());
                default -> query.setParameter(AFTER_DOCUMENT, cursor.lastDocument());
            }
        }));
    }

    /**
     * The keys of the order, the sort key first: of a page of documents, the
     * slug of the document last; of a page of sections, the folder of the
     * document with {@code *}, the slug of the document and the slug of the
     * section after the sort key.
     */
    private List<Key> keys(String alias) {
        List<Key> keys = new ArrayList<>();
        String owner = target == QueryModel.Target.SECTION ? FilterClause.SECTION : alias;
        keys.add(sort == SortKey.SLUG ? new Key(owner + SLUG_ATTRIBUTE, AFTER_SLUG)
            : new Key(owner + CREATED_ATTRIBUTE, AFTER_CREATED));
        if (everyFolder) {
            keys.add(new Key(alias + FOLDER_ATTRIBUTE, AFTER_FOLDER));
        }
        if (target == QueryModel.Target.SECTION) {
            keys.add(new Key(alias + SLUG_ATTRIBUTE, AFTER_DOCUMENT));
        }
        if (sort == SortKey.CREATED_AT) {
            keys.add(new Key(owner + SLUG_ATTRIBUTE, AFTER_SLUG));
        }
        return keys;
    }

    private static String beyond(List<Key> keys, int at, String beyond) {
        Key key = keys.get(at);
        return key.path() + beyond + ":" + key.parameter();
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
            return AND_OPEN + alias + FOLDER_ATTRIBUTE + " > :" + AFTER_FOLDER + " OR (" + alias + FOLDER_ATTRIBUTE
                + " = :" + AFTER_FOLDER + AND + alias + SLUG_ATTRIBUTE + " > :" + AFTER_SLUG + "))";
        }

        /** The order of the page, for the entity named {@code alias}. */
        public String order(String alias) {
            return ORDER_BY + alias + FOLDER_ATTRIBUTE + " ASC, " + alias + SLUG_ATTRIBUTE + " ASC";
        }

        /** Binds the parameters of {@link #where} to {@code query}. */
        public void bind(Query query) {
            after.ifPresent(cursor -> {
                query.setParameter(AFTER_FOLDER, cursor.lastFolder());
                query.setParameter(AFTER_SLUG, cursor.lastSlug());
            });
        }
    }
}
