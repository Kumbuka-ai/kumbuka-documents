/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.surface;

import java.util.UUID;

/**
 * The one place an unexpected failure is reported (C8.3): it mints the
 * reference the caller is told to report, and logs the failure with it once,
 * at ERROR, with the class names of its causes and never the exception.
 */
public final class UnexpectedFailures {

    private UnexpectedFailures() {
    }

    /** Logs {@code failure} under a fresh reference, and answers the reference. */
    public static PlatformLog.FailureReference report(Throwable failure) {
        PlatformLog.FailureReference reference = PlatformLog.FailureReference.of(UUID.randomUUID());
        PlatformLog.unexpected(reference, PlatformLog.FailureCause.of(failure));
        return reference;
    }
}
