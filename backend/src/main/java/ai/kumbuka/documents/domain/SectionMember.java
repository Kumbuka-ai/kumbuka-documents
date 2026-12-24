/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

/**
 * The members of a section a query shows, in the fixed order of its complete
 * object: the members a read with {@code include=meta} shows, in its order,
 * but {@code derived}, with {@code tokens_estimated}, the estimate of its
 * size by the rule of the outline ({@link OutlineTotals#estimate}), right
 * after {@code size}; then {@value SummaryState#MEMBER}, the state of its
 * machine-maintained summary; then {@code document}, the title and the
 * purpose of its document. Where the call sends no {@code select}, a section
 * carries its title, its version, its size, its estimate, its availability,
 * its document and the state of its machine-maintained summary (the concept
 * of the documents, section 7; provisional until measured).
 */
public enum SectionMember implements QueryMember {
    SLUG("slug", false),
    TITLE("title", true),
    ORDINAL("ordinal", false),
    SIZE("size", true),
    /** The estimate of the tokens of its body, computed from the size the page statement counts. */
    TOKENS_ESTIMATED("tokens_estimated", true),
    LANGUAGE_EFFECTIVE("language_effective", false),
    /** Its editorial state, as the outline shows it. */
    AVAILABILITY("availability", true),
    VALID_FROM("valid_from", false),
    VALID_UNTIL("valid_until", false),
    PROTECTED("protected", false),
    EXISTENCE("existence", false),
    VERSION("version", true),
    CREATED_AT("created_at", false),
    UPDATED_AT("updated_at", false),
    /** Who laid it down, where it carries one. */
    CREATOR("creator", false),
    /** Who made the last change of this service that set {@code updated_at}, where set ({@link Section}). */
    CONTRIBUTOR("contributor", false),
    /** The tokens attached to the section itself, read for the page only where the selection names them. */
    TAGS("tags", false),
    /** The state of the machine-maintained summary, read for the page only where the selection names it. */
    DERIVED_SUMMARY_STATE(SummaryState.MEMBER, true),
    /** The title and the purpose of its document, read by the page statement. */
    DOCUMENT(QueryModel.DOCUMENT_NAVIGATION, true);

    private final String member;
    private final boolean standard;

    SectionMember(String member, boolean standard) {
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
