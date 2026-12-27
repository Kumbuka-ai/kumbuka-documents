/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.adapter.payload;

import ai.kumbuka.documents.domain.ExportJobView;
import ai.kumbuka.documents.domain.Page;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;
import java.util.Optional;

/**
 * A page of the export jobs of a scope (REA-0001 S13): exactly
 * {@code {objects, next_cursor}} (C9.2), each job in the form the start and the
 * read of a job answer it ({@link ExportPayload}). It carries no number of
 * jobs, documents or parts, and no total.
 *
 * @param objects    the jobs of the page, the newest first
 * @param nextCursor the cursor of the next page; absent on the last page
 */
public record ExportPagePayload(@JsonProperty("objects") List<ExportPayload> objects,
                                @JsonProperty("next_cursor") Optional<String> nextCursor) {

    /** The payload of the page {@code page} of the scope named {@code scope}. */
    public static ExportPagePayload of(String scope, Page<ExportJobView> page) {
        return new ExportPagePayload(page.objects().stream().map(job -> ExportPayload.of(scope, job)).toList(),
            page.nextCursor());
    }
}
