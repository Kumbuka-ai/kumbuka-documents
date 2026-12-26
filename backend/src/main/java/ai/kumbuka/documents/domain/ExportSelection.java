/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

/**
 * The filter of the start of an export (REA-0001 S13): the text as the start
 * was sent it, which the job stores unchanged, and the filter the parser of
 * query read from it for the target {@code document}, whose fields are
 * resolved before the job is laid down.
 *
 * @param text   the filter as sent
 * @param filter the filter as {@link QueryModel#parse(String)} read it
 */
public record ExportSelection(String text, Filter filter) {
}
