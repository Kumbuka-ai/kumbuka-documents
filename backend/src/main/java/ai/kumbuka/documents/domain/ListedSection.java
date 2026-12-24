/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * The row of one section a query of the target {@code section} reads
 * (REA-0001 S8), with the fields of its document the object of the section
 * shows, and without its body: the size of the body is counted by the store,
 * in bytes of UTF-8, as the outline counts it ({@link SectionLine}). The
 * availability and the existence are read as stored; the object of the
 * section shows them as a read computes them ({@link SectionHit}).
 *
 * @param id                the internal identity of the section, which its tags and its machine fields are read by
 * @param folder            the folder of its document
 * @param document          the slug of its document
 * @param documentTitle     the title of its document
 * @param documentPurpose   the purpose of its document
 * @param documentExistence the existence of its document, {@code live} or {@code trashed}
 * @param slug              its slug
 * @param title             its title
 * @param ordinal           its place in the outline of its document
 * @param size              the size of its body, in bytes of UTF-8
 * @param languageEffective the language it is written in
 * @param availability      its availability as stored
 * @param validFrom         the start of its validity window; empty where it has none
 * @param validUntil        the end of its validity window; empty where it has none
 * @param guarded           whether it is protected
 * @param existence         its existence as stored
 * @param version           its version
 * @param createdAt         when it was laid down
 * @param updatedAt         when it last changed
 * @param creator           who laid it down; empty where it was laid down before V7
 * @param contributor       who made the last change of this service that set {@code updatedAt}, which a
 *                          write of the image before V7 leaves standing ({@link Document}, {@link Section});
 *                          empty where no change since V7 set it
 * @param conflictToken     the moment its conflict token names
 */
public record ListedSection(UUID id, String folder, String document, String documentTitle, String documentPurpose,
                            String documentExistence, String slug, String title, long ordinal, long size,
                            String languageEffective, String availability, Optional<Instant> validFrom,
                            Optional<Instant> validUntil, boolean guarded, String existence, long version,
                            Instant createdAt, Instant updatedAt, Optional<String> creator,
                            Optional<String> contributor, Instant conflictToken) {
}
