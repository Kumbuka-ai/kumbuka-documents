/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.surface;

import java.util.Locale;
import java.util.UUID;

/**
 * The two calls of the administration surface on the export of a scope
 * (REA-0001 S13, D10), neither of them a verb: none stands in {@link Verb}, in
 * the declaration or in the tool list (C4.8, C5.7). The start is
 * {@code POST /api/{scope}/admin/exports}, the read of a job
 * {@code GET /api/{scope}/admin/exports/{job}}. Each has one name, the same
 * on every REST call, as a refusal names it under {@code attempted} and a log
 * line names it, and one method, the one its path carries. The read is the
 * one call of the administration surface an answer names under
 * {@code next}: the refusal {@code EXPORT_RUNNING} of a start names the read
 * of the job that waits or runs.
 */
public enum ExportCall {

    /** Starts the export of a scope. */
    START("export", "POST"),

    /** Reads the state of an export job of a scope. */
    READ("export_read", "GET");

    /** The segment of the administration surface the calls stand under. */
    public static final String SEGMENT = "exports";

    private final String spelled;
    private final String method;

    ExportCall(String spelled, String method) {
        this.spelled = spelled;
        this.method = method;
    }

    /** The one HTTP method its path carries, as {@code Allow} names it. */
    public String method() {
        return method;
    }

    /** The name of the call, as a refusal names it under {@code attempted} and a log line names it. */
    public VerbName callName() {
        return VerbName.of(spelled);
    }

    /** The path of the read of the job {@code job} of the scope {@code scope}: {@code /api/<scope>/admin/exports/<job>}. */
    public static String path(String scope, UUID job) {
        return "/api/" + scope + "/admin/" + SEGMENT + "/" + job.toString().toLowerCase(Locale.ROOT);
    }
}
