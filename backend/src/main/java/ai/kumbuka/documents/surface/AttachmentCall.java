/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.surface;

/**
 * The upload into the attachment store and the delivery out of it (REA-0001
 * S11, D10), neither of them a verb: none stands in {@link Verb}, in the
 * declaration or in the tool list (C4.8, C5.7). The upload is a call of the
 * administration surface, under {@code /api/{scope}/admin/attachments}; the
 * delivery is the route {@code /attachments/{scope}/{kind}/{sha256}[/{file-name}]}
 * outside {@code /api}. Each has one name, as a refusal names it under
 * {@code attempted} and a log line names it. The query of the unreferenced
 * objects and the erasure, which a colon segment carries, are
 * {@link AdministrationCall}s.
 */
public enum AttachmentCall {

    /** Uploads an object into the attachment store of a scope. */
    UPLOAD("upload"),

    /** Delivers an object of the attachment store, through the proxy. */
    DELIVER("deliver");

    private final String spelled;

    AttachmentCall(String spelled) {
        this.spelled = spelled;
    }

    /** The name of the call, as a refusal names it under {@code attempted} and a log line names it. */
    public VerbName callName() {
        return VerbName.of(spelled);
    }
}
