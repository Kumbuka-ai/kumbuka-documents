/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.surface;

import ai.kumbuka.documents.domain.DocumentsException;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.narayana.jta.TransactionExceptionResult;

import java.util.function.Supplier;

/**
 * A transaction of its own around one step of the surface that no request
 * transaction carries: the start of an export, which hands its job to the run
 * only once it has committed, the reading of a job before its fetch and the
 * steps of its deletion, which hold no transaction across a request to the
 * store, the creation, the withdrawal, the restore and the declaration of a folder
 * and the raise of a document, whose attributable line is written only once
 * they have committed, and every step
 * of the run in the background (C1.4: the transaction
 * opens in the surface). A step of {@link #inOne} that throws rolls its
 * transaction back; {@link #inOneKeepingRefusals} commits it where the step
 * ends with a refusal of the domain. The exception reaches the caller as it
 * was thrown where it is unchecked.
 */
class Transactions {

    /** Runs {@code work} in a new transaction, committed where it returns. */
    <T> T inOne(Supplier<T> work) {
        return QuarkusTransaction.requiringNew().call(work::get);
    }

    /**
     * Runs {@code work} in a new transaction, committed where it returns and
     * also where it ends with a refusal of the domain
     * ({@link DocumentsException}), which then reaches the caller: what the
     * work changed before it refused -- an overdue export job failed before a
     * fetch or a deletion refuses it -- stands. Every other exception rolls
     * the transaction back.
     */
    <T> T inOneKeepingRefusals(Supplier<T> work) {
        return QuarkusTransaction.requiringNew()
            .exceptionHandler(failure -> failure instanceof DocumentsException ? TransactionExceptionResult.COMMIT
                : TransactionExceptionResult.ROLLBACK)
            .call(work::get);
    }
}
