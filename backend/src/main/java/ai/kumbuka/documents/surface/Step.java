/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.surface;

/**
 * A call named under {@code next} (C6.1).
 *
 * @param call the call, as the caller's surface names it (C6.2)
 * @param does what it does
 */
public record Step(VerbName call, String does) {
}
