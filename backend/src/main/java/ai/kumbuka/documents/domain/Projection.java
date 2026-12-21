/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

/**
 * The two views of a whole document a read computes (REA-0001 S8, the concept
 * of sections, section 2): the outline, one row per section without its body,
 * and the full document, each row with its body. Neither is stored; both are
 * computed from the sections as they stand, and both page at section
 * boundaries (REA-0001 A4): a page holds at most {@value #MAXIMUM_SECTIONS}
 * sections, and a page of the full document at most
 * {@value #MAXIMUM_BODY_BYTES} bytes of body in UTF-8 besides, whichever is
 * reached first. A page always holds at least one section, and a section is
 * never split and never cut. The bounds are fixed: the caller chooses no page
 * size.
 */
public enum Projection {

    OUTLINE("outline", false, Long.MAX_VALUE),
    FULLDOCUMENT("fulldocument", true, Projection.MAXIMUM_BODY_BYTES);

    /** The most sections a page holds (REA-0001 A4, outline page; provisional until measured, D13). */
    public static final int MAXIMUM_SECTIONS = 100;

    /** The most bytes of body in UTF-8 a page of the full document holds: four sections at their hard bound. */
    public static final int MAXIMUM_BODY_BYTES = 262_144;

    private final String value;
    private final boolean withBodies;
    private final long bytes;

    Projection(String value, boolean withBodies, long bytes) {
        this.value = value;
        this.withBodies = withBodies;
        this.bytes = bytes;
    }

    /** The value of {@code include} that asks for this view. */
    public String value() {
        return value;
    }

    /** Whether each row carries the body of its section. */
    public boolean withBodies() {
        return withBodies;
    }

    /** The view {@code include} names, where it names one of the two. */
    public static Optional<Projection> spelled(String include) {
        return Arrays.stream(values()).filter(projection -> projection.value.equals(include)).findFirst();
    }

    /**
     * The rows of one page out of {@code candidates}, the next rows of the
     * outline in its order: as many as the bounds of this view admit, and at
     * least the first.
     */
    List<SectionLine> page(List<SectionLine> candidates) {
        return cut(candidates, MAXIMUM_SECTIONS, bytes);
    }

    /**
     * The longest run of {@code candidates} from the first that holds at most
     * {@code sections} rows and at most {@code bytes} bytes of body, and at
     * least the first row whatever its size; empty only where there is no
     * candidate.
     */
    static List<SectionLine> cut(List<SectionLine> candidates, int sections, long bytes) {
        List<SectionLine> page = new ArrayList<>();
        long held = 0;
        for (SectionLine line : candidates) {
            if (page.size() == sections || (!page.isEmpty() && held + line.size() > bytes)) {
                break;
            }
            page.add(line);
            held += line.size();
        }
        return page;
    }
}
