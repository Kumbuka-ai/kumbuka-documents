/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.surface;

import java.util.Optional;

/**
 * A call named under {@code next} (C6.1): on the object the answer or the
 * refusal is about, or on the address it names where that is another one --
 * the current address of a redirect (REA-0001 A1).
 *
 * @param call    the call, as the caller's surface names it (C6.2)
 * @param address the complete address the call is made on, where it is not the one the answer is about
 * @param does    what it does
 */
public record Step(VerbName call, Optional<String> address, String does) {

    /** A call on the object the answer or the refusal is about. */
    public Step(VerbName call, String does) {
        this(call, Optional.empty(), does);
    }
}
