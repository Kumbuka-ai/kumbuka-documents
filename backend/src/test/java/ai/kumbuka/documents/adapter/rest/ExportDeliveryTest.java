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
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The body of the answer to the fetch of an object of an archive (REA-0001
 * S13): the first block read before the answer is built, a failure of that
 * read leaving as an exception for the edge to answer, nothing reported here
 * and the bytes released; the object copied through one buffer of 64 KiB --
 * no read asks the store for more --; a store that breaks off after the first
 * block reported once and the answer's connection dropped, the store's
 * connection dropped too; a client that goes away not reported, the store's
 * connection dropped, and the bytes closed also where dropping that
 * connection fails; and the bytes released exactly once, also where the
 * writer never runs and the release is asked twice, and a read that fails
 * because they were released meanwhile not reported. The buffer of 64 KiB is
 * the constant the service chose where the order asks for a fixed buffer,
 * restated here as a literal so that a change of it turns a test red.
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
        assertThat(content.closes).isEqualTo(1);
        assertThat(aborts.get()).as("read to its end, the connection to the store is not dropped").isZero();
        assertThat(reported).isEmpty();
        assertThat(drops.get()).isZero();
    }

    @Test
    void a_failure_of_the_first_read_leaves_before_the_answer_reports_nothing_and_releases_the_bytes() {
        for (RuntimeException unchecked : new RuntimeException[] {null,
                new UncheckedIOException(new IOException("probe: the connection broke"))}) {
            Watched content = new Watched(new InputStream() {
                @Override
                public int read() {
                    return 0;
                }

                @Override
                public int read(byte[] buffer, int offset, int length) throws IOException {
                    if (unchecked != null) {
                        throw unchecked;
                    }
                    throw new IOException("probe: the store went away before the first byte");
                }
            });

            assertThatThrownBy(() -> ExportDelivery.opened(new ExportObject(PART, content, 10, aborts::incrementAndGet),
                drops::incrementAndGet, reported::add)).isInstanceOf(UncheckedIOException.class);

            assertThat(content.closes).as("closed").isEqualTo(1);
        }
        assertThat(aborts.get()).as("the connection to the store dropped, each time").isEqualTo(2);
        assertThat(reported).as("the edge logs it, once, as it answers UNEXPECTED_FAILURE").isEmpty();
        assertThat(drops.get()).as("no answer was begun").isZero();
    }

    @Test
    void a_store_that_breaks_off_after_the_first_block_is_reported_once_and_both_connections_are_dropped()
            throws IOException {
        for (Exception failure : new Exception[] {new IOException("probe: the store went away"),
                new UncheckedIOException(new IOException("probe: the connection broke"))}) {
            reported.clear();
            drops.set(0);
            aborts.set(0);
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
                    if (failure instanceof IOException checked) {
                        throw checked;
                    }
                    throw (UncheckedIOException) failure;
                }
            });
            ByteArrayOutputStream answer = new ByteArrayOutputStream();

            delivery(content, 1000).write(answer);

            assertThat(answer.size()).as("what came before the failure, and no more").isEqualTo(10);
            assertThat(reported).containsExactly(failure);
            assertThat(drops.get()).as("the answer's connection, so that the client sees it short").isEqualTo(1);
            assertThat(aborts.get()).isEqualTo(1);
            assertThat(content.closes).isEqualTo(1);
        }
    }

    @Test
    void a_store_that_ends_the_bytes_short_of_their_announced_number_is_reported_once_and_the_answer_dropped()
            throws IOException {
        Watched content = new Watched(new ByteArrayInputStream(new byte[10]));

        delivery(content, 11).write(new ByteArrayOutputStream());

        assertThat(reported).hasSize(1);
        assertThat(drops.get()).isEqualTo(1);
        assertThat(aborts.get()).as("a short stream is a break-off: the connection to the store dropped").isEqualTo(1);
        assertThat(content.closes).isEqualTo(1);
    }

    @Test
    void an_immediate_end_of_an_object_announced_with_bytes_is_a_break_off_dropped_and_closed_once()
            throws IOException {
        Watched content = new Watched(new ByteArrayInputStream(new byte[0]));
        ByteArrayOutputStream answer = new ByteArrayOutputStream();

        delivery(content, 5).write(answer);

        assertThat(answer.size()).isZero();
        assertThat(reported).hasSize(1);
        assertThat(drops.get()).isEqualTo(1);
        assertThat(aborts.get()).isEqualTo(1);
        assertThat(content.closes).isEqualTo(1);
    }

    @Test
    void an_empty_object_announced_without_bytes_ends_closed_and_not_dropped() throws IOException {
        Watched content = new Watched(new ByteArrayInputStream(new byte[0]));

        delivery(content, 0).write(new ByteArrayOutputStream());

        assertThat(reported).isEmpty();
        assertThat(aborts.get()).isZero();
        assertThat(content.closes).isEqualTo(1);
    }

    @Test
    void any_other_unchecked_failure_of_the_first_read_releases_the_bytes_and_leaves_as_it_was_thrown() {
        IllegalStateException odd = new IllegalStateException("probe: an unforeseen failure of the store client");
        Watched content = new Watched(new InputStream() {
            @Override
            public int read() {
                return 0;
            }

            @Override
            public int read(byte[] buffer, int offset, int length) {
                throw odd;
            }
        });

        assertThatThrownBy(() -> ExportDelivery.opened(new ExportObject(PART, content, 10, aborts::incrementAndGet),
            drops::incrementAndGet, reported::add)).isSameAs(odd);

        assertThat(aborts.get()).isEqualTo(1);
        assertThat(content.closes).isEqualTo(1);
        assertThat(reported).isEmpty();
    }

    @Test
    void a_client_that_goes_away_is_not_reported_and_the_connection_to_the_store_is_dropped() throws IOException {
        Watched content = new Watched(new ByteArrayInputStream(new byte[2 * BUFFER]));

        delivery(content, 2 * BUFFER).write(gone());

        assertThat(reported).as("no failure of the service").isEmpty();
        assertThat(aborts.get()).isEqualTo(1);
        assertThat(content.closes).isEqualTo(1);
        assertThat(content.reads).as("nothing more is read from the store than the first block").isEqualTo(1);
    }

    @Test
    void the_bytes_are_closed_also_where_dropping_the_connection_to_the_store_fails() {
        Watched content = new Watched(new ByteArrayInputStream(new byte[10]));
        ExportDelivery failing = ExportDelivery.opened(new ExportObject(PART, content, 10, () -> {
            throw new IllegalStateException("probe: the abort failed");
        }), drops::incrementAndGet, reported::add);

        assertThatThrownBy(() -> failing.write(gone())).isInstanceOf(IllegalStateException.class);
        assertThat(content.closes).isEqualTo(1);
    }

    @Test
    void the_bytes_are_released_exactly_once_where_the_writer_never_runs() {
        Watched content = new Watched(new ByteArrayInputStream(new byte[10]));
        ExportDelivery delivery = delivery(content, 10);

        delivery.release();
        delivery.release();

        assertThat(aborts.get()).as("the connection to the store dropped once").isEqualTo(1);
        assertThat(content.closes).as("the bytes closed once").isEqualTo(1);
        assertThat(reported).isEmpty();
    }

    @Test
    void a_release_before_or_after_the_copy_releases_nothing_twice_and_reports_nothing() throws IOException {
        Watched released = new Watched(new ByteArrayInputStream(new byte[2 * BUFFER]));
        ExportDelivery early = delivery(released, 2 * BUFFER);
        early.release();
        early.write(new ByteArrayOutputStream());
        assertThat(released.closes).isEqualTo(1);
        assertThat(aborts.get()).isEqualTo(1);
        assertThat(reported).as("a read of bytes released meanwhile is no failure of the store").isEmpty();

        Watched copied = new Watched(new ByteArrayInputStream(new byte[10]));
        ExportDelivery late = delivery(copied, 10);
        late.write(new ByteArrayOutputStream());
        late.release();
        assertThat(copied.closes).isEqualTo(1);
        assertThat(aborts.get()).as("no drop after a copy read to its end").isEqualTo(1);
    }

    @Test
    void the_buffer_is_sixty_four_kibibytes() {
        assertThat(ExportDelivery.BUFFER).isEqualTo(65_536);
    }

    private ExportDelivery delivery(InputStream content, long size) {
        return ExportDelivery.opened(new ExportObject(PART, content, size, aborts::incrementAndGet),
            drops::incrementAndGet, reported::add);
    }

    /** An answer whose client went away: every write fails. */
    private static OutputStream gone() {
        return new OutputStream() {
            @Override
            public void write(int b) throws IOException {
                throw new IOException("probe: the client went away");
            }

            @Override
            public void write(byte[] buffer, int offset, int length) throws IOException {
                throw new IOException("probe: the client went away");
            }
        };
    }

    /** A stream that notes the largest read asked of it, how often it was read, and how often it was closed. */
    private static final class Watched extends InputStream {

        private final InputStream delegate;
        private int largestAsked;
        private int reads;
        private int closes;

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
            if (closes > 0) {
                throw new IOException("probe: the stream is closed");
            }
            reads++;
            largestAsked = Math.max(largestAsked, length);
            return delegate.read(buffer, offset, length);
        }

        @Override
        public void close() throws IOException {
            closes++;
            delegate.close();
        }
    }
}
