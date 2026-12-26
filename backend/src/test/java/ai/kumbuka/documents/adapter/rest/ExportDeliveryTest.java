/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.adapter.rest;

import ai.kumbuka.documents.domain.ExportFile;
import ai.kumbuka.documents.domain.ExportObject;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The body of the answer to the fetch of an object of an archive (REA-0001
 * S13): the object copied through one buffer of 64 KiB -- no read asks the
 * store for more --, its bytes closed in every exit; a store that breaks off
 * once the copy began reported once and the answer's connection dropped,
 * the store's connection dropped too; a client that goes away not reported,
 * the store's connection dropped, and the bytes closed also where dropping
 * that connection fails. The buffer of 64 KiB is the constant the service
 * chose where the order asks for a fixed buffer, restated here as a literal
 * so that a change of it turns a test red.
 */
class ExportDeliveryTest {

    private static final int BUFFER = 64 * 1024;
    private static final ExportFile PART = ExportFile.parse("part-1.zip").orElseThrow();

    private final List<Throwable> reported = new ArrayList<>();
    private final AtomicInteger drops = new AtomicInteger();
    private final AtomicInteger aborts = new AtomicInteger();

    @Test
    void an_object_of_several_buffers_is_copied_whole_through_one_buffer_and_its_bytes_are_closed() throws IOException {
        byte[] bytes = new byte[3 * BUFFER + 17];
        for (int at = 0; at < bytes.length; at++) {
            bytes[at] = (byte) (at * 31);
        }
        Watched content = new Watched(new ByteArrayInputStream(bytes));
        ByteArrayOutputStream answer = new ByteArrayOutputStream();

        delivery(content, bytes.length).write(answer);

        assertThat(answer.toByteArray()).isEqualTo(bytes);
        assertThat(content.largestAsked).as("no read asks for more than the buffer").isEqualTo(BUFFER);
        assertThat(content.closed).isTrue();
        assertThat(aborts.get()).as("read to its end, the connection to the store is not dropped").isZero();
        assertThat(reported).isEmpty();
        assertThat(drops.get()).isZero();
    }

    @Test
    void a_store_that_breaks_off_in_the_copy_is_reported_once_and_both_connections_are_dropped() throws IOException {
        Watched content = new Watched(new InputStream() {
            private int calls;

            @Override
            public int read() {
                return 0;
            }

            @Override
            public int read(byte[] buffer, int offset, int length) throws IOException {
                if (calls++ == 0) {
                    return 10;
                }
                throw new IOException("probe: the store went away");
            }
        });
        ByteArrayOutputStream answer = new ByteArrayOutputStream();

        delivery(content, 1000).write(answer);

        assertThat(answer.size()).as("what came before the failure, and no more").isEqualTo(10);
        assertThat(reported).hasSize(1);
        assertThat(reported.get(0)).isInstanceOf(IOException.class);
        assertThat(drops.get()).as("the answer's connection, so that the client sees it short").isEqualTo(1);
        assertThat(aborts.get()).isEqualTo(1);
        assertThat(content.closed).isTrue();
    }

    @Test
    void a_store_that_ends_the_bytes_short_of_their_announced_number_is_reported_once_and_the_answer_dropped()
            throws IOException {
        Watched content = new Watched(new ByteArrayInputStream(new byte[10]));

        delivery(content, 11).write(new ByteArrayOutputStream());

        assertThat(reported).hasSize(1);
        assertThat(drops.get()).isEqualTo(1);
        assertThat(content.closed).isTrue();
    }

    @Test
    void a_client_that_goes_away_is_not_reported_and_the_connection_to_the_store_is_dropped() throws IOException {
        Watched content = new Watched(new ByteArrayInputStream(new byte[2 * BUFFER]));
        OutputStream gone = new OutputStream() {
            @Override
            public void write(int b) throws IOException {
                throw new IOException("probe: the client went away");
            }

            @Override
            public void write(byte[] buffer, int offset, int length) throws IOException {
                throw new IOException("probe: the client went away");
            }
        };

        delivery(content, 2 * BUFFER).write(gone);

        assertThat(reported).as("no failure of the service").isEmpty();
        assertThat(aborts.get()).isEqualTo(1);
        assertThat(content.closed).isTrue();
        assertThat(content.reads).as("nothing more is read from the store").isEqualTo(1);
    }

    @Test
    void an_unchecked_failure_of_the_read_is_reported_once_and_both_connections_are_dropped() throws IOException {
        Watched content = new Watched(new InputStream() {
            @Override
            public int read() {
                return 0;
            }

            @Override
            public int read(byte[] buffer, int offset, int length) {
                throw new java.io.UncheckedIOException(new IOException("probe: the connection broke"));
            }
        });

        delivery(content, 10).write(new ByteArrayOutputStream());

        assertThat(reported).hasSize(1);
        assertThat(drops.get()).isEqualTo(1);
        assertThat(aborts.get()).isEqualTo(1);
        assertThat(content.closed).isTrue();
    }

    @Test
    void the_bytes_are_closed_also_where_dropping_the_connection_to_the_store_fails() {
        Watched content = new Watched(new ByteArrayInputStream(new byte[10]));
        ExportDelivery failing = new ExportDelivery(new ExportObject(PART, content, 10, () -> {
            throw new IllegalStateException("probe: the abort failed");
        }), drops::incrementAndGet, reported::add);
        OutputStream gone = new OutputStream() {
            @Override
            public void write(int b) throws IOException {
                throw new IOException("probe: the client went away");
            }
        };

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> failing.write(gone))
            .isInstanceOf(IllegalStateException.class);
        assertThat(content.closed).isTrue();
    }

    @Test
    void the_buffer_is_sixty_four_kibibytes() {
        assertThat(ExportDelivery.BUFFER).isEqualTo(65_536);
    }

    private ExportDelivery delivery(InputStream content, long size) {
        return new ExportDelivery(new ExportObject(PART, content, size, aborts::incrementAndGet),
            drops::incrementAndGet, reported::add);
    }

    /** A stream that notes the largest read asked of it, how often it was read, and whether it was closed. */
    private static final class Watched extends InputStream {

        private final InputStream delegate;
        private int largestAsked;
        private int reads;
        private boolean closed;

        Watched(InputStream delegate) {
            this.delegate = delegate;
        }

        @Override
        public int read() throws IOException {
            reads++;
            return delegate.read();
        }

        @Override
        public int read(byte[] buffer, int offset, int length) throws IOException {
            reads++;
            largestAsked = Math.max(largestAsked, length);
            return delegate.read(buffer, offset, length);
        }

        @Override
        public void close() throws IOException {
            closed = true;
            delegate.close();
        }
    }
}
