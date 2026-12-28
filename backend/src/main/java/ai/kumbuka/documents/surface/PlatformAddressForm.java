/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.surface;

import ai.kumbuka.documents.domain.AddressForm;
import jakarta.enterprise.context.ApplicationScoped;

/**
 * The form of a platform address, for the value of a field of type
 * {@code ref} (DEC-0060 C5, ADR-0014): the grammar a reference in a section
 * body is held to, applied to the whole value. A known scheme
 * ({@link AddressProduction#KNOWN_SCHEMES}) in lower case and {@code ://};
 * after it, for this service, a complete document or section address
 * ({@link AddressParser#parse}), for another known service
 * {@code <scope>/<selector>/<id>[/<id>...]} ({@link AddressProduction#accepts});
 * at most {@value #MAXIMUM} characters after the scheme, the bound of a run
 * of a reference in a body. Its form alone: nothing is resolved, and no edge
 * arises.
 */
@ApplicationScoped
public class PlatformAddressForm implements AddressForm {

    /** The most characters after {@code <scheme>://}, as for a reference in a section body. */
    public static final int MAXIMUM = 1024;

    private static final String SEPARATOR = "://";

    @Override
    public boolean accepts(String text) {
        for (String scheme : AddressProduction.KNOWN_SCHEMES) {
            if (text.startsWith(scheme + SEPARATOR)) {
                String rest = text.substring(scheme.length() + SEPARATOR.length());
                if (rest.length() > MAXIMUM) {
                    return false;
                }
                return SurfaceDeclaration.SERVICE.equals(scheme) ? AddressParser.parse(text).isPresent()
                    : AddressProduction.accepts(rest);
            }
        }
        return false;
    }
}
