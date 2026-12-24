/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.surface;

import ai.kumbuka.documents.domain.AttachmentKind;

/**
 * The arguments of an erasure of an object of the attachment store of a scope,
 * in their form (REA-0001 S11): the scope, the kind and the digest of the
 * path, one object per call.
 *
 * @param scope  the name of the scope, in its grammar
 * @param kind   the kind of the object, {@code image} or {@code file}
 * @param sha256 its digest, 64 lower-case hexadecimal digits
 */
public record Erasure(String scope, AttachmentKind kind, String sha256) {
}
