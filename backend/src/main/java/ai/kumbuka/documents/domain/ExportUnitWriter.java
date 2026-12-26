/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import java.io.IOException;
import java.util.Map;

/**
 * Where a unit of an export is written while it is read (REA-0001 S13): the
 * head of the document first, then its sections one by one, page by page, then
 * the end. {@link ExportRun#unit} reads a unit in one transaction and hands its
 * pieces here as it reads them, so that no more than one page of sections is
 * held at a time. Every method that writes answers whether the unit may go on,
 * the end whether the unit, its closing bytes written, stayed within its
 * bound; {@link #proceed} is asked before every page of sections, and before
 * every section of a page whose tags are read section by section. A writer
 * that answers {@code false} has stopped the unit -- its bound was passed, at
 * the latest with its closing bytes, or the deadline of the run -- and is
 * asked nothing more.
 */
public interface ExportUnitWriter {

    /**
     * Writes the head of the unit: {@code head} is {@code {address,
     * conflict_token, fields}} of the document; whether the unit may go on.
     *
     * @param address the complete address of the document
     * @param entry   the name of the entry of the unit, {@code <folder>/<slug>.json}
     * @param head    the head of the unit
     */
    boolean begin(String address, String entry, Map<String, Object> head) throws IOException;

    /**
     * Whether the unit may go on with its next page of sections, or with its
     * next section where the tags of a page are read section by section.
     */
    boolean proceed();

    /** Writes the next section of the unit, {@code {address, conflict_token, fields}}; whether the unit may go on. */
    boolean section(Map<String, Object> section) throws IOException;

    /**
     * Ends the unit, every section written, with its closing bytes; whether
     * the whole unit stayed within its bound.
     */
    boolean end() throws IOException;
}
