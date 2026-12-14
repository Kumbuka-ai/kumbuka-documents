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
 * Where a listing goes on: opaque to the caller, versioned, and bound to the
 * tenant, the scope, the folder, the target, the sort and the direction of the
 * listing that handed it out (ADR-0049 C12, C13, C16; C9.1), so that it opens
 * nothing for another query (C19.4). It carries the sort values of the last
 * document of its page: the time it was laid down and its slug.
 *
 * <p>The scope is bound by its name together with its tenant, as the kit's
 * skeleton binds it: a cursor of another query is refused with
 * {@code CURSOR_FOREIGN} before the scope is resolved (C1.3), so the decision
 * cannot read the scope's technical identity; the name is unique within its
 * tenant, and the tenant is bound beside it (ADR-0049 C14).
 *
 * @param tenant      the tenant of the listing
 * @param scope       the name of the scope listed
 * @param folder      the folder listed
 * @param target      the kind of object listed
 * @param sort        the key the listing sorts by
 * @param descending  whether it runs from the last to the first
 * @param lastCreated when the last document handed out was laid down
 * @param lastSlug    the slug of the last document handed out
 */
public record PageCursor(UUID tenant, String scope, String folder, String target, SortKey sort, boolean descending,
                         Instant lastCreated, String lastSlug) {

    private static final String VERSION = "d1";
    private static final int PARTS = 9;

    /**
     * The cursor a text spells.
     *
     * @throws IllegalArgumentException where the text is no cursor of this service
     */
    public static PageCursor read(String text) {
        try {
            String[] parts = new String(Base64.getUrlDecoder().decode(text), StandardCharsets.UTF_8)
                .split("\\|", -1);
            if (parts.length != PARTS || !parts[0].equals(VERSION)) {
                throw new IllegalArgumentException("the cursor is not of version " + VERSION);
            }
            SortKey sort = SortKey.spelled(parts[5])
                .orElseThrow(() -> new IllegalArgumentException("the cursor names no sort of the service"));
            if (!parts[6].equals(PageRequest.DIRECTION_ASCENDING)
                    && !parts[6].equals(PageRequest.DIRECTION_DESCENDING)) {
                throw new IllegalArgumentException("the cursor names no direction of the service");
            }
            if (parts[2].isEmpty() || parts[3].isEmpty() || parts[4].isEmpty() || parts[8].isEmpty()) {
                throw new IllegalArgumentException("the cursor lacks a part");
            }
            return new PageCursor(UUID.fromString(parts[1]), parts[2], parts[3], parts[4], sort,
                parts[6].equals(PageRequest.DIRECTION_DESCENDING), Instant.parse(parts[7]), parts[8]);
        } catch (DateTimeParseException unreadable) {
            throw new IllegalArgumentException("the cursor names no time", unreadable);
        }
    }

    /** The text a caller carries. */
    public String write() {
        String text = String.join("|", VERSION, tenant.toString(), scope, folder, target, sort.value(),
            descending ? PageRequest.DIRECTION_DESCENDING : PageRequest.DIRECTION_ASCENDING, lastCreated.toString(),
            lastSlug);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(text.getBytes(StandardCharsets.UTF_8));
    }

    /** Whether the listing of {@code folder} of {@code scope} in {@code tenant}, sorted as asked, handed it out. */
    public boolean belongsTo(UUID tenant, String scope, String folder, String target, SortKey sort,
                             boolean descending) {
        return this.tenant.equals(tenant) && this.scope.equals(scope) && this.folder.equals(folder)
            && this.target.equals(target) && this.sort == sort && this.descending == descending;
    }
}
