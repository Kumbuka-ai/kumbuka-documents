/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.adapter.rest;

import org.jspecify.annotations.Nullable;

/**
 * Where the end of the request of a fetch (REA-0001 S13) meets the copy of
 * its object: registered at the request before the object is opened in the
 * store, so that an end of the request that comes before the copy is handed
 * over is not lost. Whichever comes second releases the bytes of the store:
 * the end of the request, where the copy was handed over already; the
 * handover, where the request ended already. The release itself runs once
 * ({@link ExportDelivery#release}), whoever calls it.
 */
final class ExportHandover {

    private @Nullable ExportDelivery delivery;
    private boolean ended;

    /** The request ended -- its answer written, or its connection closed: the copy handed over is released. */
    void ended() {
        ExportDelivery handed;
        synchronized (this) {
            ended = true;
            handed = delivery;
        }
        if (handed != null) {
            handed.release();
        }
    }

    /** Hands over {@code copy}; where the request ended already, it is released at once. */
    void hand(ExportDelivery copy) {
        boolean late;
        synchronized (this) {
            delivery = copy;
            late = ended;
        }
        if (late) {
            copy.release();
        }
    }
}
