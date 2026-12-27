/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import ai.kumbuka.documents.repository.FolderRepository;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * The folders of a scope, read from the store. {@code default} exists in every
 * scope as a constant of the service, without a stored row (REA-0001 D8); every
 * other folder of a scope is the row of a selector it declared through
 * {@code folder_create} on the administration surface (REA-0002 S1), withdrawn
 * or not, and a row is never deleted. A row of the selector {@code default},
 * which can carry its settings, makes it no second folder. Every other name is
 * a selector the scope has not declared (C8.7, {@code SELECTOR_UNDECLARED}):
 * a folder is never laid down by its first use (ADR-0012). The reserved
 * selectors {@code trash} and {@code admin} can never be declared (REA-0001
 * S4, {@link #reserved}); the check of the table refuses a row of either.
 *
 * <p>Whether a folder is declared, and whether it takes a new document, is a
 * rule of the vocabulary of the scope ({@link #require}): the verb surface
 * decides it before the permission of the call, as it decides the vocabulary
 * of the tags.
 */
public final class Folders {

    /** The folder every scope has. */
    public static final String DEFAULT = "default";

    /**
     * Every folder of a scope, as a query names it in place of a folder
     * (ADR-0012 C14); no other call takes it, and no folder is named so.
     */
    public static final String EVERY = "*";

    /** The selectors no scope declares (REA-0001 S4). */
    private static final List<String> RESERVED = List.of("admin", "trash");

    /** What a call does with a folder, which decides whether a withdrawn one admits it. */
    public enum Use {

        /** Lays a new document down in it: a withdrawn folder refuses it ({@code SELECTOR_WITHDRAWN}). */
        CREATE,

        /** Lists its documents: a withdrawn folder admits it, since its documents stay readable. */
        LIST
    }

    private final FolderRepository rows;

    Folders(FolderRepository rows) {
        this.rows = rows;
    }

    /** Whether {@code selector} is one of the selectors no scope declares. */
    public static boolean reserved(String selector) {
        return RESERVED.contains(selector);
    }

    /**
     * Every folder of the scope {@code scopeId}, by selector ascending:
     * {@code default}, with the title and the purpose of its row where the
     * scope carries one, and every folder of a row of another selector,
     * withdrawn or not. One statement.
     */
    List<FolderView> of(UUID scopeId) {
        List<Folder> stored = rows.of(scopeId);
        List<FolderView> folders = new ArrayList<>();
        folders.add(FolderView.catalogued(stored.stream().filter(row -> DEFAULT.equals(row.selector())).findFirst()));
        stored.stream().filter(row -> !DEFAULT.equals(row.selector())).map(FolderView::of).forEach(folders::add);
        folders.sort(Comparator.comparing(FolderView::folder));
        return List.copyOf(folders);
    }

    /**
     * The folder {@code selector} of the scope {@code scopeId}, as the
     * administration surface shows it: {@code default} as the constant, open
     * and without a row; another selector by its row; empty where the scope
     * has not declared it.
     */
    Optional<FolderView> find(UUID scopeId, String selector) {
        if (DEFAULT.equals(selector)) {
            return Optional.of(FolderView.ofDefault());
        }
        return rows.find(scopeId, selector).map(FolderView::of);
    }

    /**
     * The folder {@code selector}, admitted for {@code use} by the rule of
     * the vocabulary: {@code SELECTOR_UNDECLARED} where the scope has not
     * declared it, {@code SELECTOR_WITHDRAWN} where a create names a
     * withdrawn one. {@code default} is admitted without a statement.
     */
    String require(UUID scopeId, String selector, Use use) {
        if (DEFAULT.equals(selector)) {
            return selector;
        }
        Folder row = rows.find(scopeId, selector)
            .orElseThrow(() -> new DocumentsException(DocumentsException.Reason.SELECTOR_UNDECLARED));
        if (use == Use.CREATE && row.withdrawn()) {
            throw new DocumentsException(DocumentsException.Reason.SELECTOR_WITHDRAWN);
        }
        return selector;
    }
}
