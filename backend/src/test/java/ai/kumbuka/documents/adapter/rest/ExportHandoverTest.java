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
import java.io.IOException;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The meeting of the end of the request of a fetch and the copy of its
 * object (REA-0001 S13): an end of the request before the copy is handed
 * over releases it at the handover, an end after the handover releases it
 * then, and the bytes of the store are released exactly once whatever the
 * order and however often the end arrives.
 */
class ExportHandoverTest {

    private final AtomicInteger aborts = new AtomicInteger();
    private final AtomicInteger closes = new AtomicInteger();

    @Test
    void an_end_of_the_request_before_the_handover_releases_the_copy_once_at_the_handover() {
        ExportHandover handover = new ExportHandover();
        ExportDelivery copy = copy();

        handover.ended();
        assertThat(closes.get()).as("nothing handed over yet").isZero();
        handover.hand(copy);

        assertThat(aborts.get()).isEqualTo(1);
        assertThat(closes.get()).isEqualTo(1);
    }

    @Test
    void an_end_of_the_request_after_the_handover_releases_the_copy_once() {
        ExportHandover handover = new ExportHandover();
        ExportDelivery copy = copy();

        handover.hand(copy);
        assertThat(closes.get()).as("the request goes on").isZero();
        handover.ended();
        handover.ended();

        assertThat(aborts.get()).isEqualTo(1);
        assertThat(closes.get()).isEqualTo(1);
    }

    @Test
    void two_ends_before_the_handover_and_a_release_of_the_copy_besides_release_it_once() {
        ExportHandover handover = new ExportHandover();
        ExportDelivery copy = copy();

        handover.ended();
        handover.ended();
        handover.hand(copy);
        copy.release();

        assertThat(aborts.get()).isEqualTo(1);
        assertThat(closes.get()).isEqualTo(1);
    }

    /** A copy of an object of ten bytes, its first block read, whose drops and closes are counted. */
    private ExportDelivery copy() {
        ByteArrayInputStream bytes = new ByteArrayInputStream(new byte[10]) {
            @Override
            public void close() throws IOException {
                closes.incrementAndGet();
                super.close();
            }
        };
        return ExportDelivery.opened(new ExportObject(ExportFile.parse("part-1.zip").orElseThrow(), bytes, 10,
            aborts::incrementAndGet), () -> { }, failure -> { });
    }
}
