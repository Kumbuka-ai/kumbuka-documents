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
import java.util.UUID;

/**
 * A token a call may attach or detach in one scope, as the vocabulary of that
 * scope admitted it: the one rule of the vocabulary (ADR-0054 C3, C11 to C13,
 * C20 to C22), and the only form in which a token reaches the domain methods
 * that write an attachment. Its constructor is private and its one factory,
 * {@link #admitted}, package-private, so no code outside the domain can make
 * one from a text; a token that was never held against the vocabulary cannot
 * reach {@link DocumentService#tagAttach} or {@link DocumentService#tagDetach}.
 *
 * <p>The rule: a token the scope does not declare -- one only another scope
 * declares included -- is refused with {@code VALUE_UNDECLARED}; a token the
 * platform has withdrawn takes no attachment ({@code VALUE_WITHDRAWN}), even
 * where the object carries it already, and is detached like any other.
 */
public final class DeclaredTag {

    /** What a call does with a token, which decides whether a withdrawn one is admitted. */
    public enum Use {
        /** {@code tag_attach}: a withdrawn token is refused. */
        ATTACH,
        /** {@code tag_detach}: a withdrawn token is detached like any other. */
        DETACH
    }

    /**
     * The form of a token (ADR-0054 C18), as the platform's check on its
     * vocabulary holds it: a lower-case letter or a digit, then at most 62 of
     * lower-case letters, digits, colons and hyphens.
     */
    public static final String TOKEN_FORM = "^[a-z0-9][a-z0-9:-]{0,62}$";

    /** The most characters a token has. */
    public static final int TOKEN_MAXIMUM = 63;

    /** The argument a refusal of the vocabulary names. */
    static final String ARGUMENT = "tag";

    private final UUID scopeId;
    private final String token;
    private final Use use;

    private DeclaredTag(UUID scopeId, String token, Use use) {
        this.scopeId = scopeId;
        this.token = token;
        this.use = use;
    }

    /**
     * The token {@code token} for {@code use} in the scope {@code scopeId},
     * given the entry of the vocabulary the platform's read contract answered
     * for that scope and that token; refused where the rule does not admit it.
     */
    static DeclaredTag admitted(UUID scopeId, String token, Optional<Tag> entry, Use use) {
        Tag tag = entry.filter(found -> found.scopeId().equals(scopeId) && found.token().equals(token))
            .orElseThrow(() -> DocumentsException.offenders(DocumentsException.Reason.VALUE_UNDECLARED,
                List.of(ARGUMENT)));
        if (use == Use.ATTACH && tag.withdrawn()) {
            throw DocumentsException.offenders(DocumentsException.Reason.VALUE_WITHDRAWN, List.of(ARGUMENT));
        }
        return new DeclaredTag(scopeId, token, use);
    }

    /**
     * The token, for a call of {@code use} on an object of the scope
     * {@code scopeId}: a token admitted for another scope is undeclared there,
     * and one admitted for the other use is a fault of the caller of the
     * domain, never of the call.
     */
    String tokenFor(UUID scopeId, Use use) {
        if (this.use != use) {
            throw new IllegalArgumentException("a token admitted for " + this.use + " is used for " + use);
        }
        if (!this.scopeId.equals(scopeId)) {
            throw DocumentsException.offenders(DocumentsException.Reason.VALUE_UNDECLARED, List.of(ARGUMENT));
        }
        return token;
    }
}
