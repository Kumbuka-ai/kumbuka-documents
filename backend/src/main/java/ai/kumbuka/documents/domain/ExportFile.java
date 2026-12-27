/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * An object of the archive of an export job as its fetch names it (REA-0001
 * S13; the sections concept, section 21): the manifest {@code manifest.json},
 * or a part {@code part-<n>.zip}, {@code n} a decimal number from 1 to
 * 2147483647 without a leading zero. Its name is formed here from what
 * {@link #parse} read, never taken over as sent: the manifest by its constant,
 * a part by its number.
 */
public final class ExportFile {

    /** The name of the manifest. */
    public static final String MANIFEST_NAME = "manifest.json";

    /** The form of the name of a part: at most ten digits, the first not 0. */
    private static final Pattern PART = Pattern.compile("part-([1-9]\\d{0,9})\\.zip");

    private final String name;
    private final boolean manifest;

    private ExportFile(String name, boolean manifest) {
        this.name = name;
        this.manifest = manifest;
    }

    /**
     * The object {@code text} names, where it is exactly the name of the
     * manifest or of a part whose number an {@code int} holds; empty for every
     * other text, a name in other case, with a leading zero, a zero, a number
     * past 2147483647, a slash or nothing among them.
     */
    public static Optional<ExportFile> parse(String text) {
        if (text.equals(MANIFEST_NAME)) {
            return Optional.of(new ExportFile(MANIFEST_NAME, true));
        }
        Matcher part = PART.matcher(text);
        if (!part.matches()) {
            return Optional.empty();
        }
        long number = Long.parseLong(part.group(1));
        if (number > Integer.MAX_VALUE) {
            return Optional.empty();
        }
        return Optional.of(new ExportFile("part-" + number + ".zip", false));
    }

    /** Its name in the archive, the last segment of its key {@code export/<job>/<name>}. */
    public String name() {
        return name;
    }

    /** The media type it is stored and delivered under: JSON for the manifest, ZIP for a part. */
    public String mediaType() {
        return manifest ? ExportRun.JSON : ExportRun.ZIP;
    }

    /** Whether it is the manifest, which carries the digest of the archive. */
    public boolean manifest() {
        return manifest;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof ExportFile that && name.equals(that.name);
    }

    @Override
    public int hashCode() {
        return name.hashCode();
    }

    @Override
    public String toString() {
        return name;
    }
}
