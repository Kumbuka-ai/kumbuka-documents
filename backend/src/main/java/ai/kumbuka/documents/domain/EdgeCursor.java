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
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Where the edges of one document or one section go on ({@code include=refs},
 * REA-0001 S8): a keyset over the key of the last edge handed out, direction,
 * source, target and origin ({@link EdgeKey}), in a form of its own beside the
 * cursor of a listing ({@link PageCursor}) and the cursor of the outline
 * ({@link OutlineCursor}). It binds the tenant, the scope by its name, the
 * folder and the slug of the document, the document's technical identity, the
 * slug of the section or its absence, and the view {@code refs} by its
 * version. It binds no conflict token: the incoming edges of an object change
 * with writes on other objects, which move no token of this one, and a keyset
 * over a key that orders every edge totally hands no edge out twice and passes
 * over none that stands while the caller pages.
 *
 * <p>The cursor is opaque, not signed, as the other cursors of the service
 * are: a text of its form -- version {@code e1}, every part in its syntax --
 * reads as a cursor whoever wrote it, and any other text is no cursor of this
 * view. Whether a readable cursor belongs to the read is decided by its
 * bindings ({@code CURSOR_FOREIGN}): tenant, scope, folder, slug and section
 * before the scope is resolved, as a query decides its own (C1.3), the
 * identity of the document once it is resolved.
 *
 * @param tenant   the tenant of the object
 * @param scope    the name of its scope
 * @param folder   the folder of the document
 * @param slug     the slug of the document
 * @param document the document's technical identity
 * @param section  the slug of the section read; empty where the document was read
 * @param last     the key of the last edge handed out
 */
public record EdgeCursor(UUID tenant, String scope, String folder, String slug, UUID document,
                         Optional<String> section, EdgeKey last) {

    private static final String VERSION = "e1";
    private static final int PARTS = 11;
    private static final List<String> DIRECTIONS = List.of(EdgeLine.OUTGOING, EdgeLine.INCOMING);

    /**
     * The cursor a text of this form spells, whoever wrote it; the form is
     * checked, the bindings are not. A text whose part holds U+0000 is not of
     * this form ({@link CursorText#parts}); the key of the last edge carries
     * no time.
     *
     * @throws IllegalArgumentException where the text is not of this form
     */
    public static EdgeCursor read(String text) {
        String[] parts = CursorText.parts(text);
        if (parts.length != PARTS || !parts[0].equals(VERSION)) {
            throw new IllegalArgumentException("the cursor is not of version " + VERSION);
        }
        if (parts[2].isEmpty() || parts[3].isEmpty() || parts[4].isEmpty() || parts[8].isEmpty()
                || parts[9].isEmpty() || parts[10].isEmpty()) {
            throw new IllegalArgumentException("the cursor lacks a part");
        }
        if (!DIRECTIONS.contains(parts[7])) {
            throw new IllegalArgumentException("the cursor names no direction of an edge");
        }
        return new EdgeCursor(UUID.fromString(parts[1]), parts[2], parts[3], parts[4], UUID.fromString(parts[5]),
            parts[6].isEmpty() ? Optional.empty() : Optional.of(parts[6]),
            new EdgeKey(parts[7], parts[8], parts[9], parts[10]));
    }

    /** The text a caller carries. */
    public String write() {
        String text = String.join("|", VERSION, tenant.toString(), scope, folder, slug, document.toString(),
            section.orElse(""), last.direction(), last.source(), last.target(), last.origin());
        return Base64.getUrlEncoder().withoutPadding().encodeToString(text.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * Whether a read of the edges of the document at {@code folder}/{@code slug}
     * of {@code scope} in {@code tenant}, or of its section {@code section},
     * handed it out, by everything but the document's identity, which is known
     * only once the document is resolved.
     */
    public boolean belongsTo(UUID tenant, String scope, String folder, String slug, Optional<String> section) {
        return this.tenant.equals(tenant) && this.scope.equals(scope) && this.folder.equals(folder)
            && this.slug.equals(slug) && this.section.equals(section);
    }
}
