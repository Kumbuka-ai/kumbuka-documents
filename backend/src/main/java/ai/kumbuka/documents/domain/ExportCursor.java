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
 * Where the listing of the export jobs of a scope goes on (REA-0001 S13):
 * opaque to the caller, versioned, and a form of its own beside the cursors of
 * a listing, a view, the edges, the catalogue and the unreferenced objects,
 * because it pages over the rows of {@code export_job} of one scope in the
 * order of their {@code created_at} and their {@code id}, both descending. It
 * binds the tenant and the scope by its name, as {@link UnreferencedCursor}
 * binds them -- a cursor of another scope or tenant is refused before the
 * scope is resolved (C1.3) --, and it carries the time of creation and the
 * identity of the last job handed out, the key of the keyset.
 *
 * <p>It binds no page size: the page size may change from page to page. The
 * time is the one the row keeps, to the microsecond, so that the keyset
 * compares it with the stored value as it is.
 *
 * <p>The cursor is opaque, not signed, as the other cursors of the service
 * are: a text of its form -- version {@code x1}, five parts, the tenant and
 * the job read by {@link UUID#fromString}, the time by {@link Instant#parse},
 * the scope not empty -- reads as a cursor whoever wrote it, and any other
 * text is no cursor of this listing. Whether a readable cursor belongs to the
 * call is decided by its bindings ({@code CURSOR_FOREIGN}).
 *
 * @param tenant    the tenant of the scope
 * @param scope     the name of the scope
 * @param createdAt when the last job handed out was started, as its row keeps it
 * @param job       the identity of the last job handed out
 */
public record ExportCursor(UUID tenant, String scope, Instant createdAt, UUID job) {

    private static final String VERSION = "x1";
    private static final int PARTS = 5;

    /**
     * The cursor a text of this form spells, whoever wrote it; the form is
     * checked, the bindings are not. A text whose part holds U+0000 is not of
     * this form ({@link CursorText#parts}).
     *
     * @throws IllegalArgumentException where the text is not of this form
     */
    public static ExportCursor read(String text) {
        String[] parts = CursorText.parts(text);
        if (parts.length != PARTS || !parts[0].equals(VERSION)) {
            throw new IllegalArgumentException("the cursor is not of version " + VERSION);
        }
        if (parts[2].isEmpty()) {
            throw new IllegalArgumentException("the cursor lacks a part");
        }
        Instant createdAt;
        try {
            createdAt = Instant.parse(parts[3]);
        } catch (DateTimeParseException notATime) {
            throw new IllegalArgumentException("the time of the cursor is no instant", notATime);
        }
        return new ExportCursor(UUID.fromString(parts[1]), parts[2], createdAt, UUID.fromString(parts[4]));
    }

    /** The text a caller carries. */
    public String write() {
        String text = String.join("|", VERSION, tenant.toString(), scope, createdAt.toString(), job.toString());
        return Base64.getUrlEncoder().withoutPadding().encodeToString(text.getBytes(StandardCharsets.UTF_8));
    }

    /** Whether the listing of {@code scope} in {@code tenant} handed it out. */
    public boolean belongsTo(UUID tenant, String scope) {
        return this.tenant.equals(tenant) && this.scope.equals(scope);
    }
}
