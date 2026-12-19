/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

/**
 * A section as a write leaves it, and whether the write laid it down on a free
 * address or wrote it in place (REA-0001 D7, S6).
 *
 * @param section the section as it stands after the write
 * @param created whether the write laid it down
 */
public record SectionWritten(SectionView section, boolean created) {
}
