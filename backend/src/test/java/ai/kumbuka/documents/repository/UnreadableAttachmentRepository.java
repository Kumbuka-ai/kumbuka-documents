/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.repository;

import ai.kumbuka.documents.domain.AttachmentLocation;
import software.amazon.awssdk.core.ResponseInputStream;
import software.amazon.awssdk.http.AbortableInputStream;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;

import java.io.IOException;
import java.io.InputStream;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * The attachment store of the service, reached as the service reaches it,
 * whose every opening of an object ({@code GetObject}) succeeds without a
 * request -- an object of 1000 bytes as the store would answer it -- and
 * whose bytes fail at the first read, as a store that goes away right after
 * its answer would fail them; it counts the openings, and how often the bytes
 * of the openings were dropped and closed. Every other request goes to the
 * store. For an integration test that installs it in place of the bean. It
 * holds no test.
 */
public final class UnreadableAttachmentRepository extends AttachmentRepository {

    private final AtomicInteger opened = new AtomicInteger();
    private final AtomicInteger aborts = new AtomicInteger();
    private final AtomicInteger closes = new AtomicInteger();

    /** A store reached with {@code settings} whose objects cannot be read. */
    public UnreadableAttachmentRepository(StoreSettings settings) {
        super(settings);
    }

    @Override
    public Optional<Opened> open(AttachmentLocation location, Duration within) {
        opened.incrementAndGet();
        InputStream unreadable = new InputStream() {
            @Override
            public int read() throws IOException {
                throw new IOException("probe: the store went away after its answer");
            }

            @Override
            public int read(byte[] buffer, int offset, int length) throws IOException {
                throw new IOException("probe: the store went away after its answer");
            }

            @Override
            public void close() {
                closes.incrementAndGet();
            }
        };
        return Optional.of(new Opened(new ResponseInputStream<>(GetObjectResponse.builder().contentLength(1000L)
            .build(), AbortableInputStream.create(unreadable, aborts::incrementAndGet)), 1000));
    }

    /** How many objects were opened. */
    public int opened() {
        return opened.get();
    }

    /** How often the connection of an opened object was dropped. */
    public int aborts() {
        return aborts.get();
    }

    /** How often the bytes of an opened object were closed. */
    public int closes() {
        return closes.get();
    }

    /** Closes its client. */
    public void release() {
        close();
    }
}
