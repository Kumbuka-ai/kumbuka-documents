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
 * The form of a platform address, as the type check reads it for a value of a
 * field of type {@code ref} (DEC-0060 C5, ADR-0014): the check of its form
 * alone, never its resolution, and the parts of an address in that form,
 * which the edges of a field are laid down by ({@link FieldReferences}). The
 * grammar of an address is the verb surface's; its implementation there is
 * the one bean of this interface, so that the type check and the edges hold a
 * reference to the same grammar a section body is held to without the domain
 * naming the surface.
 */
public interface AddressForm {

    /** Whether {@code text} is a platform address in its form. */
    default boolean accepts(String text) {
        return read(text).isPresent();
    }

    /**
     * The parts of {@code text} where it is a platform address in its form
     * ({@link #accepts}): the address as given, its scope segment, and, for an
     * address of this service, the path of the document or the section it
     * names; empty where it is not in the form.
     */
    Optional<ProseReference> read(String text);
}
