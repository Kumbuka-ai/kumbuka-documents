/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

/**
 * The folders of a scope. {@code default} exists in every scope as a constant
 * of the service, without a stored row (REA-0001 D8); a scope declares no
 * further folder in this step, so every other name is a selector the scope has
 * not declared (C8.7, {@code SELECTOR_UNDECLARED}). The reserved selectors
 * {@code trash} and {@code admin} can never be declared (REA-0001 S4), so they
 * are refused alike. Declared folders come additively, through the
 * administration of a scope's vocabulary.
 */
public final class Folders {

    /** The folder every scope has. */
    public static final String DEFAULT = "default";

    private Folders() {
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
