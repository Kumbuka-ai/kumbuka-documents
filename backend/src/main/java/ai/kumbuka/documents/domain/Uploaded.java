/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

/**
 * The outcome of an upload: the object as it stands, and whether this upload
 * laid it down or found it standing, in which case nothing was written and its
 * metadata are those of the first upload.
 *
 * @param attachment the object as it stands
 * @param created    whether this upload laid it down
 */
public record Uploaded(AttachmentView attachment, boolean created) {
}
