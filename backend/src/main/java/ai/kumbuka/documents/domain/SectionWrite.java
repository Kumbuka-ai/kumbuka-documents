/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import java.util.Optional;

/**
 * What a write call sends for a section, in its declared form: the arguments
 * have passed the form checks of the adapters, the body its bound in bytes and
 * the Markdown it is held against (C1.2, REA-0001 S6). A field the call leaves
 * out stays as it is; a write on a free address needs both (REA-0001 D7).
 * The addresses and attachment paths the body names were found and checked by
 * the same form checks (REA-0001 S7); a write that sends no body names none.
 * The values of the declared fields of the section ({@code values}, REA-0002
 * S3) have the form the adapters hold for an edit ({@link SentValues}); their
 * names and their form against a type are decided against the schema version
 * the document of the section carries, by the domain service.
 *
 * @param title      the title, where the call sends one
 * @param body       the body, where the call sends one
 * @param references what the body names; {@link BodyReferences#NONE} where the call sends no body
 * @param values     the values of the declared fields of the section the call writes; {@link SentValues#NONE}
 *                   where it sends none
 */
public record SectionWrite(Optional<String> title, Optional<String> body, BodyReferences references,
                           SentValues values) {

    /** A write of a title and a body that sends no value. */
    public SectionWrite(Optional<String> title, Optional<String> body, BodyReferences references) {
        this(title, body, references, SentValues.NONE);
    }

    /** The most characters a section title holds, as for a document (REA-0001 A4, provisional until measured). */
    public static final int TITLE_MAXIMUM = DocumentDraft.TITLE_MAXIMUM;

    /** The most bytes a body holds in UTF-8: the hard bound, refused above it (REA-0001 S6). */
    public static final int BODY_MAXIMUM = 65_536;

    /** The bytes a body should stay within in UTF-8: guidance, which refuses nothing (REA-0001 S6). */
    public static final int BODY_GUIDANCE = 32_768;

    /**
     * The fingerprint of the call, which a repeated idempotency key is held
     * against (C10.4): every part written as its length, a colon and the part,
     * a field or a token left out as {@code -} and one sent as {@code =} and its
     * text, so that two calls that differ never share a fingerprint, and a
     * write never shares one with another call. The values follow as a last
     * part, written only where the call sends a field, as an edit writes
     * them, so that a write without values keeps the fingerprint it had before
     * a section took values.
     */
    String fingerprint(String scope, String folder, String document, String section,
                       Optional<String> conflictToken) {
        StringBuilder text = new StringBuilder();
        for (String part : new String[] {"write", scope, folder, document, section, sent(conflictToken), sent(title),
                sent(body)}) {
            text.append(part.length()).append(':').append(part);
        }
        if (!values.isEmpty()) {
            String part = "values=" + values.fingerprint();
            text.append(part.length()).append(':').append(part);
        }
        return text.toString();
    }

    private static String sent(Optional<String> field) {
        return field.map(text -> "=" + text).orElse("-");
    }
}
