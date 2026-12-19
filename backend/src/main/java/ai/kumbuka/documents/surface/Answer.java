/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.surface;

import java.util.List;
import java.util.Map;

/**
 * The answer about one object, a document or a section (C6.1): its complete
 * address, its fields, its conflict token, and the calls open from it, named
 * on the caller's surface.
 *
 * @param address the complete address, accepted unchanged by {@code read} (C6.4)
 * @param fields  the object as the caller reads it, the members without a value absent (C7.2)
 * @param token   its conflict token (C10.1)
 * @param next    the calls open to the caller
 */
public record Answer(String address, Map<String, Object> fields, String token, List<Step> next) {
}
