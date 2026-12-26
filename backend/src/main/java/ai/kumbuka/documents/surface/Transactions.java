/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.surface;

import io.quarkus.narayana.jta.QuarkusTransaction;

import java.util.function.Supplier;

/**
 * A transaction of its own around one step of the surface that no request
 * transaction carries: the start of an export, which hands its job to the run
 * only once it has committed, and every step of the run in the background
 * (C1.4: the transaction opens in the surface). A step that throws rolls its
 * transaction back, and the exception reaches the caller as it was thrown
 * where it is unchecked.
 */
class Transactions {

    /** Runs {@code work} in a new transaction, committed where it returns. */
    <T> T inOne(Supplier<T> work) {
        return QuarkusTransaction.requiringNew().call(work::get);
    }
}
