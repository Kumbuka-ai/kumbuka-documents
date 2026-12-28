/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

/**
 * The form of a platform address, as the type check reads it for a value of a
 * field of type {@code ref} (DEC-0060 C5, ADR-0014): the check of its form
 * alone, never its resolution. The grammar of an address is the verb
 * surface's; its implementation there is the one bean of this interface, so
 * that the type check holds a reference to the same grammar a section body is
 * held to without the domain naming the surface.
 */
public interface AddressForm {

    /** Whether {@code text} is a platform address in its form. */
    boolean accepts(String text);
}
