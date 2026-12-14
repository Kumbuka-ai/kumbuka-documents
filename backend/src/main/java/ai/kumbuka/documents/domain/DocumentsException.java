/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

/**
 * The domain refusal of the service (C8.1): one reason. {@code surface.RefusalCode}
 * maps every reason to its code by one exhaustive switch (C8.5); the adapters
 * answer it at the edge (C8.2). The refusal of a stale conflict token carries
 * the object as the caller's own read would answer it (DEC-0041); it arrives
 * with the first object.
 */
public class DocumentsException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /** Why a call is refused. */
    public enum Reason {
        NOT_FOUND,
        SCOPE_READ_ONLY,
        SCOPE_LOCKED,
        CONFLICT_TOKEN_MISSING,
        CONFLICT_TOKEN_STALE,
        IDEMPOTENCY_KEY_REUSED
    }

    private final Reason reason;

    public DocumentsException(Reason reason) {
        super(reason.name(), null, false, false);
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }
}
