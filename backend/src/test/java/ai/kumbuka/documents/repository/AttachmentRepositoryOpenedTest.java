/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.repository;

import org.junit.jupiter.api.Test;
import software.amazon.awssdk.core.ResponseInputStream;
import software.amazon.awssdk.http.AbortableInputStream;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * An object the store answered for the fetch of an archive (REA-0001 S13):
 * with its number of bytes it is opened as it stands, nothing dropped and
 * nothing closed; without one the connection is dropped once and the bytes
 * closed, and the opening fails. The bytes are closed twice: the drop of the
 * SDK closes them itself (with the close of the repository taken out, this
 * test counts one close, observed when it was written), and the repository
 * closes them after the drop.
 */
class AttachmentRepositoryOpenedTest {

    private final AtomicInteger aborts = new AtomicInteger();
    private final AtomicInteger closes = new AtomicInteger();

    @Test
    void an_answer_without_its_number_of_bytes_is_dropped_and_closed_and_the_opening_fails() {
        ResponseInputStream<GetObjectResponse> stream = stream(GetObjectResponse.builder().build());

        assertThatThrownBy(() -> AttachmentRepository.opened(stream)).isInstanceOf(IllegalStateException.class);

        assertThat(aborts.get()).as("the connection dropped").isEqualTo(1);
        assertThat(closes.get()).as("the bytes closed: by the drop, which closes them itself in the SDK, and by "
            + "the close after it").isEqualTo(2);
    }

    @Test
    void an_answer_with_its_number_of_bytes_is_opened_as_it_stands() {
        ResponseInputStream<GetObjectResponse> stream = stream(GetObjectResponse.builder().contentLength(5L).build());

        AttachmentRepository.Opened opened = AttachmentRepository.opened(stream);

        assertThat(opened.size()).isEqualTo(5);
        assertThat(opened.content()).isSameAs(stream);
        assertThat(aborts.get()).isZero();
        assertThat(closes.get()).isZero();
    }

    /** An answer of the store carrying {@code response}, whose drops and closes are counted. */
    private ResponseInputStream<GetObjectResponse> stream(GetObjectResponse response) {
        ByteArrayInputStream bytes = new ByteArrayInputStream("probe".getBytes(java.nio.charset.StandardCharsets.US_ASCII)) {
            @Override
            public void close() throws IOException {
                closes.incrementAndGet();
                super.close();
            }
        };
        return new ResponseInputStream<>(response, AbortableInputStream.create(bytes, aborts::incrementAndGet));
    }
}
