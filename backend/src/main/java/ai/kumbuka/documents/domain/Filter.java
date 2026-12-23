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
 * The filter of a query, as {@link QueryModel#parse} read it: the expression
 * the parser delivered, or the refusal it holds until the fields are resolved
 * (C1.3), and the fingerprint of its form a cursor binds (ADR-0049, C9.1). It
 * keeps no text the caller sent.
 *
 * @param expression  the expression the parser delivered; empty where it could not resolve it
 * @param refusal     why the filter is refused where its fields are resolved; empty where the parser resolved it
 * @param fingerprint the SHA-256 of the form the parser delivered, in hex, whatever whitespace the text held
 */
public record Filter(Optional<Expression> expression, Optional<Refusal> refusal, String fingerprint)
    implements QueryModel.Reading {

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

    static Filter of(Expression expression, String fingerprint) {
        return new Filter(Optional.of(expression), Optional.empty(), fingerprint);
    }

    static Filter unresolved(Refusal refusal, String fingerprint) {
        return new Filter(Optional.empty(), Optional.of(refusal), fingerprint);
    }
}
