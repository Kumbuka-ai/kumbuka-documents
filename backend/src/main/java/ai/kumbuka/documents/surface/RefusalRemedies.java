/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.surface;

import io.quarkus.qute.i18n.Message;
import io.quarkus.qute.i18n.MessageBundle;

/** What the caller does next, per refusal code, phrased as the act to perform (C12.5) (C12.1, C12.2): the texts live in {@code messages/remedy.properties}. */
@MessageBundle("remedy")
public interface RefusalRemedies {

    @Message
    String payloadMalformed();

    @Message
    String addressMalformed();

    @Message
    String addressTruncated();

    @Message
    String argumentUnknown();

    @Message
    String argumentMissing();

    @Message
    String argumentInvalid();

    @Message
    String bodyOversize(Bound maximum);

    @Message
    String bodyMalformed();

    @Message
    String referenceMalformed();

    @Message
    String headerInvalid();

    @Message
    String selectorUndeclared();

    @Message
    String selectorWithdrawn();

    @Message
    String verbNotCarried();

    @Message
    String conflictTokenMissing();

    @Message
    String conflictTokenStale();

    @Message
    String addressOccupied();

    @Message
    String addressMoved();

    @Message
    String idempotencyKeyReused();

    @Message
    String transitionRefused();

    @Message
    String attachmentReferenced();

    @Message
    String exportRunning();

    @Message
    String declarationConflict();

    @Message
    String referenceUnresolved();

    @Message
    String relationCycle();

    @Message
    String scopeReadOnly();

    @Message
    String actorDelegated();

    @Message
    String scopeLocked();

    @Message
    String valueUndeclared();

    @Message
    String valueWithdrawn();

    @Message
    String predicateUnknown();

    @Message
    String pageSizeRejected();

    @Message
    String cursorForeign();

    @Message
    String cursorMalformed();

    @Message
    String sortUndeclared();

    @Message
    String notFound();

    @Message
    String unexpectedFailure();
}
