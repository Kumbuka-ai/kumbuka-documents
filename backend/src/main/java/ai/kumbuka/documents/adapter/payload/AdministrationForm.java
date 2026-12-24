/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.adapter.payload;

import ai.kumbuka.documents.domain.AttachmentKind;
import ai.kumbuka.documents.domain.DocumentService;
import ai.kumbuka.documents.domain.UnreferencedCursor;
import ai.kumbuka.documents.surface.AddressParser;
import ai.kumbuka.documents.surface.Arguments;
import ai.kumbuka.documents.surface.Emptying;
import ai.kumbuka.documents.surface.Erasure;
import ai.kumbuka.documents.surface.RefusalCode;
import ai.kumbuka.documents.surface.SurfaceException;
import ai.kumbuka.documents.surface.Unreferencing;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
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
 *
 * <p>The query of the unreferenced objects of the attachment store takes
 * {@code page_size} and {@code after} from the query of its request, both
 * optional, and nothing else ({@code ARGUMENT_UNKNOWN}, naming the two under
 * {@code accepts}): the page size by the rule of a query
 * ({@code PAGE_SIZE_REJECTED}), the cursor in its own form, a cursor of
 * another call of the service {@code CURSOR_FOREIGN} and any other text
 * {@code CURSOR_MALFORMED}, as a digest reads its cursor. An erasure takes the
 * kind and the digest of its path, a kind other than {@code image} and
 * {@code file} ({@code export} among them) and a digest other than 64
 * lower-case hexadecimal digits {@code ADDRESS_MALFORMED}, naming the part.
 */
public final class AdministrationForm {

    /** The one argument of an emptying. */
    public static final String ADDRESSES = "addresses";

    private static final String PAGE_SIZE = "page_size";
    private static final String AFTER = "after";

    /** The arguments of the query of the unreferenced objects, in the query of its request. */
    public static final List<String> UNREFERENCED_ARGUMENTS = List.of(PAGE_SIZE, AFTER);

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

    /**
     * The arguments of a query of the unreferenced objects of the attachment
     * store of {@code scope}, from the parameters of the query of its request,
     * each named once; the first value of a parameter named twice is read, as
     * for a query of documents.
     */
    public static Unreferencing unreferenced(String scope, Map<String, List<String>> parameters) {
        Map<String, Object> arguments = new LinkedHashMap<>();
        for (Map.Entry<String, List<String>> parameter : parameters.entrySet()) {
            if (!UNREFERENCED_ARGUMENTS.contains(parameter.getKey())) {
                throw SurfaceException.accepts(RefusalCode.ARGUMENT_UNKNOWN, UNREFERENCED_ARGUMENTS);
            }
            String value = parameter.getValue().get(0);
            arguments.put(parameter.getKey(), parameter.getKey().equals(AFTER) ? value : number(value));
        }
        String target = AddressParser.scope(scope);
        int size = ArgumentForm.pageSize(arguments);
        Optional<UnreferencedCursor> after = Optional.ofNullable((String) arguments.get(AFTER))
            .map(AdministrationForm::unreferencedCursor);
        return new Unreferencing(target, size, after);
    }

    /** The arguments of an erasure of the object of {@code kind} and {@code sha256} from the store of {@code scope}. */
    public static Erasure erasure(String scope, String kind, String sha256) {
        String target = AddressParser.scope(scope);
        AttachmentKind parsed = AttachmentKind.parse(kind).orElseThrow(() -> malformed("kind"));
        if (!AttachmentForm.DIGEST.matcher(sha256).matches()) {
            throw malformed("sha256");
        }
        return new Erasure(target, parsed, sha256);
    }

    /**
     * The cursor of the query of the unreferenced objects {@code text}
     * spells; {@code CURSOR_FOREIGN} where it spells a cursor of another call
     * of the service, else {@code CURSOR_MALFORMED}, each naming
     * {@code after}, never the cursor.
     */
    private static UnreferencedCursor unreferencedCursor(String text) {
        try {
            return UnreferencedCursor.read(text);
        } catch (IllegalArgumentException notOfThisQuery) {
            ArgumentForm.requireReadable(text);
            throw SurfaceException.offenders(RefusalCode.CURSOR_FOREIGN, List.of(AFTER));
        }
    }

    /** A page size in the query as a number where it reads as one, else the text, for the form to refuse. */
    private static Object number(String value) {
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException notANumber) {
            return value;
        }
    }

    private static SurfaceException malformed(String part) {
        return SurfaceException.offenders(RefusalCode.ADDRESS_MALFORMED, List.of(part));
    }

    private static SurfaceException missing() {
        return SurfaceException.offenders(RefusalCode.ARGUMENT_MISSING, List.of(ADDRESSES));
    }

    private static SurfaceException invalid() {
        return SurfaceException.offenders(RefusalCode.ARGUMENT_INVALID, List.of(ADDRESSES));
    }
}
