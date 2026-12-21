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
 * Where a document or a section stands within its scope: the folder, the slug
 * of the document, and the slug of the section where the path names one.
 *
 * @param folder  the folder
 * @param slug    the slug of the document
 * @param section the slug of the section, where the path names one
 */
public record DocumentPath(String folder, String slug, Optional<String> section) {

    /**
     * The path of an address of this service that the write checked and stored
     * as written, {@code <scheme>://<scope>/<folder>/<document>[/<section>]}:
     * the segments after the scope.
     *
     * @throws IllegalArgumentException where {@code address} has fewer than three or more than four segments
     */
    public static DocumentPath of(String address) {
        int start = address.indexOf("://");
        if (start < 0) {
            throw new IllegalArgumentException("no address");
        }
        String[] parts = address.substring(start + 3).split("/", -1);
        if (parts.length < 3 || parts.length > 4) {
            throw new IllegalArgumentException("no address of a document or a section");
        }
        return new DocumentPath(parts[1], parts[2], parts.length == 4 ? Optional.of(parts[3]) : Optional.empty());
    }

    /** The path as text, {@code <folder>/<document>[/<section>]}. */
    public String text() {
        return folder + "/" + slug + section.map(name -> "/" + name).orElse("");
    }
}
