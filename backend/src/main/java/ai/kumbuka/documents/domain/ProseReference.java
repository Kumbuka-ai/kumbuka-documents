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
 * An address a section body names, found and checked by the form check of the
 * write (REA-0001 S7): the address as written, after the punctuation that ends
 * a sentence is cut from it, the scope it names, and, for an address of this
 * service, the path of the document or section it names. An element of a
 * value of a field of type {@code ref} is read into the same form
 * ({@link AddressForm#read}), the address as sent.
 *
 * @param target the address as written
 * @param scope  the scope segment of the address
 * @param path   where the address names an object of this service: its path in the scope; empty for another service
 */
public record ProseReference(String target, String scope, Optional<DocumentPath> path) {

    /**
     * The path of the address where it names an object of this service in
     * {@code own}, the scope of the section that names it; empty where it names
     * another service or another scope, which no edge resolves (the sections
     * concept, section 5).
     */
    Optional<DocumentPath> within(String own) {
        return scope.equals(own) ? path : Optional.empty();
    }
}
