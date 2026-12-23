/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import java.util.List;

/**
 * The folders of a scope. {@code default} exists in every scope as a constant
 * of the service, without a stored row (REA-0001 D8); a scope declares no
 * further folder in this step, so every other name is a selector the scope has
 * not declared (C8.7, {@code SELECTOR_UNDECLARED}). The reserved selectors
 * {@code trash} and {@code admin} can never be declared (REA-0001 S4), so they
 * are refused alike. Declared folders come additively, through the
 * administration of a scope's vocabulary.
 *
 * <p>The catalogue of a scope ({@code digest}, REA-0001 S8) names the folders
 * the scope has ({@link #of}), and with them the settings row a scope may
 * carry for each ({@link Folder}); a row of any other selector stays out of
 * it, since no scope can declare a folder of that name in this step.
 */
public final class Folders {

    /** The folder every scope has. */
    public static final String DEFAULT = "default";

    /**
     * Every folder of a scope, as a query names it in place of a folder
     * (ADR-0012 C14); no other call takes it, and no folder is named so.
     */
    public static final String EVERY = "*";

    private Folders() {
    }

    /** The folders every scope has, by selector: in this step, {@code default} alone. */
    public static List<String> of() {
        return List.of(DEFAULT);
    }

    /** Whether the scope has the folder {@code folder}: in this step, {@code default} alone. */
    public static boolean declared(String folder) {
        return DEFAULT.equals(folder);
    }

    /** The folder {@code folder}, or the refusal {@code SELECTOR_UNDECLARED}: a vocabulary rule, decided before the permission. */
    public static String requireDeclared(String folder) {
        if (!declared(folder)) {
            throw new DocumentsException(DocumentsException.Reason.SELECTOR_UNDECLARED);
        }
        return folder;
    }
}
