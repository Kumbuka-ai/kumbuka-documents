/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.surface;

/**
 * Why a section body is outside the Markdown a section takes: CommonMark with
 * the table extension of GFM, without raw HTML and without control characters
 * but tab, line feed and carriage return (REA-0001 S6, the sections concept,
 * section 2). Each names the message of {@code BODY_MALFORMED} that states it,
 * so that the refusal names the violation and never the caller's text.
 */
public enum BodyViolation {
    /** A block of raw HTML. */
    HTML_BLOCK,
    /** Raw HTML within a line. */
    HTML_INLINE,
    /** A control character: U+0000 to U+001F but tab, line feed and carriage return, or U+007F. */
    CONTROL_CHARACTER
}
