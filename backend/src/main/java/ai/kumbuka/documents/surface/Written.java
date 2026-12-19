/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.surface;

/**
 * The answer of a write, and whether it laid the section down: REST answers a
 * section laid down with 201 and its location, one written in place with 200.
 *
 * @param answer  the answer about the section
 * @param created whether the write laid it down on a free address
 */
public record Written(Answer answer, boolean created) {
}
