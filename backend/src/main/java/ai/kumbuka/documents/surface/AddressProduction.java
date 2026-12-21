/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.surface;

import java.util.List;
import java.util.regex.Pattern;

/**
 * The one production of an address of every scheme (ADR-0009),
 * {@code <scheme>://<scope>/<selector>/<id>[/<id>...]}, for the schemes of
 * other services that a section body may name. The scope is a domain label as
 * in an address of this service ({@link AddressParser#isScope}); the selector
 * is a lower-case letter, then lower-case letters, digits, hyphens and
 * underscores, at most 63 characters; every id segment is one or more of
 * {@code A-Z a-z 0-9 . _ ~ -}. The production ends at the true end of the
 * text (ADR-0009 C4): a slash at the end leaves an empty id segment and is
 * refused. Nothing is folded (ADR-0010).
 *
 * <p>An address of this service is read by {@link AddressParser}, whose
 * grammar is the stricter one of the same production.
 */
public final class AddressProduction {

    /** The scheme of the memory service. */
    public static final String MEMORY = "memory";

    /** The scheme of the worklist service. */
    public static final String WORKLIST = "worklist";

    /** The scheme of the dispatch service. */
    public static final String DISPATCH = "dispatch";

    /**
     * The known schemes, closed (ADR-0009): this service and the three services
     * that hold content today and whose addresses stand in the stock. A section
     * body is read for addresses of these schemes and of no other; a scheme
     * outside the list, and a scheme in upper case, is no address at all and
     * yields neither an edge nor a refusal (ADR-0009 C7, ADR-0010). A further
     * scheme is added here, never inferred from a text.
     */
    public static final List<String> KNOWN_SCHEMES = List.of(SurfaceDeclaration.SERVICE, MEMORY, WORKLIST, DISPATCH);

    private static final Pattern SELECTOR = Pattern.compile("[a-z][a-z0-9_-]*+");
    private static final Pattern ID = Pattern.compile("[A-Za-z0-9._~-]++");
    private static final int SELECTOR_MAXIMUM = 63;

    private AddressProduction() {
    }

    /**
     * Whether {@code rest}, the text after {@code <scheme>://}, is in the
     * production: a scope, a selector and at least one id segment, each in its
     * grammar.
     */
    public static boolean accepts(String rest) {
        String[] parts = rest.split("/", -1);
        if (parts.length < 3 || !AddressParser.isScope(parts[0]) || parts[1].length() > SELECTOR_MAXIMUM
                || !SELECTOR.matcher(parts[1]).matches()) {
            return false;
        }
        for (int i = 2; i < parts.length; i++) {
            if (!ID.matcher(parts[i]).matches()) {
                return false;
            }
        }
        return true;
    }
}
