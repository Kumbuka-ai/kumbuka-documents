/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.adapter.rest;

import ai.kumbuka.documents.domain.ExportObject;
import jakarta.ws.rs.core.StreamingOutput;

import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * The body of the answer to the fetch of an object of the archive of an
 * export job (REA-0001 S13): the object as the store sends it, copied into the
 * answer through one buffer of {@value #BUFFER} bytes, so that the copy holds
 * no more of the object than that buffer at a time; what the HTTP layer and
 * the client of the store buffer on their own is theirs. No database
 * connection and no transaction is open here: the surface checked and read
 * the job in a transaction of its own, which ended before the object was
 * opened.
 *
 * <p><strong>The first block.</strong> {@link #opened} reads the first block
 * of the object before the answer is built, so that no byte and no head of
 * the answer is sent yet: where that read fails in any way, the bytes of the
 * store are released (dropped, then closed); an {@link IOException} leaves
 * {@link #opened} as an {@link UncheckedIOException}, any other failure as it
 * was thrown, and the edge answers either as {@code UNEXPECTED_FAILURE},
 * logged once there (C8.3); this class reports nothing then.
 *
 * <p><strong>After the first block.</strong> Where the store breaks off once
 * the head of the answer is sent -- a read fails with an
 * {@link IOException} or an {@link UncheckedIOException}, the failures of the
 * client of the store on a broken connection, or the bytes end at another
 * number than the store announced --, the failure is reported once as a
 * failure nobody foresaw (C8.3), its class names alone, and the connection of
 * the answer is dropped, so that the client sees an answer shorter than its
 * {@code Content-Length} and never takes it for the whole object. Any other
 * failure leaves {@link #write} to the framework, which drops the connection
 * of an answer whose head is sent. A client that goes away is no failure of
 * the service and is not reported.
 *
 * <p><strong>The release.</strong> The bytes of the store are released once,
 * whichever comes first: {@link #write} at their end where their number is
 * the one the store announced (closed), or where the copy ends before -- the
 * bytes ending short of that number among it, an immediate end of an object
 * announced with bytes too -- (the connection to the store dropped by
 * {@link ExportObject#abort}, then closed, also where dropping it fails); and
 * {@link #release}, which the adapter calls where the answer ends without the
 * copy -- the request ended or its connection closed before the writer ran, or
 * the answer could not be built. A read that fails because the bytes were
 * released meanwhile is no failure of the store and is not reported.
 */
final class ExportDelivery implements StreamingOutput {

    /** The bytes of the buffer the object is copied through: 64 KiB. */
    static final int BUFFER = 64 * 1024;

    private final ExportObject object;
    private final Runnable drop;
    private final Consumer<Throwable> report;
    private final byte[] block;
    private final int first;
    private final AtomicBoolean released = new AtomicBoolean();

    private ExportDelivery(ExportObject object, Runnable drop, Consumer<Throwable> report, byte[] block,
                           int first) {
        this.object = object;
        this.drop = drop;
        this.report = report;
        this.block = block;
        this.first = first;
    }

    /**
     * The copy of {@code object}, its first block read already; {@code drop}
     * drops the connection of the answer, {@code report} reports a failure of
     * the store after the first block once.
     *
     * @throws UncheckedIOException where the first read fails with an {@link IOException}; the bytes of the store
     *                              are released where the first read fails in any way
     */
    static ExportDelivery opened(ExportObject object, Runnable drop, Consumer<Throwable> report) {
        byte[] buffer = new byte[BUFFER];
        int first = -1;
        boolean read = false;
        try {
            first = object.content().read(buffer);
            read = true;
        } catch (IOException unread) {
            throw new UncheckedIOException(unread);
        } finally {
            if (!read) {
                release(object);
            }
        }
        return new ExportDelivery(object, drop, report, buffer, first);
    }

    @Override
    public void write(OutputStream answer) throws IOException {
        boolean ended = false;
        try {
            int read = first;
            long copied = 0;
            while (true) {
                if (read < 0) {
                    if (copied != object.size()) {
                        brokenOff(new IllegalStateException("the store ended an object at another length than it "
                            + "announced"));
                    } else {
                        ended = true;
                    }
                    return;
                }
                try {
                    answer.write(block, 0, read);
                } catch (IOException gone) {
                    drop.run();
                    return;
                }
                copied += read;
                try {
                    read = object.content().read(block);
                } catch (IOException | UncheckedIOException brokenOff) {
                    if (!released.get()) {
                        brokenOff(brokenOff);
                    }
                    return;
                }
            }
        } finally {
            end(!ended);
        }
    }

    /**
     * Releases the bytes of the store where the copy has not released them
     * yet: the connection to the store dropped, then the bytes closed; once,
     * whoever calls it and however often.
     */
    void release() {
        end(true);
    }

    /** Releases the bytes once: dropped first where {@code abort}, closed in any case. */
    private void end(boolean abort) {
        if (!released.compareAndSet(false, true)) {
            return;
        }
        if (abort) {
            release(object);
        } else {
            close(object);
        }
    }

    /** The store broke off once the head of the answer was sent: reported once, the answer's connection dropped. */
    private void brokenOff(Exception failure) {
        report.accept(failure);
        drop.run();
    }

    /** Drops the connection to the store of {@code object} and closes its bytes, also where dropping it fails. */
    private static void release(ExportObject object) {
        try {
            object.abort();
        } finally {
            close(object);
        }
    }

    /** Closes the bytes of {@code object}; a failure to close them is no failure of the answer. */
    private static void close(ExportObject object) {
        try {
            object.content().close();
        } catch (IOException unclosed) {
            // Nothing is left to read from them: the answer stands as it was sent.
        }
    }
}
