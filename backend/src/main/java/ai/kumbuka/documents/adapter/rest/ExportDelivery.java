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
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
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
 * <p>{@link #write} closes the bytes of the store in every exit of the copy:
 * after their end; and, where the copy ends before -- the store breaks off,
 * the client goes away, or anything else throws --, after the connection to
 * the store is dropped ({@link ExportObject#abort}), so that the rest of the
 * object is not read, and also where dropping it fails. Where the store
 * breaks off once the head of the answer is sent -- a read fails with an
 * {@link IOException}, the failure of the client of the store on a broken
 * connection, or the bytes end at another number than the store announced --,
 * the failure is reported once as a failure nobody foresaw (C8.3), its class
 * names alone, and the connection of the answer is dropped, so that the client
 * sees an answer shorter than its {@code Content-Length} and never takes it
 * for the whole object. Any other failure leaves {@link #write} to the
 * framework, which drops the connection of an answer whose head is sent. A
 * client that goes away is no failure of the service and is not reported.
 */
final class ExportDelivery implements StreamingOutput {

    /** The bytes of the buffer the object is copied through: 64 KiB. */
    static final int BUFFER = 64 * 1024;

    private final ExportObject object;
    private final Runnable drop;
    private final Consumer<Throwable> report;

    /**
     * The copy of {@code object}; {@code drop} drops the connection of the
     * answer, {@code report} reports a failure of the store once.
     */
    ExportDelivery(ExportObject object, Runnable drop, Consumer<Throwable> report) {
        this.object = object;
        this.drop = drop;
        this.report = report;
    }

    @Override
    public void write(OutputStream answer) throws IOException {
        InputStream content = object.content();
        boolean ended = false;
        try {
            byte[] buffer = new byte[BUFFER];
            long copied = 0;
            while (true) {
                int read;
                try {
                    read = content.read(buffer);
                } catch (IOException | UncheckedIOException brokenOff) {
                    brokenOff(brokenOff);
                    return;
                }
                if (read < 0) {
                    ended = true;
                    if (copied != object.size()) {
                        brokenOff(new IllegalStateException("the store ended an object at another length than it "
                            + "announced"));
                    }
                    return;
                }
                try {
                    answer.write(buffer, 0, read);
                } catch (IOException gone) {
                    drop.run();
                    return;
                }
                copied += read;
            }
        } finally {
            try {
                if (!ended) {
                    object.abort();
                }
            } finally {
                content.close();
            }
        }
    }

    /** The store broke off once the head of the answer was sent: reported once, the answer's connection dropped. */
    private void brokenOff(Exception failure) {
        report.accept(failure);
        drop.run();
    }
}
