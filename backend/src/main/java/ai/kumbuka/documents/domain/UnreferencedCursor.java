/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

/**
 * Where the query of the unreferenced objects of a scope goes on (REA-0001
 * S11): opaque to the caller, versioned, and a form of its own beside the
 * cursors of a listing, a view, the edges and the catalogue, because it pages
 * over the keys of a bucket of the attachment store and not over rows. It
 * binds the tenant and the scope by its name, as {@link DigestCursor} binds
 * them -- a cursor of another scope or tenant is refused before the scope is
 * resolved (C1.3) --, and it carries the last key the query considered, the
 * key the next listing of the store starts after.
 *
 * <p>That key is the last key of the bucket the query considered: a key under
 * {@code file/} or {@code image/}, of at most {@value #KEY_MAXIMUM} bytes in
 * UTF-8, the most an S3 key holds, and without U+0000. Within that form it
 * may be of any shape, so that the next listing starts strictly after it and
 * every call that reads its listings moves on; a key that holds U+0000 cannot
 * be carried, and the constructor refuses it, so that a call whose last key
 * holds one fails instead of moving on. A text whose key lies elsewhere --
 * {@code export/...}, any key outside the two kinds -- is no cursor of this
 * query, so no cursor points into the archives of the export. It binds no
 * page size: the page size may change from page to page.
 *
 * <p>The cursor is opaque, not signed, as the other cursors of the service
 * are: a text of its form -- version {@code a2}, every part in its syntax --
 * reads as a cursor whoever wrote it, and any other text, a cursor of version
 * {@code a1} among them, is no cursor of this query. Whether a readable cursor
 * belongs to the call is decided by its bindings ({@code CURSOR_FOREIGN}).
 *
 * @param tenant  the tenant of the scope
 * @param scope   the name of the scope
 * @param lastKey the last key of the bucket the query considered
 */
public record UnreferencedCursor(UUID tenant, String scope, String lastKey) {

    /** The most bytes in UTF-8 the key of a cursor holds, the most a key of S3 holds. */
    public static final int KEY_MAXIMUM = 1024;

    private static final String VERSION = "a2";
    private static final int PARTS = 4;
    private static final List<String> PREFIXES = List.of("file/", "image/");

    public UnreferencedCursor {
        if (PREFIXES.stream().noneMatch(lastKey::startsWith) || lastKey.indexOf('\u0000') >= 0
                || lastKey.getBytes(StandardCharsets.UTF_8).length > KEY_MAXIMUM) {
            throw new IllegalArgumentException("the key of the cursor lies outside the objects of the two kinds");
        }
    }

    /**
     * The cursor a text of this form spells, whoever wrote it; the form is
     * checked, the bindings are not. A text whose part holds U+0000 is not of
     * this form ({@link CursorText#parts}); a key that holds {@code |} is read
     * whole, as the last part.
     *
     * @throws IllegalArgumentException where the text is not of this form
     */
    public static UnreferencedCursor read(String text) {
        String[] parts = CursorText.parts(text);
        if (parts.length < PARTS || !parts[0].equals(VERSION)) {
            throw new IllegalArgumentException("the cursor is not of version " + VERSION);
        }
        if (parts[2].isEmpty()) {
            throw new IllegalArgumentException("the cursor lacks a part");
        }
        String key = String.join("|", Arrays.asList(parts).subList(PARTS - 1, parts.length));
        return new UnreferencedCursor(UUID.fromString(parts[1]), parts[2], key);
    }

    /** The text a caller carries. */
    public String write() {
        String text = String.join("|", VERSION, tenant.toString(), scope, lastKey);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(text.getBytes(StandardCharsets.UTF_8));
    }

    /** Whether the query of {@code scope} in {@code tenant} handed it out. */
    public boolean belongsTo(UUID tenant, String scope) {
        return this.tenant.equals(tenant) && this.scope.equals(scope);
    }
}
