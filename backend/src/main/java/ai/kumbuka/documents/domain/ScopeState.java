/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

/**
 * Whether a scope takes a write at the moment it is read from the platform's
 * read contract, read as values by one statement and never from the scope a
 * persistence context holds from earlier in the transaction.
 */
public enum ScopeState {

    /** The bound subject sees the scope, and it is neither locked nor archived. */
    WRITABLE,

    /** The bound subject sees the scope, and it is locked or archived ({@code SCOPE_LOCKED}). */
    LOCKED,

    /** The bound subject sees no scope of that identity ({@code NOT_FOUND}). */
    ABSENT
}
