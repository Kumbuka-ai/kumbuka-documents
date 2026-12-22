/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.surface;

import java.util.List;

/**
 * The answer of an emptying of the trash: the complete addresses of the
 * deleted documents, in the order of the call (REA-0001 S12). It names no next
 * call: nothing stands at the addresses any more.
 *
 * @param addresses the addresses of the deleted documents
 */
public record Emptied(List<String> addresses) {

    public Emptied {
        addresses = List.copyOf(addresses);
    }
}
