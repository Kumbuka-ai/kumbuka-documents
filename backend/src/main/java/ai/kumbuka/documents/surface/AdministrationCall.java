/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.surface;

/**
 * The calls of the administration surface (C1.6, REA-0001 D10): restore,
 * unprotect and empty. None is a verb: none stands in {@link Verb}, in the
 * declaration or in the tool list (C4.8, C5.7), and no answer names one under
 * {@code next}. Each has one name, the same on every REST call, since no
 * assistant reaches it.
 */
public enum AdministrationCall {

    /** Restores a document from the trash (REA-0001 S10). */
    RESTORE("restore"),

    /** Lifts the protection of a section (REA-0001 S10). */
    UNPROTECT("unprotect"),

    /** Deletes documents in the trash for good (REA-0001 S12). */
    EMPTY("empty");

    private final String spelled;

    AdministrationCall(String spelled) {
        this.spelled = spelled;
    }

    /** The colon segment that carries the call on its path, after the colon. */
    public String spelled() {
        return spelled;
    }

    /** The name of the call, as a refusal names it under {@code attempted} and a log line names it. */
    public VerbName callName() {
        return VerbName.of(spelled);
    }
}
