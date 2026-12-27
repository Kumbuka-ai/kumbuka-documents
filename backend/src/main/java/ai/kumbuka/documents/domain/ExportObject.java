/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import java.io.InputStream;

/**
 * An object of the archive of a done export job, opened in the store for its
 * fetch (REA-0001 S13): the bytes as the store sends them, read once, never
 * held whole by the service, and its number of bytes as the store answered
 * it. The adapter closes it: {@link #content} closed where it was read to its
 * end, {@link #abort} first where the read ends before, the request ends
 * without it, or the answer cannot be built.
 */
public final class ExportObject {

    private final ExportFile file;
    private final InputStream content;
    private final long size;
    private final Runnable abort;

    /**
     * The object {@code file}, its bytes {@code content}, {@code size} of them,
     * and {@code abort}, which drops the connection to the store a read that
     * ends early leaves open.
     */
    public ExportObject(ExportFile file, InputStream content, long size, Runnable abort) {
        this.file = file;
        this.content = content;
        this.size = size;
        this.abort = abort;
    }

    /** Which object of the archive it is. */
    public ExportFile file() {
        return file;
    }

    /** The bytes as the store sends them, to be read once. */
    public InputStream content() {
        return content;
    }

    /** Its number of bytes, as the store answered it. */
    public long size() {
        return size;
    }

    /**
     * Ends a read before the end of the bytes: the connection to the store is
     * dropped instead of read to its end. {@link #content} is closed after it
     * all the same.
     */
    public void abort() {
        abort.run();
    }
}
