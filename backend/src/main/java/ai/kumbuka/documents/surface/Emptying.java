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
 * The arguments of an emptying of the trash, closed by the form check of the
 * adapter (C1.2): the scope of the path, and the addresses of the documents
 * it deletes, 1 to 200, each a document of that scope, each once, in the order
 * of the call (REA-0001 S12).
 *
 * @param scope     the slug of the scope the call addresses
 * @param addresses the documents, in the order of the call
 */
public record Emptying(String scope, List<AddressParser.Address> addresses) {

    public Emptying {
        addresses = List.copyOf(addresses);
    }
}
