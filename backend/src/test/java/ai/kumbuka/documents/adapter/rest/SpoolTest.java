/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.adapter.rest;

import ai.kumbuka.documents.adapter.payload.AttachmentForm;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.util.Arrays;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The spooling of an upload: the bytes land in a temporary file, their
 * SHA-256 is computed on the way (the digest of {@code abc} from FIPS 180-2,
 * appendix B.1), their first bytes are kept, beyond the bound nothing more is
 * written while the rest of the body is read, and a body that fails while it
 * is read leaves no file behind.
 */
class SpoolTest {

    @Test
    void the_bytes_are_spooled_into_a_file_and_hashed_on_the_way() throws IOException {
        AttachmentForm.Spooled spooled = Spool.read(new ByteArrayInputStream("abc".getBytes(StandardCharsets.US_ASCII)),
            10);
        try {
            assertThat(spooled.sha256()).isEqualTo("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
            assertThat(spooled.size()).isEqualTo(3);
            assertThat(spooled.head()).containsExactly('a', 'b', 'c');
            assertThat(spooled.oversize()).isFalse();
            assertThat(Files.readAllBytes(spooled.file())).containsExactly('a', 'b', 'c');
            assertThat(Files.getPosixFilePermissions(spooled.file())).as("readable and writable by the owner alone")
                .containsExactlyInAnyOrder(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE);
        } finally {
            Files.deleteIfExists(spooled.file());
        }
    }

    @Test
    void a_body_beyond_the_bound_is_read_to_its_end_and_written_no_further() throws IOException {
        byte[] body = new byte[200_000];
        Arrays.fill(body, (byte) 7);
        ByteArrayInputStream sent = new ByteArrayInputStream(body);

        AttachmentForm.Spooled spooled = Spool.read(sent, 100_000);
        try {
            assertThat(spooled.oversize()).isTrue();
            assertThat(Files.size(spooled.file())).as("nothing beyond the bound is written").isLessThanOrEqualTo(100_000);
            assertThat(sent.available()).as("the rest of the body is read").isZero();
            assertThat(spooled.head()).hasSize(256);
        } finally {
            Files.deleteIfExists(spooled.file());
        }
    }

    @Test
    void exactly_the_bound_is_no_oversize_and_an_empty_body_is_none() throws IOException {
        AttachmentForm.Spooled bound = Spool.read(new ByteArrayInputStream(new byte[70_000]), 70_000);
        AttachmentForm.Spooled empty = Spool.read(new ByteArrayInputStream(new byte[0]), 70_000);
        try {
            assertThat(bound.oversize()).isFalse();
            assertThat(bound.size()).isEqualTo(70_000);
            assertThat(empty.size()).isZero();
            assertThat(empty.sha256()).as("the digest of no byte")
                .isEqualTo("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855");
        } finally {
            Files.deleteIfExists(bound.file());
            Files.deleteIfExists(empty.file());
        }
    }

    @Test
    void a_body_that_fails_while_it_is_read_leaves_no_file() throws IOException {
        Path temporary = Path.of(System.getProperty("java.io.tmpdir"));
        long before = spoolFiles(temporary);
        InputStream failing = new InputStream() {
            private int sent;

            @Override
            public int read() throws IOException {
                if (sent++ > 5) {
                    throw new IOException("the caller went away");
                }
                return 'x';
            }
        };

        assertThatThrownBy(() -> Spool.read(failing, 100)).isInstanceOf(IOException.class);
        assertThat(spoolFiles(temporary)).isEqualTo(before);
    }

    private static long spoolFiles(Path directory) throws IOException {
        try (Stream<Path> files = Files.list(directory)) {
            return files.filter(file -> file.getFileName().toString().startsWith("documents-attachment-")).count();
        }
    }
}
