/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import java.time.Instant;
import java.util.Objects;

/**
 * Who changes an object and when: the acting subject of the call and the time
 * of the change. A {@link Document} and a {@link Section} take it where they
 * are laid down and wherever they set {@code updated_at}, so that
 * {@code contributor} and {@code updated_at} are set at the same place and no
 * call of this service moves one without the other (a write of the image
 * before V7 moves {@code updated_at} alone, see {@link Document}); where an
 * object is laid down, {@code by} becomes its {@code creator} as well (the
 * concept of the documents, section 4, "Platform fields"). The subject is the
 * one {@code trashed_by} names, the identity of the call, never an argument
 * of it.
 *
 * @param by the acting subject
 * @param at the time of the change; where the change replaces a conflict token, the service passes a time later
 *           than that token
 */
public record Stamp(String by, Instant at) {

    public Stamp {
        Objects.requireNonNull(by, "the acting subject");
        Objects.requireNonNull(at, "the time of the change");
    }
}
