/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.surface;

import jakarta.enterprise.context.ApplicationScoped;

import java.util.Locale;

/**
 * The message and the remedy of every code of the catalogue, rendered from the
 * bundles by one exhaustive switch each, so that a code added to the catalogue
 * does not compile without its texts (C8.5).
 */
@ApplicationScoped
public class RefusalTexts {

    private final RefusalMessages messages;
    private final RefusalRemedies remedies;

    public RefusalTexts(RefusalMessages messages, RefusalRemedies remedies) {
        this.messages = messages;
        this.remedies = remedies;
    }

    /** The key of a code's message and remedy in the bundles: its name in lower camel case. */
    public static String key(RefusalCode code) {
        StringBuilder key = new StringBuilder();
        for (String part : code.name().toLowerCase(Locale.ROOT).split("_")) {
            key.append(key.isEmpty() ? part : Character.toUpperCase(part.charAt(0)) + part.substring(1));
        }
        return key.toString();
    }

    /** What went wrong. */
    public String message(RefusalCode code) {
        return switch (code) {
            case PAYLOAD_MALFORMED -> messages.payloadMalformed();
            case ADDRESS_MALFORMED -> messages.addressMalformed();
            case ADDRESS_TRUNCATED -> messages.addressTruncated();
            case ARGUMENT_UNKNOWN -> messages.argumentUnknown();
            case ARGUMENT_MISSING -> messages.argumentMissing();
            case ARGUMENT_INVALID -> messages.argumentInvalid();
            case HEADER_INVALID -> messages.headerInvalid();
            case SELECTOR_UNDECLARED -> messages.selectorUndeclared();
            case VERB_NOT_CARRIED -> messages.verbNotCarried();
            case CONFLICT_TOKEN_MISSING -> messages.conflictTokenMissing();
            case CONFLICT_TOKEN_STALE -> messages.conflictTokenStale();
            case ADDRESS_OCCUPIED -> messages.addressOccupied();
            case IDEMPOTENCY_KEY_REUSED -> messages.idempotencyKeyReused();
            case SCOPE_READ_ONLY -> messages.scopeReadOnly();
            case SCOPE_LOCKED -> messages.scopeLocked();
            case PAGE_SIZE_REJECTED -> messages.pageSizeRejected();
            case CURSOR_FOREIGN -> messages.cursorForeign();
            case CURSOR_MALFORMED -> messages.cursorMalformed();
            case SORT_UNDECLARED -> messages.sortUndeclared();
            case NOT_FOUND -> messages.notFound();
            case UNEXPECTED_FAILURE -> messages.unexpectedFailure();
        };
    }

    /** What the caller does next. */
    public String remedy(RefusalCode code) {
        return switch (code) {
            case PAYLOAD_MALFORMED -> remedies.payloadMalformed();
            case ADDRESS_MALFORMED -> remedies.addressMalformed();
            case ADDRESS_TRUNCATED -> remedies.addressTruncated();
            case ARGUMENT_UNKNOWN -> remedies.argumentUnknown();
            case ARGUMENT_MISSING -> remedies.argumentMissing();
            case ARGUMENT_INVALID -> remedies.argumentInvalid();
            case HEADER_INVALID -> remedies.headerInvalid();
            case SELECTOR_UNDECLARED -> remedies.selectorUndeclared();
            case VERB_NOT_CARRIED -> remedies.verbNotCarried();
            case CONFLICT_TOKEN_MISSING -> remedies.conflictTokenMissing();
            case CONFLICT_TOKEN_STALE -> remedies.conflictTokenStale();
            case ADDRESS_OCCUPIED -> remedies.addressOccupied();
            case IDEMPOTENCY_KEY_REUSED -> remedies.idempotencyKeyReused();
            case SCOPE_READ_ONLY -> remedies.scopeReadOnly();
            case SCOPE_LOCKED -> remedies.scopeLocked();
            case PAGE_SIZE_REJECTED -> remedies.pageSizeRejected();
            case CURSOR_FOREIGN -> remedies.cursorForeign();
            case CURSOR_MALFORMED -> remedies.cursorMalformed();
            case SORT_UNDECLARED -> remedies.sortUndeclared();
            case NOT_FOUND -> remedies.notFound();
            case UNEXPECTED_FAILURE -> remedies.unexpectedFailure();
        };
    }
}
