/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

/**
 * What a create call lays down, in its declared form: the arguments have passed
 * the form checks of the adapters and the grammar of the address (C1.2). The
 * values of the declared fields have passed their form as a JSON object of at
 * most {@value SentValues#FIELDS_MAXIMUM} members; they are checked against the
 * schema version of the folder by the domain service ({@link FieldValues}).
 *
 * @param folder   the folder the document is laid down in
 * @param slug     its slug, frozen from now on
 * @param title    its title
 * @param purpose  its purpose
 * @param language its language
 * @param values   the values of the declared fields the call sends; none where it sends no {@code values}
 */
public record DocumentDraft(String folder, String slug, String title, String purpose, String language,
                            SentValues values) {

    /** What a create lays down without values. */
    public DocumentDraft(String folder, String slug, String title, String purpose, String language) {
        this(folder, slug, title, purpose, language, SentValues.NONE);
    }

    /** The most characters a title holds (REA-0001 A4, provisional until measured). */
    public static final int TITLE_MAXIMUM = 200;

    /** The most characters a purpose holds (the sections concept, provisional until measured). */
    public static final int PURPOSE_MAXIMUM = 1500;

    /**
     * The fingerprint of the call, which a repeated idempotency key is held
     * against (C10.4): every part written as its length, a colon and the part,
     * so that two calls whose parts differ never share a fingerprint, whatever
     * characters a title or a purpose carries. A separator alone would not
     * hold: a line break moved from the end of the title to the start of the
     * purpose would leave a joined text unchanged. The values are a last part,
     * written only where the call sends a field, so that a create without them
     * keeps the fingerprint it had before the values were an argument.
     */
    String fingerprint(String scope) {
        StringBuilder text = new StringBuilder();
        for (String part : new String[] {scope, folder, slug, title, purpose, language}) {
            text.append(part.length()).append(':').append(part);
        }
        if (!values.isEmpty()) {
            String part = "=" + values.fingerprint();
            text.append(part.length()).append(':').append(part);
        }
        return text.toString();
    }
}
