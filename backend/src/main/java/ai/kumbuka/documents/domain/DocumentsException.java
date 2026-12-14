/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import org.jspecify.annotations.Nullable;

import java.util.Optional;

/**
 * The domain refusal of the service (C8.1): one reason, and the document the
 * refusal concerns where it names one -- for an occupied address the document
 * that occupies it, so that the refusal can name the read of it under
 * {@code next} (C8.7, DEC-0043 R18), and for a stale conflict token the
 * document as the caller's own read answers it (DEC-0041). {@code surface.RefusalCode}
 * maps every reason to its code by one exhaustive switch (C8.5); the adapters
 * answer it at the edge (C8.2).
 */
public class DocumentsException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /** Why a call is refused. */
    public enum Reason {
        NOT_FOUND,
        SELECTOR_UNDECLARED,
        SCOPE_READ_ONLY,
        SCOPE_LOCKED,
        ADDRESS_OCCUPIED,
        IDEMPOTENCY_KEY_REUSED,
        CONFLICT_TOKEN_MISSING,
        CONFLICT_TOKEN_STALE
    }

    private final Reason reason;

    /** The document at an occupied address, or the one a stale token was presented for, as it stands; absent otherwise. */
    private final transient @Nullable DocumentView standing;

    public DocumentsException(Reason reason) {
        this(reason, null);
    }

    private DocumentsException(Reason reason, @Nullable DocumentView standing) {
        super(reason.name(), null, false, false);
        this.reason = reason;
        this.standing = standing;
    }

    /** The refusal of an occupied address, carrying the document that occupies it. */
    public static DocumentsException occupied(DocumentView occupant) {
        return new DocumentsException(Reason.ADDRESS_OCCUPIED, occupant);
    }

    /** The refusal of a stale conflict token, carrying the document as it stands. */
    public static DocumentsException stale(DocumentView current) {
        return new DocumentsException(Reason.CONFLICT_TOKEN_STALE, current);
    }

    public Reason reason() {
        return reason;
    }

    /** The document at the address, where the address was occupied. */
    public Optional<DocumentView> occupant() {
        return reason == Reason.ADDRESS_OCCUPIED ? Optional.ofNullable(standing) : Optional.empty();
    }

    /** The document as it stands, where the conflict token presented for it was stale. */
    public Optional<DocumentView> current() {
        return reason == Reason.CONFLICT_TOKEN_STALE ? Optional.ofNullable(standing) : Optional.empty();
    }
}
