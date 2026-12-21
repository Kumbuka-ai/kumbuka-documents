/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Optional;

/**
 * The domain refusal of the service (C8.1): one reason, and the object the
 * refusal concerns where it names one -- for an occupied address the document
 * that occupies it, so that the refusal can name the read of it under
 * {@code next} (C8.7, DEC-0043 R18), and for a stale conflict token the
 * document or the section as the caller's own read answers it (DEC-0041), or
 * nothing where the section the token was read from no longer stands. A
 * refusal of an argument that is decided against what stands -- the fields a
 * new section needs, an order that is no permutation of the sections -- names
 * the arguments under {@code offenders}. {@code surface.RefusalCode}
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
        CONFLICT_TOKEN_STALE,
        TRANSITION_REFUSED,
        ARGUMENT_MISSING,
        ARGUMENT_INVALID,
        CURSOR_FOREIGN
    }

    private final Reason reason;

    /** The document at an occupied address, or the one a stale token was presented for, as it stands; absent otherwise. */
    private final transient @Nullable DocumentView standing;

    /** The section a stale token was presented for, as it stands; absent otherwise. */
    private final transient @Nullable SectionView section;

    /** The arguments the refusal concerns; empty where it names none. */
    private final transient List<String> offenders;

    public DocumentsException(Reason reason) {
        this(reason, null, null, List.of());
    }

    private DocumentsException(Reason reason, @Nullable DocumentView standing, @Nullable SectionView section,
                               List<String> offenders) {
        super(reason.name(), null, false, false);
        this.reason = reason;
        this.standing = standing;
        this.section = section;
        this.offenders = List.copyOf(offenders);
    }

    /** The refusal of an occupied address, carrying the document that occupies it. */
    public static DocumentsException occupied(DocumentView occupant) {
        return new DocumentsException(Reason.ADDRESS_OCCUPIED, occupant, null, List.of());
    }

    /** The refusal of a stale conflict token, carrying the document as it stands. */
    public static DocumentsException stale(DocumentView current) {
        return new DocumentsException(Reason.CONFLICT_TOKEN_STALE, current, null, List.of());
    }

    /** The refusal of a stale conflict token, carrying the section as it stands. */
    public static DocumentsException stale(SectionView current) {
        return new DocumentsException(Reason.CONFLICT_TOKEN_STALE, null, current, List.of());
    }

    /** The refusal of a conflict token presented for a section that no longer stands: nothing to carry. */
    public static DocumentsException staleWithoutObject() {
        return new DocumentsException(Reason.CONFLICT_TOKEN_STALE, null, null, List.of());
    }

    /** The refusal of an argument decided against what stands, naming the arguments it concerns. */
    public static DocumentsException offenders(Reason reason, List<String> offenders) {
        return new DocumentsException(reason, null, null, offenders);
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

    /** The section as it stands, where the conflict token presented for it was stale. */
    public Optional<SectionView> currentSection() {
        return reason == Reason.CONFLICT_TOKEN_STALE ? Optional.ofNullable(section) : Optional.empty();
    }

    /** The arguments the refusal concerns; empty where it names none. */
    public List<String> offenders() {
        return offenders;
    }
}
