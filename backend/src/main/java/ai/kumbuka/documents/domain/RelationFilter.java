/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import ai.kumbuka.documents.repository.FilterClause;

import java.util.List;
import java.util.Optional;

/**
 * The filter of one relation of {@code expand}, its option {@code filter}
 * (the concept of the documents, section 6, "The query surface": {@code expand}
 * with {@code filter} and {@code select} per relation; REA-0001 S8): which
 * edges of the relation a call is shown, by the object at their other end. A
 * relation joins objects of both kinds, so the expression is read against
 * both types ({@link QueryModel#parse(String, QueryModel.Target)} with the
 * target {@code document} and with the target {@code section}), each read
 * under every bound of the argument {@code filter}. It holds where it resolves
 * against at least one of them; against a type it does not resolve, it lets
 * no object of that kind through. It keeps no text the caller sent.
 *
 * @param documents the filter as read against the type of a document; empty where it does not resolve against it,
 *                  so that no document passes
 * @param sections  the filter as read against the type of a section; empty where it does not resolve against it,
 *                  so that no section passes
 */
public record RelationFilter(Optional<Filter> documents, Optional<Filter> sections) {

    /** The option of an entry of {@code expand}, and the segment its refusal paths begin with. */
    public static final String OPTION = "filter";

    /**
     * What {@link #resolve} decided: the filter, or the refusal of the
     * expression, its offenders the paths the argument {@code filter} would
     * name -- {@code filter}, {@code filter.<field>} or
     * {@code filter.document.<field>} --, without the entry before them.
     *
     * @param filter  the filter, where the expression resolves against a type and touches no field naming a person
     * @param refusal the refusal otherwise
     */
    public record Resolution(Optional<RelationFilter> filter, Optional<Filter.Refusal> refusal) {
    }

    /**
     * The filter {@code text} spells for a relation. Against each type the
     * expression is read as the argument {@code filter} of that target reads
     * it: a text the parser does not take or that exceeds a bound is refused
     * with {@code ARGUMENT_INVALID} naming {@code filter}; a field the model
     * of the type does not know is {@code PREDICATE_UNKNOWN}, an operator, a
     * function or a literal the service does not carry {@code ARGUMENT_INVALID}
     * ({@link FilterClause#verdict}). Where it resolves against neither type,
     * the refusal is the one with {@code ARGUMENT_INVALID} where either is so,
     * the one against the type of a document where both are, else the
     * {@code PREDICATE_UNKNOWN} against the type of a document. Where it
     * resolves and touches a field that names a person in any branch, against
     * either type ({@link FilterClause#touchesActor}), it is refused with
     * {@code ARGUMENT_INVALID} naming {@code filter}: the edges it would count
     * under {@code remaining} would be a figure per person (the concept of the
     * documents, section 6).
     */
    public static Resolution resolve(String text) {
        Side document = side(text, QueryModel.Target.DOCUMENT);
        Side section = side(text, QueryModel.Target.SECTION);
        if (document.filter().isEmpty() && section.filter().isEmpty()) {
            return refused(chosen(document.refusal().orElseThrow(), section.refusal().orElseThrow()));
        }
        if (document.actor() || section.actor()) {
            return refused(Filter.Refusal.invalid(OPTION));
        }
        return new Resolution(Optional.of(new RelationFilter(document.filter(), section.filter())), Optional.empty());
    }

    /**
     * The refusal of an expression that resolves against neither type, of
     * {@code against} the refusal against the type of a document and of
     * {@code other} that against the type of a section: the one with
     * {@code ARGUMENT_INVALID} where either is so, {@code against} where both
     * are so or neither is, whatever paths each names.
     */
    static Filter.Refusal chosen(Filter.Refusal against, Filter.Refusal other) {
        boolean invalid = against.reason() == DocumentsException.Reason.ARGUMENT_INVALID;
        return invalid || other.reason() != DocumentsException.Reason.ARGUMENT_INVALID ? against : other;
    }

    private static Resolution refused(Filter.Refusal refusal) {
        return new Resolution(Optional.empty(), Optional.of(refusal));
    }

    /**
     * The expression read against the type of {@code target}: the filter and
     * whether it touches a field naming a person, or why it does not resolve.
     */
    private static Side side(String text, QueryModel.Target target) {
        QueryModel.Reading reading = QueryModel.parse(text, target);
        if (!(reading instanceof Filter filter)) {
            return new Side(Optional.empty(), false, Optional.of(Filter.Refusal.invalid(OPTION)));
        }
        if (filter.refusal().isPresent()) {
            return new Side(Optional.empty(), false, filter.refusal());
        }
        FilterClause clause = FilterClause.verdict(filter, target);
        if (clause.refusal().isPresent()) {
            return new Side(Optional.empty(), false, clause.refusal());
        }
        return new Side(Optional.of(filter), clause.touchesActor(), Optional.empty());
    }

    /**
     * The expression against one type.
     *
     * @param filter  the filter, where it resolves
     * @param actor   whether it touches a field naming a person
     * @param refusal why it does not resolve
     */
    private record Side(Optional<Filter> filter, boolean actor, Optional<Filter.Refusal> refusal) {
    }

    /** The offenders of {@code refusal} under the entry {@code entry}: {@code expand.<entry>.<offender>}. */
    static List<String> under(String entry, Filter.Refusal refusal) {
        return refusal.offenders().stream().map(offender -> Expand.ARGUMENT + "." + entry + "." + offender).toList();
    }
}
