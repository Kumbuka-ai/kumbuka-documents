/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A section as a query of the target {@code section} shows it (REA-0001 S8;
 * the concept of the documents, section 6, "The query surface"), outside the
 * transaction (C1.5): the members of {@code fields} a read with
 * {@code include=meta} shows for it, by the one mapping of
 * {@link SectionView#fields}, with three differences -- no {@code derived},
 * the state of its machine-maintained summary under
 * {@value SummaryState#MEMBER}, and {@code document}, the title and the
 * purpose of its document. Its size is the one the store counted; its body is
 * never read.
 *
 * @param scope       the slug of the scope its document lies in
 * @param folder      the folder of its document
 * @param document    the slug of its document
 * @param slug        its slug
 * @param createdAt   when it was laid down, at the microsecond, which the cursor of the next page carries
 * @param fields      the content of {@code fields}, in its order
 * @param token       its conflict token, as the answer carries it
 */
public record SectionHit(String scope, String folder, String document, String slug, Instant createdAt,
                         Map<String, Object> fields, String token) {

    public SectionHit {
        fields = Collections.unmodifiableMap(new LinkedHashMap<>(fields));
    }

    /**
     * The section of {@code row} in {@code scope} as a query at {@code now},
     * the time of the service clock at the call, shows it: the availability
     * as {@link Availability} computes it at that time, the existence
     * {@code trashed} where its document lies in the trash (REA-0001 A5),
     * with the tokens attached to the section itself, {@code tags}, in any
     * order, and the state of its machine-maintained summary,
     * {@code summaryState}.
     */
    static SectionHit of(String scope, ListedSection row, List<String> tags, String summaryState, Instant now) {
        SectionView view = new SectionView(scope, row.folder(), row.document(), row.slug(), row.id(), row.title(), "",
            row.size(), row.ordinal(), row.languageEffective(),
            Availability.at(row.availability(), row.validUntil(), now), row.validFrom().map(SectionHit::micros),
            row.validUntil().map(SectionHit::micros), row.guarded(),
            Document.TRASHED.equals(row.documentExistence()) ? Document.TRASHED : row.existence(), row.version(),
            micros(row.createdAt()), micros(row.updatedAt()), micros(row.conflictToken()),
            TagAttachment.inByteOrder(tags), List.of());
        Map<String, Object> fields = view.fields(false);
        fields.put(SummaryState.MEMBER, summaryState);
        Map<String, Object> document = new LinkedHashMap<>();
        document.put("title", row.documentTitle());
        document.put("purpose", row.documentPurpose());
        fields.put("document", document);
        return new SectionHit(scope, row.folder(), row.document(), row.slug(), micros(row.createdAt()), fields,
            view.token());
    }

    private static Instant micros(Instant instant) {
        return instant.truncatedTo(ChronoUnit.MICROS);
    }
}
