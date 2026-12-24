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
import java.util.Base64;
import java.util.UUID;

/**
 * Where the outline or the full document of one document goes on (REA-0001
 * S8, ADR-0049): opaque to the caller, versioned, and a form of its own beside
 * the cursor of a listing ({@link PageCursor}), because it pages within one
 * object and not over a collection, and is bound to other things. It binds
 * the tenant, the scope by its name, the folder and the slug of the document,
 * the document's technical identity, the view it was handed out for
 * ({@code include}), the conflict token of the document when the first page
 * was read, and the place of the last section handed out, by its ordinal and
 * its slug.
 *
 * <p>The cursor is opaque, not signed, as the cursor of a listing is: a text
 * of its form -- version {@code o1}, every part in its syntax -- reads as a
 * cursor whoever wrote it, and any other text is unreadable
 * ({@code CURSOR_MALFORMED}). Whether a readable cursor belongs to the read
 * is decided by its bindings ({@code CURSOR_FOREIGN}) and its token
 * ({@code CONFLICT_TOKEN_STALE}).
 *
 * <p>Tenant, scope, folder, slug and view are compared before the scope is
 * resolved, where a query compares its cursor (C1.3); the identity once the
 * document is resolved. Either mismatch is {@code CURSOR_FOREIGN}.
 *
 * <p>The token makes the cursor stable under concurrent writes in one
 * direction only (REA-0001 section 6, open point 2): every change of the
 * outline -- a section laid down on a free address, a section removed, the
 * order edited -- and every change of the document's own fields moves the
 * document's token, and a cursor whose token is no longer the document's is
 * refused with {@code CONFLICT_TOKEN_STALE} and the document as it stands,
 * so that no section silently drops out of a walk and none comes twice. A
 * write in place on a section moves the token of the section and not that of
 * the document: the cursor stays valid, and the row of that section shows its
 * new version on the pages read after the write.
 *
 * @param tenant      the tenant of the document
 * @param scope       the name of its scope
 * @param folder      its folder
 * @param slug        its slug
 * @param document    its technical identity
 * @param projection  the view the cursor was handed out for
 * @param token       the conflict token of the document when the first page was read
 * @param lastOrdinal the ordinal of the last section handed out
 * @param lastSlug    the slug of the last section handed out
 */
public record OutlineCursor(UUID tenant, String scope, String folder, String slug, UUID document,
                            Projection projection, Instant token, long lastOrdinal, String lastSlug) {

    private static final String VERSION = "o1";
    private static final int PARTS = 10;

    /**
     * The cursor a text of this form spells, whoever wrote it; the form is
     * checked, the bindings are not. A text whose part holds U+0000 is not of
     * this form ({@link CursorText#parts}), nor is one whose token lies
     * outside the years 1 to 9999 in UTC, the range of the service
     * ({@link TimeRange}).
     *
     * @throws IllegalArgumentException where the text is not of this form
     */
    public static OutlineCursor read(String text) {
        try {
            String[] parts = CursorText.parts(text);
            if (parts.length != PARTS || !parts[0].equals(VERSION)) {
                throw new IllegalArgumentException("the cursor is not of version " + VERSION);
            }
            Projection projection = Projection.spelled(parts[6])
                .orElseThrow(() -> new IllegalArgumentException("the cursor names no view of a document"));
            if (parts[2].isEmpty() || parts[3].isEmpty() || parts[4].isEmpty() || parts[9].isEmpty()) {
                throw new IllegalArgumentException("the cursor lacks a part");
            }
            long ordinal = Long.parseLong(parts[8]);
            if (ordinal < 1) {
                throw new IllegalArgumentException("the cursor names no place in an outline");
            }
            return new OutlineCursor(UUID.fromString(parts[1]), parts[2], parts[3], parts[4],
                UUID.fromString(parts[5]), projection, token(parts[7]), ordinal, parts[9]);
        } catch (DateTimeParseException unreadable) {
            throw new IllegalArgumentException("the cursor names no time", unreadable);
        }
    }

    /** The token {@code spelled} names; refused outside the range of the service ({@link TimeRange}). */
    private static Instant token(String spelled) {
        Instant token = Instant.parse(spelled);
        if (!TimeRange.holds(token)) {
            throw new IllegalArgumentException("the cursor names a time outside the years 1 to 9999");
        }
        return token;
    }

    /** The text a caller carries. */
    public String write() {
        String text = String.join("|", VERSION, tenant.toString(), scope, folder, slug, document.toString(),
            projection.value(), token.toString(), Long.toString(lastOrdinal), lastSlug);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(text.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * Whether a read of {@code projection} of the document at
     * {@code folder}/{@code slug} of {@code scope} in {@code tenant} handed it
     * out, by everything but the document's identity, which is known only
     * once the document is resolved.
     */
    public boolean belongsTo(UUID tenant, String scope, String folder, String slug, Projection projection) {
        return this.tenant.equals(tenant) && this.scope.equals(scope) && this.folder.equals(folder)
            && this.slug.equals(slug) && this.projection == projection;
    }
}
