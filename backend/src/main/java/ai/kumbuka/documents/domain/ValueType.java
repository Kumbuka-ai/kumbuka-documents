/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

/**
 * The names of the types of a declared field the community edition carries
 * (DEC-0060 C1, {@link CommunityTypeCatalogue}), as the filter of
 * {@code query} reads them ({@link QueryModel}, {@code repository.FilterClause}).
 */
public final class ValueType {

    public static final String BOOLEAN = "boolean";
    public static final String NUMBER = "number";
    public static final String DATE = "date";
    public static final String DATETIME = "datetime";
    public static final String TIME = "time";
    public static final String DURATION = "duration";
    public static final String TEXT = "text";
    public static final String CHOICE = "choice";
    public static final String REF = "ref";
    public static final String SECRET_REF = "secret_ref";

    private ValueType() {
    }
}
