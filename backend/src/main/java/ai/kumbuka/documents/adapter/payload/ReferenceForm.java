/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.adapter.payload;

import ai.kumbuka.documents.domain.AttachmentObject;
import ai.kumbuka.documents.domain.BodyReferences;
import ai.kumbuka.documents.domain.DocumentPath;
import ai.kumbuka.documents.domain.ProseReference;
import ai.kumbuka.documents.surface.AddressParser;
import ai.kumbuka.documents.surface.AddressProduction;
import ai.kumbuka.documents.surface.ReferencePosition;
import ai.kumbuka.documents.surface.SurfaceDeclaration;
import ai.kumbuka.documents.surface.SurfaceException;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * The references a section body names (REA-0001 S7): every address of a known
 * scheme ({@link AddressProduction#KNOWN_SCHEMES}) and every attachment path,
 * found in the raw body and checked, before the scope is looked at, in the
 * stage of the form checks of the body (C1.3). The body is read as text, with
 * no reading of Markdown (REA-0001 D1): an address in a code block, fenced or
 * inline, is an address like any other.
 *
 * <p><strong>One pass, linear in the length of the body</strong> (REA-0001
 * D2). The scanner walks the body once from its first character to its last
 * and never steps back. At each character it asks a fixed number of questions
 * of a fixed length -- does one of the four schemes and {@code ://} begin here,
 * after a character that is no letter, digit, {@code +}, {@code .} or
 * {@code -}; does {@code /attachments/} begin here, at the start or after
 * white space or one of {@code ( < [ " ' =} -- and where one does, it reads the
 * run of characters that follows to its end and goes on after it, so every
 * character is read a bounded number of times. A run of more than 1024
 * characters is malformed without a further look: no address is that long. A
 * run within the bound is checked by the grammar of its scheme, whose patterns
 * therefore never see more than 1024 characters; no regular expression runs
 * over the body. A hand-written scanner rather than one pattern over the body,
 * because the occurrence, its bound and its position are decided in the one
 * walk, and the time a pattern engine needs over an unbounded text is what
 * D2 asks to be held, not assumed.
 *
 * <p><strong>The run.</strong> After {@code <scheme>://} the characters
 * {@code A-Z a-z 0-9 . _ ~ / -}; after {@code /attachments/} the same and
 * {@code %}. The characters {@code . , ; : ! ?} at the end of a run are cut
 * from it, as the autolink rule of GFM cuts them. A scheme outside the list,
 * or in upper case, is no address and yields nothing (ADR-0009 C7, ADR-0010).
 *
 * <p><strong>The grammars.</strong> An address of this service is checked by
 * {@link AddressParser}: a document or a section address, nothing truncated,
 * no slash at the end, no upper case. An address of another known service by
 * {@link AddressProduction}. An attachment path is
 * {@code /attachments/<scope>/<kind>/<sha256>[/<file-name>]}: the scope that
 * of the section written, the kind {@code image} or {@code file}, the digest
 * 64 lower-case hexadecimal digits, the file name one segment that is not
 * empty (the sections concept, section 21).
 *
 * <p>The first malformed reference in the text refuses the write with
 * {@code REFERENCE_MALFORMED}, naming the body under {@code offenders} and
 * stating where the reference begins, by line and column, both from 1, the
 * column in code points, and of which kind it is -- never its text.
 */
final class ReferenceForm {

    /** The most characters a run holds before it is malformed without a further look. */
    static final int RUN_MAXIMUM = 1024;

    private static final String SEPARATOR = "://";
    private static final String ATTACHMENT_PATH = "/attachments/";
    private static final String TRAILING = ".,;:!?";
    private static final String ATTACHMENT_OPENERS = "(<[\"'=";
    private static final List<String> KINDS = List.of("image", "file");
    private static final int DIGEST = 64;

    private final String body;
    private final String scope;
    private final String offender;
    private final List<ProseReference> addresses = new ArrayList<>();
    private final Set<AttachmentObject> attachments = new LinkedHashSet<>();

    private ReferenceForm(String body, String scope, String offender) {
        this.body = body;
        this.scope = scope;
        this.offender = offender;
    }

    /**
     * The references {@code body} names, written into a section of
     * {@code scope}; the refusal {@code REFERENCE_MALFORMED} naming
     * {@code offender} where one of them is malformed.
     */
    static BodyReferences of(String body, String scope, String offender) {
        return new ReferenceForm(body, scope, offender).scan();
    }

    private BodyReferences scan() {
        int at = 0;
        while (at < body.length()) {
            at = next(at);
        }
        return new BodyReferences(addresses, attachments);
    }

    /** Reads what begins at {@code at}, and answers where the walk goes on. */
    private int next(int at) {
        char character = body.charAt(at);
        if (character >= 'a' && character <= 'z' && (at == 0 || !nameCharacter(body.codePointBefore(at)))) {
            for (String scheme : AddressProduction.KNOWN_SCHEMES) {
                if (body.startsWith(scheme, at) && body.startsWith(SEPARATOR, at + scheme.length())) {
                    return address(at, scheme);
                }
            }
        }
        if (character == '/' && body.startsWith(ATTACHMENT_PATH, at)
                && (at == 0 || Character.isWhitespace(body.charAt(at - 1))
                    || ATTACHMENT_OPENERS.indexOf(body.charAt(at - 1)) >= 0)) {
            return attachment(at);
        }
        return at + 1;
    }

    /** The address of {@code scheme} that begins at {@code at}; answers the end of its run. */
    private int address(int at, String scheme) {
        int start = at + scheme.length() + SEPARATOR.length();
        int end = runEnd(start, false);
        int cut = cut(start, end);
        if (cut - start > RUN_MAXIMUM) {
            throw malformed(at, scheme);
        }
        String target = body.substring(at, cut);
        if (SurfaceDeclaration.SERVICE.equals(scheme)) {
            AddressParser.Address address = AddressParser.parse(target).orElseThrow(() -> malformed(at, scheme));
            addresses.add(new ProseReference(target, address.scope(), Optional.of(new DocumentPath(address.folder(),
                address.slug(), address.section()))));
        } else {
            String rest = body.substring(start, cut);
            if (!AddressProduction.accepts(rest)) {
                throw malformed(at, scheme);
            }
            addresses.add(new ProseReference(target, rest.substring(0, rest.indexOf('/')), Optional.empty()));
        }
        return end;
    }

    /** The attachment path that begins at {@code at}; answers the end of its run. */
    private int attachment(int at) {
        int start = at + ATTACHMENT_PATH.length();
        int end = runEnd(start, true);
        int cut = cut(start, end);
        if (cut - start > RUN_MAXIMUM) {
            throw malformed(at, ReferencePosition.ATTACHMENTS);
        }
        String[] parts = body.substring(start, cut).split("/", -1);
        if (parts.length < 3 || parts.length > 4 || !parts[0].equals(scope) || !KINDS.contains(parts[1])
                || !digest(parts[2]) || (parts.length == 4 && parts[3].isEmpty())) {
            throw malformed(at, ReferencePosition.ATTACHMENTS);
        }
        attachments.add(new AttachmentObject(parts[1], parts[2]));
        return end;
    }

    /** Where the run that begins at {@code start} ends: at the first character outside it. */
    private int runEnd(int start, boolean percent) {
        int end = start;
        while (end < body.length() && runCharacter(body.charAt(end), percent)) {
            end++;
        }
        return end;
    }

    /** The end of the run from {@code start} to {@code end} once the punctuation at its end is cut. */
    private int cut(int start, int end) {
        int cut = end;
        while (cut > start && TRAILING.indexOf(body.charAt(cut - 1)) >= 0) {
            cut--;
        }
        return cut;
    }

    /** The refusal of the reference of {@code kind} that begins at {@code at}, by its line and column. */
    private SurfaceException malformed(int at, String kind) {
        int line = 1;
        int column = 1;
        int index = 0;
        while (index < at) {
            int point = body.codePointAt(index);
            index += Character.charCount(point);
            if (point == '\n' || (point == '\r' && (index >= body.length() || body.charAt(index) != '\n'))) {
                line++;
                column = 1;
            } else if (point != '\r') {
                column++;
            }
        }
        return SurfaceException.malformedReference(offender, ReferencePosition.at(kind, line, column));
    }

    /** Whether a character before a scheme makes it part of a longer name: a letter, a digit, {@code + . -}. */
    private static boolean nameCharacter(int point) {
        return Character.isLetterOrDigit(point) || point == '+' || point == '.' || point == '-';
    }

    private static boolean runCharacter(char character, boolean percent) {
        return (character >= 'a' && character <= 'z') || (character >= 'A' && character <= 'Z')
            || (character >= '0' && character <= '9') || character == '.' || character == '_' || character == '~'
            || character == '/' || character == '-' || (percent && character == '%');
    }

    private static boolean digest(String text) {
        if (text.length() != DIGEST) {
            return false;
        }
        for (int i = 0; i < text.length(); i++) {
            char character = text.charAt(i);
            if (!((character >= '0' && character <= '9') || (character >= 'a' && character <= 'f'))) {
                return false;
            }
        }
        return true;
    }
}
