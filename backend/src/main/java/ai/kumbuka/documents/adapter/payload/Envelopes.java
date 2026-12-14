/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.adapter.payload;

import ai.kumbuka.documents.domain.DocumentsException;
import ai.kumbuka.documents.surface.PlatformLog;
import ai.kumbuka.documents.surface.RefusalCode;
import ai.kumbuka.documents.surface.RefusalTexts;
import ai.kumbuka.documents.surface.SurfaceException;
import ai.kumbuka.documents.surface.UnexpectedFailures;
import jakarta.enterprise.context.ApplicationScoped;

import java.util.List;
import java.util.Optional;

/**
 * The envelopes of the refusals (C8.4), once for both adapters, which map a
 * refusal at the outermost edge and nowhere else (C8.2). {@code NOT_FOUND}
 * carries no {@code data} and is the same for every cause (C8.4); an
 * unexpected failure is reported by {@code UnexpectedFailures}, which mints
 * its reference (C8.3).
 *
 * <p>The service carries no call on an object yet, so no refusal falls after a
 * route stands and none names {@code attempted} (C6.2), and no domain refusal
 * carries an object; both arrive with the calls of the first object.
 */
@ApplicationScoped
public class Envelopes {

    private final RefusalTexts texts;

    public Envelopes(RefusalTexts texts) {
        this.texts = texts;
    }

    /** The envelope of a refusal of grammar or transport. */
    public RefusalPayload of(SurfaceException refused) {
        return envelope(refused.code(), Optional.of(new RefusalDataPayload(emptyAsAbsent(refused.offenders()),
            emptyAsAbsent(refused.accepts()), Optional.empty())));
    }

    /** The envelope of a domain refusal. */
    public RefusalPayload of(DocumentsException refused) {
        RefusalCode code = RefusalCode.of(refused.reason());
        return code == RefusalCode.NOT_FOUND ? notFound() : envelope(code, Optional.empty());
    }

    /** The envelope of {@code NOT_FOUND}: the same for an absent, an invisible and an unroutable address. */
    public RefusalPayload notFound() {
        return envelope(RefusalCode.NOT_FOUND, Optional.empty());
    }

    /** The envelope of a failure nobody foresaw, reported under a fresh reference. */
    public RefusalPayload unexpected(Throwable failure) {
        String reference = UnexpectedFailures.report(failure).toString();
        return new RefusalPayload(RefusalCode.UNEXPECTED_FAILURE.name(),
            texts.message(RefusalCode.UNEXPECTED_FAILURE), Optional.of(new RefusalDataPayload(Optional.empty(),
                Optional.empty(), Optional.of(reference))));
    }

    private RefusalPayload envelope(RefusalCode code, Optional<RefusalDataPayload> data) {
        PlatformLog.refused(code);
        Optional<RefusalDataPayload> carried = code == RefusalCode.NOT_FOUND
            ? Optional.empty() : data.filter(members -> !members.empty());
        return new RefusalPayload(code.name(), texts.message(code), carried);
    }

    /** The names, where there are any: an empty list is an absent member (C7.4). */
    private static Optional<List<String>> emptyAsAbsent(List<String> names) {
        return names.isEmpty() ? Optional.empty() : Optional.of(names);
    }
}
