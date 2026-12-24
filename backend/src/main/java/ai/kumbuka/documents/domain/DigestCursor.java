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
 * Where the catalogue of a scope goes on ({@code digest}, REA-0001 S8): opaque
 * to the caller, versioned, and a form of its own beside the cursor of a
 * listing ({@link PageCursor}), the cursor of a view ({@link OutlineCursor})
 * and the cursor of the edges ({@link EdgeCursor}), because it pages over the
 * documents of every folder of a scope in one fixed order and is bound to
 * other things (ADR-0049 C12, C16). It binds the tenant and the scope by its
 * name, as {@link PageCursor} binds them -- a cursor of another scope or
 * tenant is refused before the scope is resolved (C1.3), so the decision
 * cannot read the scope's technical identity --, and it carries the folder
 * and the slug of the last document handed out, the key of the keyset.
 *
 * <p>It binds neither the page size nor a conflict token: the page size may
 * change from page to page, and a keyset over a key that orders every
 * document of the scope totally ({@code uq_document_address}) hands out no
 * document twice and shows a document laid down while the caller pages where
 * it lies after the cursor.
 *
 * <p>The cursor is opaque, not signed, as the other cursors of the service
 * are: a text of its form -- version {@code g1}, every part in its syntax --
 * reads as a cursor whoever wrote it, and any other text is no cursor of the
 * catalogue. Whether a readable cursor belongs to the call is decided by its
 * bindings ({@code CURSOR_FOREIGN}).
 *
 * @param tenant     the tenant of the scope
 * @param scope      the name of the scope
 * @param lastFolder the folder of the last document handed out
 * @param lastSlug   the slug of the last document handed out
 */
public record DigestCursor(UUID tenant, String scope, String lastFolder, String lastSlug) {

    private static final String VERSION = "g1";
    private static final int PARTS = 5;

    /**
     * The cursor a text of this form spells, whoever wrote it; the form is
     * checked, the bindings are not. A text whose part holds U+0000 is not of
     * this form ({@link CursorText#parts}).
     *
     * @throws IllegalArgumentException where the text is not of this form
     */
    public static DigestCursor read(String text) {
        String[] parts = CursorText.parts(text);
        if (parts.length != PARTS || !parts[0].equals(VERSION)) {
            throw new IllegalArgumentException("the cursor is not of version " + VERSION);
        }
        if (parts[2].isEmpty() || parts[3].isEmpty() || parts[4].isEmpty()) {
            throw new IllegalArgumentException("the cursor lacks a part");
        }
        return new DigestCursor(UUID.fromString(parts[1]), parts[2], parts[3], parts[4]);
    }

    /** The text a caller carries. */
    public String write() {
        String text = String.join("|", VERSION, tenant.toString(), scope, lastFolder, lastSlug);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(text.getBytes(StandardCharsets.UTF_8));
    }

    /** Whether the catalogue of {@code scope} in {@code tenant} handed it out. */
    public boolean belongsTo(UUID tenant, String scope) {
        return this.tenant.equals(tenant) && this.scope.equals(scope);
    }
}
