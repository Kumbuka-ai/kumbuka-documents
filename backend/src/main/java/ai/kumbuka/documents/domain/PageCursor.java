/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

/**
 * Where a listing goes on: opaque to the caller, versioned, and bound to the
 * tenant, the scope, the folder -- or every folder of the scope, {@code *} --,
 * the target, the sort, the direction and the fingerprint of the filter of the
 * listing that handed it out (ADR-0049 C12, C13, C16; C9.1), so that it opens
 * nothing for another query (C19.4). It carries the sort values of the last
 * object of its page: of a document the time it was laid down, its folder and
 * its slug; of a section the time it was laid down, the folder and the slug of
 * its document, and its own slug. It binds neither the page size nor
 * {@code count}.
 *
 * <p>The scope is bound by its name together with its tenant, as the kit's
 * skeleton binds it: a cursor of another query is refused with
 * {@code CURSOR_FOREIGN} before the scope is resolved (C1.3), so the decision
 * cannot read the scope's technical identity; the name is unique within its
 * tenant, and the tenant is bound beside it (ADR-0049 C14).
 *
 * <p>A cursor of the target {@code document} is of the form {@code d2}, a
 * cursor of the target {@code section} of the form {@code d3}, which carries
 * the slug of the last document beside the parts of {@code d2}; each form
 * carries its target alone, and a text of the form {@code d2} or {@code d1}
 * that names the target {@code section}, or of the form {@code d3} that names
 * another, is no cursor of the service. A cursor of version {@code d1}, the
 * form before the filter, reads as the cursor of a listing of documents of a
 * named folder without a filter, whose last folder is that folder, so that a
 * caller who began to page before the filter came pages on.
 *
 * @param tenant      the tenant of the listing
 * @param scope       the name of the scope listed
 * @param folder      the folder listed, or {@code *} for every folder of the scope
 * @param target      the kind of object listed
 * @param sort        the key the listing sorts by
 * @param descending  whether it runs from the last to the first
 * @param filter      the fingerprint of the filter of the listing, {@value #UNFILTERED} where it has none
 * @param lastCreated when the last document handed out was laid down
 * @param lastFolder   the folder of the last document handed out, or of the document of the last section
 * @param lastDocument the slug of the document of the last section handed out; empty for a listing of documents
 * @param lastSlug     the slug of the last document or section handed out
 */
