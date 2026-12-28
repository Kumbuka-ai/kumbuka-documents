/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import java.util.List;
import java.util.Optional;

/**
 * One refusal of the type check (DEC-0060 C5): the code it maps to on the
 * shared table and the path it concerns, {@code values.<field>}, or
 * {@code values.<field>.<position>} for one element of a list. It carries no
 * value, so neither the answer nor a log line that names it can carry one.
 * The path of a field the schema version does not declare holds a name the
 * caller sent, so the refusal of the call names it nowhere ({@link #of}).
 *
 * @param reason the code: {@code ARGUMENT_UNKNOWN}, {@code ARGUMENT_MISSING}, {@code ARGUMENT_INVALID} or
 *               {@code VALUE_UNDECLARED}
 * @param path   the path of the field or of the element
 */
public record ValueRefusal(DocumentsException.Reason reason, String path) {

    /**
     * The order in which the codes decide a call that several refusals meet:
     * an undeclared field, then a missing one, then a value of the wrong form,
     * then a value outside the choices, as the form checks of a call decide an
     * unknown argument before a missing one and a missing one before an
     * invalid one.
     */
    public static final List<DocumentsException.Reason> ORDER = List.of(DocumentsException.Reason.ARGUMENT_UNKNOWN,
        DocumentsException.Reason.ARGUMENT_MISSING, DocumentsException.Reason.ARGUMENT_INVALID,
        DocumentsException.Reason.VALUE_UNDECLARED);

    /**
     * The refusal of a whole call that {@code found} meet: the first code of
     * {@link #ORDER} among them, naming under {@code offenders} every path
     * refused with it, in the order found; for {@code ARGUMENT_UNKNOWN}
     * instead {@code accepts}, the paths the schema version declares, as the
     * shared table carries an unknown argument (C8.7), and no offender, since
     * the path of an undeclared field holds the name that arrived (DEC-0043
     * R19); empty where none was found.
     */
    public static Optional<DocumentsException> of(List<ValueRefusal> found, List<String> accepts) {
        for (DocumentsException.Reason reason : ORDER) {
            List<String> paths = found.stream().filter(refusal -> refusal.reason() == reason)
                .map(ValueRefusal::path).distinct().toList();
            if (!paths.isEmpty()) {
                return Optional.of(reason == DocumentsException.Reason.ARGUMENT_UNKNOWN
                    ? DocumentsException.unknown(accepts) : DocumentsException.offenders(reason, paths));
            }
        }
        return Optional.empty();
    }
}
