/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.surface;

import ai.kumbuka.documents.domain.DocumentView;

import java.util.List;

/**
 * The answer about one object (C6.1): its complete address, the object, and
 * the calls open from it, named on the caller's surface.
 *
 * @param address the complete address, accepted unchanged by {@code read} (C6.4)
 * @param view    the document as the caller reads it
 * @param next    the calls open to the caller
 */
public record Answer(String address, DocumentView view, List<Step> next) {
}