public record PageCursor(UUID tenant, String scope, String folder, String target, SortKey sort, boolean descending,
                         String filter, Instant lastCreated, String lastFolder, String lastDocument,
                         String lastSlug) {

    /** The fingerprint a cursor binds for a listing without a filter. */
    public static final String UNFILTERED = "none";

    private static final String VERSION = "d2";
    private static final int PARTS = 11;
    private static final String SECTION_VERSION = "d3";
    private static final int SECTION_PARTS = 12;
    private static final String FORMER_VERSION = "d1";
    private static final int FORMER_PARTS = 9;
    private static final String SECTION = QueryModel.Target.SECTION.value();
    /** The character U+0000, which no text column of PostgreSQL holds. */
    private static final char NUL = '\u0000';
    /**
     * The last time a cursor names, at the microsecond: the end of the year
     * 9999, the bound the service sets, since the time is bound to the
     * statement and a time past the range of the store fails there.
     */
    private static final Instant LATEST = Instant.parse("9999-12-31T23:59:59.999999Z");

    /** The cursor of a listing of documents, which carries no slug of a last document. */
    public PageCursor(UUID tenant, String scope, String folder, String target, SortKey sort, boolean descending,
                      String filter, Instant lastCreated, String lastFolder, String lastSlug) {
        this(tenant, scope, folder, target, sort, descending, filter, lastCreated, lastFolder, "", lastSlug);
    }

    /**
     * The cursor a text spells: of the form {@code d2} or {@code d3}, or of
     * the former form {@code d1}, read as a listing of its folder without a
     * filter. A text whose part holds U+0000, or whose last time lies after the
     * year 9999, the bound the service sets ({@link #LATEST}), is no cursor:
     * the parts of a cursor are bound to its statement, and the store holds no
     * U+0000 in a text.
     *
     * @throws IllegalArgumentException where the text is no cursor of this service
     */
    public static PageCursor read(String text) {
        try {
            String[] parts = new String(Base64.getUrlDecoder().decode(text), StandardCharsets.UTF_8)
                .split("\\|", -1);
            for (String part : parts) {
                if (part.indexOf(NUL) >= 0) {
                    throw new IllegalArgumentException("a part of the cursor holds U+0000");
                }
            }
            if (parts.length == FORMER_PARTS && parts[0].equals(FORMER_VERSION)) {
                return former(parts);
            }
            if (parts.length == SECTION_PARTS && parts[0].equals(SECTION_VERSION)) {
                return sections(parts);
            }
            if (parts.length != PARTS || !parts[0].equals(VERSION)) {
                throw new IllegalArgumentException("the cursor is not of version " + VERSION);
            }
            SortKey sort = sort(parts[5]);
            boolean descending = descending(parts[6]);
            requirePresent(parts, 2, 3, 4, 7, 9, 10);
            if (parts[4].equals(SECTION)) {
                throw formOf(VERSION);
            }
            return new PageCursor(UUID.fromString(parts[1]), parts[2], parts[3], parts[4], sort, descending,
                parts[7], time(parts[8]), parts[9], parts[10]);
        } catch (DateTimeParseException unreadable) {
            throw new IllegalArgumentException("the cursor names no time", unreadable);
        }
    }

    /** The text a caller carries: of the form {@code d3} for a listing of sections, else {@code d2}. */
    public String write() {
        List<String> parts = new ArrayList<>(List.of(target.equals(SECTION) ? SECTION_VERSION : VERSION,
            tenant.toString(), scope, folder, target, sort.value(),
            descending ? PageRequest.DIRECTION_DESCENDING : PageRequest.DIRECTION_ASCENDING, filter,
            lastCreated.toString(), lastFolder));
        if (target.equals(SECTION)) {
            parts.add(lastDocument);
        }
        parts.add(lastSlug);
        String text = String.join("|", parts);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(text.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * Whether the listing of {@code folder} of {@code scope} in {@code tenant},
     * sorted as asked and filtered by the filter of fingerprint {@code filter},
     * handed it out.
     */
    public boolean belongsTo(UUID tenant, String scope, String folder, String target, SortKey sort,
                             boolean descending, String filter) {
        return this.tenant.equals(tenant) && this.scope.equals(scope) && this.folder.equals(folder)
            && this.target.equals(target) && this.sort == sort && this.descending == descending
            && this.filter.equals(filter);
    }

    /** The cursor of the form {@code d3}: a listing of sections, the slug of the last document beside the parts. */
    private static PageCursor sections(String[] parts) {
        SortKey sort = sort(parts[5]);
        boolean descending = descending(parts[6]);
        requirePresent(parts, 2, 3, 7, 9, 10, 11);
        if (!parts[4].equals(SECTION)) {
            throw new IllegalArgumentException("the form " + SECTION_VERSION + " carries a listing of sections alone");
        }
        return new PageCursor(UUID.fromString(parts[1]), parts[2], parts[3], parts[4], sort, descending, parts[7],
            time(parts[8]), parts[9], parts[10], parts[11]);
    }

    /** The cursor of the former form {@code d1}: a named folder, no filter, the folder its last folder. */
    private static PageCursor former(String[] parts) {
        SortKey sort = sort(parts[5]);
        boolean descending = descending(parts[6]);
        requirePresent(parts, 2, 3, 4, 8);
        if (parts[4].equals(SECTION)) {
            throw formOf(FORMER_VERSION);
        }
        return new PageCursor(UUID.fromString(parts[1]), parts[2], parts[3], parts[4], sort, descending, UNFILTERED,
            time(parts[7]), parts[3], parts[8]);
    }

    /** The refusal of a text of the form {@code version}, a form of listings of documents, that names sections. */
    private static IllegalArgumentException formOf(String version) {
        return new IllegalArgumentException("the form " + version + " carries no listing of sections");
    }

    /** The time {@code spelled} names; refused after the year 9999 ({@link #LATEST}). */
    private static Instant time(String spelled) {
        Instant time = Instant.parse(spelled);
        if (time.isAfter(LATEST)) {
            throw new IllegalArgumentException("the cursor names a time after the year 9999");
        }
        return time;
    }

    private static void requirePresent(String[] parts, int... indices) {
        for (int index : indices) {
            if (parts[index].isEmpty()) {
                throw new IllegalArgumentException("the cursor lacks a part");
            }
        }
    }

    private static SortKey sort(String spelled) {
        return SortKey.spelled(spelled)
            .orElseThrow(() -> new IllegalArgumentException("the cursor names no sort of the service"));
    }

    private static boolean descending(String spelled) {
        if (!spelled.equals(PageRequest.DIRECTION_ASCENDING) && !spelled.equals(PageRequest.DIRECTION_DESCENDING)) {
            throw new IllegalArgumentException("the cursor names no direction of the service");
        }
        return spelled.equals(PageRequest.DIRECTION_DESCENDING);
    }
}
