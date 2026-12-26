/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.repository;

import ai.kumbuka.documents.domain.AttachmentLocation;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import software.amazon.awssdk.core.exception.ApiCallTimeoutException;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.locks.LockSupport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

/**
 * The requests of the archive of an export are bounded in their whole
 * duration (REA-0001 S13), against a local socket the test opens instead of a
 * store: one that accepts and never answers, and one that answers a byte every
 * half second, which the socket timeout of 60 seconds never ends. A put bounded
 * by one second answers {@code OVERDUE} within ten seconds, a delete bounded so
 * fails within ten seconds, and a bound that is not positive sends nothing; a
 * bound below one millisecond -- 999 microseconds, one nanosecond -- sends no
 * put, no delete and no request of a bucket either, each under a deadline of
 * the test's own, since the SDK would send it unbounded; a put of 32 MiB that
 * the store never reads is cut off at two seconds under a deadline of 30; and
 * the laying down of a bucket is cut off at its bound like a put. The
 * opening of an object of an archive for its fetch and the listing of the
 * deletion are cut off at their bound alike and send nothing below one
 * millisecond, failing instead; and an object whose store answered within the
 * bound of one second is read to its end past it, five bytes one every 600
 * milliseconds.
 */
class AttachmentRepositoryBoundTest {

    private static final Duration BOUND = Duration.ofSeconds(1);
    private static final long WITHIN_MILLIS = 10_000;

    private final ExecutorService serving = Executors.newCachedThreadPool();
    private final List<Socket> accepted = new ArrayList<>();
    private ServerSocket server;
    private Path file;

    @AfterEach
    void close() throws IOException {
        serving.shutdownNow();
        for (Socket socket : accepted) {
            socket.close();
        }
        if (server != null) {
            server.close();
        }
        if (file != null) {
            Files.deleteIfExists(file);
        }
    }

    @Test
    void a_put_to_a_store_that_accepts_and_never_answers_is_cut_off_at_its_bound() throws IOException {
        AttachmentRepository store = store(false);

        long started = System.nanoTime();
        AttachmentRepository.Bounded answered = store.put(location(), file(), sha256(), "application/zip", BOUND);
        long took = (System.nanoTime() - started) / 1_000_000;

        assertThat(answered).isEqualTo(AttachmentRepository.Bounded.OVERDUE);
        assertThat(took).as("cut off at one second, not at the socket timeout of 60").isLessThan(WITHIN_MILLIS);
    }

    @Test
    void a_put_to_a_store_that_answers_a_byte_every_half_second_is_cut_off_at_its_bound() throws IOException {
        AttachmentRepository store = store(true);

        long started = System.nanoTime();
        AttachmentRepository.Bounded answered = store.put(location(), file(), sha256(), "application/zip", BOUND);
        long took = (System.nanoTime() - started) / 1_000_000;

        assertThat(answered).isEqualTo(AttachmentRepository.Bounded.OVERDUE);
        assertThat(took).isLessThan(WITHIN_MILLIS);
    }

    @Test
    void a_delete_from_a_store_that_accepts_and_never_answers_fails_at_its_bound() throws IOException {
        AttachmentRepository store = store(false);

        long started = System.nanoTime();
        assertThatThrownBy(() -> store.delete(location(), BOUND)).isInstanceOf(ApiCallTimeoutException.class);
        long took = (System.nanoTime() - started) / 1_000_000;

        assertThat(took).isLessThan(WITHIN_MILLIS);
    }

    @Test
    void a_put_whose_upload_stalls_because_the_store_never_reads_is_cut_off_at_its_bound(@TempDir Path directory)
            throws IOException {
        AttachmentRepository store = store(false);
        Path large = directory.resolve("large.zip");
        try (OutputStream out = Files.newOutputStream(large)) {
            byte[] block = new byte[1024 * 1024];
            for (int n = 0; n < 32; n++) {
                out.write(block);
            }
        }

        AttachmentRepository.Bounded answered = assertTimeoutPreemptively(Duration.ofSeconds(30),
            () -> store.put(location(), large, sha256(), "application/zip", Duration.ofSeconds(2)),
            "32 MiB that the store never reads, cut off at two seconds, not left writing");

        assertThat(answered).isEqualTo(AttachmentRepository.Bounded.OVERDUE);
    }

