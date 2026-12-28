/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

/**
 * The members of a document a query shows, in the fixed order of its complete
 * object: the members a read with {@code include=meta} shows, in its order,
 * but {@code derived}, whose text a read alone carries, and
 * {@code schema_version} and {@code values}, which no object of a query
 * carries ({@link DocumentView}); then
 * {@value SummaryState#MEMBER}, the state of its machine-maintained summary;
 * then {@code totals}, the sums over its sections by the rule of the outline
 * ({@link OutlineTotals}). Where the call sends no {@code select}, a document
 * carries its title, its purpose, its version, its authored summary, the
 * state of its machine-maintained summary and its totals (the concept of the
 * documents, section 7; provisional until measured).
 */
public enum DocumentMember implements QueryMember {
    TITLE("title", true),
    PURPOSE("purpose", true),
    LANGUAGE("language", false),
    /** The summary an edit writes, where the document carries one; never a derived one. */
    SUMMARY("summary", true),
    EXISTENCE("existence", false),
    TRASHED_BY("trashed_by", false),
    TRASHED_AT("trashed_at", false),
    VERSION("version", true),
    CREATED_AT("created_at", false),
    UPDATED_AT("updated_at", false),
    /** Who laid it down, where it carries one. */
    CREATOR("creator", false),
    /** Who made the last change of this service that set {@code updated_at}, where set ({@link Document}). */
    CONTRIBUTOR("contributor", false),
    /** The tokens attached to the document itself, read for the page only where the selection names them. */
    TAGS("tags", false),
    /** The state of the machine-maintained summary, read for the page only where the selection names it. */
    DERIVED_SUMMARY_STATE(SummaryState.MEMBER, true),
    /** The sums over its sections, read for the page only where the selection names them. */
    TOTALS("totals", true);

    private final String member;
    private final boolean standard;

    DocumentMember(String member, boolean standard) {
        this.member = member;
        this.standard = standard;
    }

    @Override
    public String member() {
        return member;
    }

    @Override
    public boolean standard() {
        return standard;
    }
}
