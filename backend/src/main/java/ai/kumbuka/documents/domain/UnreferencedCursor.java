/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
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
 * <p>That key is of the form of an object of the store, a kind and 64
 * lower-case hexadecimal digits ({@link AttachmentLocation#object}): a text
 * whose key has any other form -- {@code export/...}, a key outside the two
 * kinds, a digest of another length or case -- is no cursor of this query, so
 * no cursor points into the archives of the export or anywhere else in the
 * bucket. It binds no page size: the page size may change from page to page.
 *
 * <p>The cursor is opaque, not signed, as the other cursors of the service
 * are: a text of its form -- version {@code a1}, every part in its syntax --
 * reads as a cursor whoever wrote it, and any other text is no cursor of this
 * query. Whether a readable cursor belongs to the call is decided by its
 * bindings ({@code CURSOR_FOREIGN}).
 *
 * @param tenant  the tenant of the scope
 * @param scope   the name of the scope
 * @param lastKey the last key of the bucket the query considered
 */
public record UnreferencedCursor(UUID tenant, String scope, String lastKey) {

    private static final String VERSION = "a1";
    private static final int PARTS = 4;

    public UnreferencedCursor {
        if (AttachmentLocation.object(lastKey).isEmpty()) {
            throw new IllegalArgumentException("the key of the cursor is no key of an object of the store");
        }
    }

    /**
     * The cursor a text of this form spells, whoever wrote it; the form is
     * checked, the bindings are not. A text whose part holds U+0000 is not of
     * this form ({@link CursorText#parts}).
     *
     * @throws IllegalArgumentException where the text is not of this form
     */
    public static UnreferencedCursor read(String text) {
        String[] parts = CursorText.parts(text);
        if (parts.length != PARTS || !parts[0].equals(VERSION)) {
            throw new IllegalArgumentException("the cursor is not of version " + VERSION);
        }
        if (parts[2].isEmpty()) {
            throw new IllegalArgumentException("the cursor lacks a part");
        }
        return new UnreferencedCursor(UUID.fromString(parts[1]), parts[2], parts[3]);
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