    @Test
    void a_bound_that_is_not_positive_sends_no_request() throws IOException {
        AttachmentRepository store = store(false);

        assertThat(store.put(location(), file(), sha256(), "application/zip", Duration.ZERO))
            .isEqualTo(AttachmentRepository.Bounded.OVERDUE);
        store.delete(location(), Duration.ofMillis(-1));

        assertThat(accepted).as("no connection was opened").isEmpty();
    }

    @Test
    void a_bound_below_one_millisecond_sends_no_put_and_no_delete() throws IOException {
        AttachmentRepository store = store(false);
        Path bytes = file();

        for (Duration below : List.of(Duration.ofNanos(999_000), Duration.ofNanos(1))) {
            assertThat(assertTimeoutPreemptively(Duration.ofSeconds(10),
                () -> store.put(location(), bytes, sha256(), "application/zip", below),
                "a put bounded by " + below + " is not sent unbounded"))
                .as(below.toString()).isEqualTo(AttachmentRepository.Bounded.OVERDUE);
            assertTimeoutPreemptively(Duration.ofSeconds(10), () -> store.delete(location(), below),
                "a delete bounded by " + below + " is not sent unbounded");
        }

        assertThat(accepted).as("no connection was opened").isEmpty();
    }

    @Test
    void a_bucket_laid_down_at_a_store_that_accepts_and_never_answers_is_cut_off_at_its_bound() throws IOException {
        AttachmentRepository store = store(false);

        long started = System.nanoTime();
        AttachmentRepository.Bounded answered = assertTimeoutPreemptively(Duration.ofSeconds(30),
            () -> store.createBucket("probe-bucket", BOUND));
        long took = (System.nanoTime() - started) / 1_000_000;

        assertThat(answered).isEqualTo(AttachmentRepository.Bounded.OVERDUE);
        assertThat(took).isLessThan(WITHIN_MILLIS);
    }

    @Test
    void a_bucket_bound_below_one_millisecond_sends_no_request() throws IOException {
        AttachmentRepository store = store(false);

        for (Duration below : List.of(Duration.ofNanos(999_000), Duration.ofNanos(1), Duration.ZERO)) {
            assertThat(assertTimeoutPreemptively(Duration.ofSeconds(10),
                () -> store.createBucket("probe-bucket", below), "a bucket bounded by " + below + " is not asked"))
                .as(below.toString()).isEqualTo(AttachmentRepository.Bounded.OVERDUE);
        }

        assertThat(accepted).as("no connection was opened").isEmpty();
    }

    @Test
    void the_opening_of_an_object_at_a_store_that_accepts_and_never_answers_fails_at_its_bound() throws IOException {
        AttachmentRepository store = store(false);

        long started = System.nanoTime();
        assertThatThrownBy(() -> assertTimeoutPreemptively(Duration.ofSeconds(30),
            () -> store.open(location(), BOUND))).isInstanceOf(ApiCallTimeoutException.class);
        long took = (System.nanoTime() - started) / 1_000_000;

        assertThat(took).as("cut off at one second, not at the socket timeout of 60").isLessThan(WITHIN_MILLIS);
    }

    @Test
    void an_object_whose_store_answered_in_time_is_read_to_its_end_past_the_bound_of_its_opening() throws Exception {
        AttachmentRepository store = slowBody();

        AttachmentRepository.Opened opened = store.open(location(), BOUND).orElseThrow();
        byte[] read;
        try (InputStream content = opened.content()) {
            read = assertTimeoutPreemptively(Duration.ofSeconds(30), () -> content.readAllBytes());
        }

        assertThat(opened.size()).isEqualTo(5);
        assertThat(new String(read, StandardCharsets.US_ASCII)).as("five bytes over two and a half seconds, "
            + "past the bound of one second that held until the store answered").isEqualTo("probe");
    }

    @Test
    void a_listing_at_a_store_that_accepts_and_never_answers_fails_at_its_bound() throws IOException {
        AttachmentRepository store = store(false);

        long started = System.nanoTime();
        assertThatThrownBy(() -> assertTimeoutPreemptively(Duration.ofSeconds(30),
            () -> store.list("probe-bucket", "export/", java.util.Optional.empty(), BOUND)))
            .isInstanceOf(ApiCallTimeoutException.class);
        long took = (System.nanoTime() - started) / 1_000_000;

        assertThat(took).isLessThan(WITHIN_MILLIS);
    }

