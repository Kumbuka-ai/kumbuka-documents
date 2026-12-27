/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.surface;

import java.util.Optional;

/**
 * The five calls of the administration surface on the folders of a scope
 * (REA-0002 S1, S2, S14), none of them a verb: none stands in {@link Verb}, in
 * the declaration or in the tool list (C4.8, C5.7), and no answer names one
 * under {@code next}. The creation of a folder is
 * {@code POST /api/{scope}/admin/folders}, its read
 * {@code GET /api/{scope}/admin/folders/{folder}}, its withdrawal
 * {@code POST /api/{scope}/admin/{folder}:withdraw}, its restore
 * {@code POST /api/{scope}/admin/{folder}:restore} and its declaration -- its
 * schema, its title, its purpose and its selector --
 * {@code POST /api/{scope}/admin/{folder}:declare}: the withdrawal, the
 * restore and the declaration stand on one segment with a colon, so that no
 * name of a folder hides another route of the surface. Each has one name, the
 * same on every REST call, as a refusal names it under {@code attempted} and a
 * log line names it, and one method.
 */
public enum FolderCall {

    /** Creates a folder of a scope. */
    CREATE("folder_create", "POST", Optional.empty()),

    /** Reads a folder of a scope. */
    READ("folder_read", "GET", Optional.empty()),

    /** Withdraws a folder of a scope. */
    WITHDRAW("folder_withdraw", "POST", Optional.of("withdraw")),

    /** Restores a withdrawn folder of a scope. */
    RESTORE("folder_restore", "POST", Optional.of("restore")),

    /** Declares the schema, the title, the purpose and the selector of a folder of a scope. */
    DECLARE("folder_declare", "POST", Optional.of("declare"));

    /** The segment of the administration surface the creation and the read stand under. */
    public static final String SEGMENT = "folders";

    private final String name;
    private final String method;
    private final Optional<String> spelled;

    FolderCall(String name, String method, Optional<String> spelled) {
        this.name = name;
        this.method = method;
        this.spelled = spelled;
    }

    /** The HTTP method of the call, as {@code Allow} names it among the methods of its path. */
    public String method() {
        return method;
    }

    /**
     * The colon segment that carries the call on the segment of its folder,
     * after the colon; empty for the creation and the read.
     */
    public Optional<String> spelled() {
        return spelled;
    }

    /** The name of the call, as a refusal names it under {@code attempted} and a log line names it. */
    public VerbName callName() {
        return VerbName.of(name);
    }

    /**
     * The path of the read of the folder {@code folder} of the scope
     * {@code scope}, both in their grammar:
     * {@code /api/<scope>/admin/folders/<folder>}.
     */
    public static String path(String scope, String folder) {
        return "/api/" + scope + "/admin/" + SEGMENT + "/" + folder;
    }
}
