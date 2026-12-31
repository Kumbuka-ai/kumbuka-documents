/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import org.apache.olingo.server.api.uri.queryoption.expression.Expression;

import java.util.List;
import java.util.Optional;

/**
 * The filter of a query, as {@link QueryModel} read it: the expression the
 * parser delivered with the declared fields it was read against, or the
 * refusal it holds until the fields are resolved (C1.3), or -- a filter of
 * {@code query} that names a field under {@code values/} before the folder is
 * known ({@link QueryModel#parseQuery}) -- the text it waits to be read again
 * with, against the fields of the folder ({@link #against}); and the
 * fingerprint of its form a cursor binds (ADR-0049, C9.1). The text is kept
 * for that one reading and never shown: {@link #toString} and the
 * {@link Deferred} leave it out, so that no log line of the filter can carry a
 * value the caller sent (C13.1).
 *
 * @param expression  the expression the parser delivered; empty where it could not resolve it or waits for the
 *                    fields of the folder
 * @param refusal     why the filter is refused where its fields are resolved; empty where the parser resolved it or
 *                    the filter waits for the fields of the folder
 * @param fingerprint the SHA-256 of the form the parser delivered, in hex, whatever whitespace the text held; for a
 *                    filter that waited for the fields of the folder, the SHA-256 of a fixed prefix and
 *                    the text as sent, which it keeps once read again
 * @param fields      the declared fields of the folder the expression was read against; empty where it was read
 *                    against the system fields alone
 * @param deferred    the text a filter waits to be read again with; empty for every other filter
 */
public record Filter(Optional<Expression> expression, Optional<Refusal> refusal, String fingerprint,
                     List<QueryField> fields, Optional<Deferred> deferred) implements QueryModel.Reading {

    public Filter {
        fields = List.copyOf(fields);
    }

    /**
     * A refusal of the filter, decided by the parser and raised where the
     * fields are resolved.
     *
     * @param reason    the code
     * @param offenders the paths it names: {@code filter} or {@code filter.<field>}
     */
    public record Refusal(DocumentsException.Reason reason, List<String> offenders) {

        public Refusal {
            offenders = List.copyOf(offenders);
        }

        /** {@code ARGUMENT_INVALID} naming {@code offender}: {@code filter} or {@code filter.<field>}. */
        public static Refusal invalid(String offender) {
            return new Refusal(DocumentsException.Reason.ARGUMENT_INVALID, List.of(offender));
        }

        /** The refusal as the domain raises it. */
        public DocumentsException raised() {
            return DocumentsException.offenders(reason, offenders);
        }
    }

    /**
     * The text of a filter of {@code query} that names a field under
     * {@code values/}, kept to be read again against the fields of the folder,
     * and the target it is read for. Its {@link #toString} names the target
     * alone.
     */
    public static final class Deferred {

        private final String text;
        private final QueryModel.Target target;

        Deferred(String text, QueryModel.Target target) {
            this.text = text;
            this.target = target;
        }

        /** The target the filter is read for. */
        public QueryModel.Target target() {
            return target;
        }

        @Override
        public String toString() {
            return "Deferred[target=" + target + "]";
        }
    }

    /**
     * The filter as it reads against {@code fields}, the declared fields of
     * the folder listed ({@link QueryModel#parse(String, QueryModel.Target, List)}),
     * where it waits for them, with the fingerprint it had; else itself. Its
     * grammar is decided already, before the scope is looked at
     * ({@link QueryModel#parseQuery}); a text the parser does not take against
     * the fields alone -- a literal of the wrong type of a declared field
     * before the end of the text, or a field that is {@code many} compared as
     * a whole before it -- is refused with {@code ARGUMENT_INVALID} naming
     * {@code filter}, without the position: the refusal depends on the fields
     * and is raised where they are resolved, after the scope's visibility, as
     * every refusal of a field.
     */
    public Filter against(List<QueryField> fields) {
        if (deferred.isEmpty()) {
            return this;
        }
        return switch (QueryModel.parse(deferred.get().text, deferred.get().target, fields)) {
            case Filter read -> new Filter(read.expression, read.refusal, fingerprint, read.fields, Optional.empty());
            case QueryModel.Unreadable unreadable -> new Filter(Optional.empty(),
                Optional.of(Refusal.invalid(QueryModel.ARGUMENT)), fingerprint, List.of(), Optional.empty());
        };
    }

    /** The declared field named {@code name} this filter was read against, where there is one. */
    public Optional<QueryField> field(String name) {
        return fields.stream().filter(field -> field.name().equals(name)).findFirst();
    }

    @Override
    public String toString() {
        return "Filter[expression=" + expression.isPresent() + ", refusal=" + refusal + ", fingerprint="
            + fingerprint + ", fields=" + fields.stream().map(QueryField::name).toList() + ", deferred=" + deferred
            + "]";
    }

    static Filter of(Expression expression, String fingerprint, List<QueryField> fields) {
        return new Filter(Optional.of(expression), Optional.empty(), fingerprint, fields, Optional.empty());
    }

    static Filter unresolved(Refusal refusal, String fingerprint) {
        return new Filter(Optional.empty(), Optional.of(refusal), fingerprint, List.of(), Optional.empty());
    }

    static Filter deferred(String text, QueryModel.Target target, String fingerprint) {
        return new Filter(Optional.empty(), Optional.empty(), fingerprint, List.of(),
            Optional.of(new Deferred(text, target)));
    }
}