    @Test
    void a_listing_or_an_opening_bound_below_one_millisecond_sends_no_request_and_fails() throws IOException {
        AttachmentRepository store = store(false);

        for (Duration below : List.of(Duration.ofNanos(999_000), Duration.ofNanos(1), Duration.ZERO)) {
            assertThatThrownBy(() -> assertTimeoutPreemptively(Duration.ofSeconds(10),
                () -> store.list("probe-bucket", "export/", java.util.Optional.empty(), below)))
                .as("a listing bounded by " + below + " is taken for no absent bucket")
                .isInstanceOf(ApiCallTimeoutException.class);
            assertThatThrownBy(() -> assertTimeoutPreemptively(Duration.ofSeconds(10),
                () -> store.open(location(), below)))
                .as(below.toString()).isInstanceOf(ApiCallTimeoutException.class);
        }

        assertThat(accepted).as("no connection was opened").isEmpty();
    }

    /**
     * A repository against a local socket that answers every request at once
     * with the head of an object of five bytes, and then its bytes one every
     * 600 milliseconds.
     */
    private AttachmentRepository slowBody() throws IOException {
        server = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        serving.submit(() -> {
            while (!server.isClosed()) {
                Socket socket = server.accept();
                synchronized (accepted) {
                    accepted.add(socket);
                }
                serving.submit(() -> slowly(socket));
            }
            return null;
        });
        return repository(URI.create("http://127.0.0.1:" + server.getLocalPort()));
    }

    /** Reads what comes, answers the head of an object of five bytes and then its bytes one every 600 ms. */
    private static void slowly(Socket socket) {
        try (InputStream in = socket.getInputStream(); OutputStream out = socket.getOutputStream()) {
            in.read(new byte[8192]);
            out.write(("HTTP/1.1 200 OK\r\nContent-Type: application/zip\r\nContent-Length: 5\r\n\r\n")
                .getBytes(StandardCharsets.US_ASCII));
            out.flush();
            for (byte b : "probe".getBytes(StandardCharsets.US_ASCII)) {
                LockSupport.parkNanos(Duration.ofMillis(600).toNanos());
                out.write(b);
                out.flush();
            }
            in.read(new byte[8192]);
        } catch (IOException ended) {
            // The socket was closed by the test or the client: the answer ends.
        }
    }

    /** A repository against a local socket that never answers, or that answers a byte every half second. */
    private AttachmentRepository store(boolean dripping) throws IOException {
        server = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        serving.submit(() -> {
            while (!server.isClosed()) {
                Socket socket = server.accept();
                synchronized (accepted) {
                    accepted.add(socket);
                }
                if (dripping) {
                    serving.submit(() -> drip(socket));
                }
            }
            return null;
        });
        return repository(URI.create("http://127.0.0.1:" + server.getLocalPort()));
    }

    /** A repository against {@code endpoint}. */
    private static AttachmentRepository repository(URI endpoint) {
        return new AttachmentRepository(new StoreSettings() {
            @Override
            public URI endpoint() {
                return endpoint;
            }

            @Override
            public String region() {
                return "us-east-1";
            }

            @Override
            public String accessKey() {
                return "probe";
            }

            @Override
            public String secretKey() {
                return "probe-secret";
            }

            @Override
            public String readUrl() {
                return endpoint.toString();
            }
        });
    }

    /** Reads what comes and answers the head of a response a byte every half second, never ending it. */
    private static void drip(Socket socket) {
        try (InputStream in = socket.getInputStream(); OutputStream out = socket.getOutputStream()) {
            in.read(new byte[8192]);
            byte[] head = "HTTP/1.1 200 OK\r\nContent-Length: 1000000\r\n\r\n".getBytes(StandardCharsets.US_ASCII);
            for (int n = 0; !socket.isClosed() && !Thread.currentThread().isInterrupted(); n++) {
                out.write(n < head.length ? head[n] : 'x');
                out.flush();
                LockSupport.parkNanos(Duration.ofMillis(500).toNanos());
            }
        } catch (IOException ended) {
            // The socket was closed by the test or the client: the drip ends.
        }
    }

    private Path file() throws IOException {
        file = Files.createTempFile("kumbuka-bound-", ".zip");
        Files.writeString(file, "probe");
        return file;
    }

    private static AttachmentLocation location() {
        return AttachmentLocation.export(UUID.fromString("00000000-0000-4000-8000-000000000010"),
            UUID.fromString("0b1c2d3e-4f50-4617-8899-aabbccddeeff"), "part-1.zip");
    }

    /** The Base64 SHA-256 of the five bytes "probe". */
    private static String sha256() {
        return "upxzbxnn9gt/Z2StsLeQjAorOU4JtsCYY1KMfyvIYJU=";
    }
}
