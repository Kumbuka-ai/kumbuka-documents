/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.adapter.payload;

import ai.kumbuka.documents.domain.DocumentService;
import ai.kumbuka.documents.surface.AddressParser;
import ai.kumbuka.documents.surface.Arguments;
import ai.kumbuka.documents.surface.Emptying;
import ai.kumbuka.documents.surface.RefusalCode;
import ai.kumbuka.documents.surface.SurfaceException;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * The form checks of the calls of the administration surface (C1.2, C1.3),
 * each decided before any scope is looked at. A restore and an unprotect take
 * their address from the path, their conflict token from {@code If-Match} and
 * their idempotency key from {@code Idempotency-Key}, held as for the verbs:
 * the address against the grammar ({@code ADDRESS_MALFORMED}), the key against
 * its form ({@code ARGUMENT_INVALID}); a missing token is the object rule
 * {@code CONFLICT_TOKEN_MISSING}, decided later.
 *
 * <p>An emptying takes {@code addresses} alone (REA-0001 S12): 1 to 200
 * complete addresses of documents of the scope of its path. Absent, or an
 * empty list, is {@code ARGUMENT_MISSING}; no list, more than 200, a member
 * that is no text, the address of a section, an address of another scope and
 * an address named twice are {@code ARGUMENT_INVALID}; an address outside the
 * grammar is {@code ADDRESS_MALFORMED}, as {@link AddressParser#read} refuses
 * it for every verb. Each names {@code addresses}, never the address.
 */
public final class AdministrationForm {

    /** The one argument of an emptying. */
    public static final String ADDRESSES = "addresses";

    private AdministrationForm() {
    }

    /** The arguments of a restore of the document at {@code address}. */
    public static Arguments restore(String address, Optional<String> conflictToken, Optional<String> idempotencyKey) {
        AddressParser.Address read = AddressParser.read(address);
        if (read.section().isPresent()) {
            throw SurfaceException.offenders(RefusalCode.ADDRESS_MALFORMED, List.of("address"));
        }
        return Arguments.addressed(read, conflictToken, ArgumentForm.key(idempotencyKey));
    }

    /** The arguments of an unprotect of the section at {@code address}. */
    public static Arguments unprotect(String address, Optional<String> conflictToken,
                                      Optional<String> idempotencyKey) {
        AddressParser.Address read = AddressParser.read(address);
        if (read.section().isEmpty()) {
            throw SurfaceException.offenders(RefusalCode.ADDRESS_MALFORMED, List.of("address"));
        }
        return Arguments.addressed(read, conflictToken, ArgumentForm.key(idempotencyKey));
    }

    /**
     * The arguments of an emptying of the trash of {@code scope}, from the
     * members of its body; a member other than {@code addresses} that carries
     * a value is refused with {@code ARGUMENT_UNKNOWN} (C7.8), and
     * {@code null} is an absent member (C7.4).
     */
    public static Emptying empty(String scope, Map<String, Object> members) {
        String target = AddressParser.scope(scope);
        for (Map.Entry<String, Object> member : members.entrySet()) {
            if (!member.getKey().equals(ADDRESSES) && member.getValue() != null) {
                throw SurfaceException.accepts(RefusalCode.ARGUMENT_UNKNOWN, List.of(ADDRESSES));
            }
        }
        Object sent = members.get(ADDRESSES);
        if (sent == null) {
            throw missing();
        }
        if (!(sent instanceof List<?> listed)) {
            throw invalid();
        }
        if (listed.isEmpty()) {
            throw missing();
        }
        if (listed.size() > DocumentService.EMPTY_MAXIMUM) {
            throw invalid();
        }
        List<AddressParser.Address> addresses = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (Object member : listed) {
            if (!(member instanceof String text)) {
                throw invalid();
            }
            AddressParser.Address address = AddressParser.parse(text)
                .orElseThrow(() -> SurfaceException.offenders(RefusalCode.ADDRESS_MALFORMED, List.of(ADDRESSES)));
            if (address.section().isPresent() || !address.scope().equals(target) || !seen.add(address.toString())) {
                throw invalid();
            }
            addresses.add(address);
        }
        return new Emptying(target, addresses);
    }

    private static SurfaceException missing() {
        return SurfaceException.offenders(RefusalCode.ARGUMENT_MISSING, List.of(ADDRESSES));
    }

    private static SurfaceException invalid() {
        return SurfaceException.offenders(RefusalCode.ARGUMENT_INVALID, List.of(ADDRESSES));
    }
}
