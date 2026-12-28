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
import java.util.Optional;

/**
 * A section as a query of the target {@code section} shows it (REA-0001 S8;
 * the concept of the documents, section 6, "The query surface", and section
 * 7, "The hit and the answer"), outside the transaction (C1.5): the members
 * of {@code fields} its selection chose ({@link Choice.Chosen}), in the order
 * of {@link SectionMember}, each with the value of the complete object --
 * the members a read with {@code include=meta} shows for it, by the one
 * mapping of {@link SectionView#fields}, with four differences: no
 * {@code derived}; {@code tokens_estimated}, the estimate of its size by the
 * rule of the outline ({@link OutlineTotals#estimate}); the state of its
 * machine-maintained summary under {@value SummaryState#MEMBER}; and
 * {@code document}, the title and the purpose of its document --, and the
 * names of the members its selection left out, which its answer carries
 * under {@code omitted} beside {@code fields}. Its size is the one the store
 * counted; its body is never read.
 *
 * @param scope       the slug of the scope its document lies in
 * @param folder      the folder of its document
 * @param document    the slug of its document
 * @param slug        its slug
 * @param createdAt   when it was laid down, at the microsecond, which the cursor of the next page carries
 * @param fields      the content of {@code fields}, in its order
 * @param token       its conflict token, as the answer carries it
 * @param omitted     the names of the members its selection left out, in the order of {@link SectionMember}
 *                    ({@link Choice.Chosen#omitted}); empty where it left out none
 * @param expanded    what the expansion of the query found from it ({@link Expanded}); empty without
 *                    {@code expand}, and on the last level of an expansion
 */
public record SectionHit(String scope, String folder, String document, String slug, Instant createdAt,
                         Map<String, Object> fields, String token, List<String> omitted,
                         Optional<Expanded> expanded) implements Hit {

    public SectionHit {
        fields = Collections.unmodifiableMap(new LinkedHashMap<>(fields));
        omitted = List.copyOf(omitted);
    }

    /**
     * The section of {@code row} in {@code scope} as a query at {@code now},
     * the time of the service clock at the call, shows it under
     * {@code chosen}: the availability as {@link Availability} computes it at
     * that time, the existence {@code trashed} where its document lies in the
     * trash (REA-0001 A5), with the tokens attached to the section itself,
     * {@code tags}, in any order, and the state of its machine-maintained
     * summary, {@code summaryState}, each read for the page only where the
     * selection chose it.
     */
    static SectionHit of(String scope, ListedSection row, List<String> tags, Optional<String> summaryState,
                         Instant now, Choice.Chosen chosen) {
        SectionView view = new SectionView(scope, row.folder(), row.document(), row.slug(), row.id(), row.title(), "",
            row.size(), row.ordinal(), row.languageEffective(),
            Availability.at(row.availability(), row.validUntil(), now), row.validFrom().map(SectionHit::micros),
            row.validUntil().map(SectionHit::micros), row.guarded(),
            Document.TRASHED.equals(row.documentExistence()) ? Document.TRASHED : row.existence(), row.version(),
            micros(row.createdAt()), micros(row.updatedAt()), row.creator(), row.contributor(),
            micros(row.conflictToken()), TagAttachment.inByteOrder(tags), List.of(), Optional.empty());
        Map<String, Object> complete = view.fields(false);
        complete.put(SectionMember.TOKENS_ESTIMATED.member(), OutlineTotals.estimate(row.size()));
        summaryState.ifPresent(state -> complete.put(SummaryState.MEMBER, state));
        Map<String, Object> document = new LinkedHashMap<>();
        document.put("title", row.documentTitle());
        document.put("purpose", row.documentPurpose());
        complete.put(SectionMember.DOCUMENT.member(), document);
        return new SectionHit(scope, row.folder(), row.document(), row.slug(), micros(row.createdAt()),
            chosen.shown(complete), view.token(), chosen.omitted(), Optional.empty());
    }

    @Override
    public DocumentPath path() {
        return new DocumentPath(folder, document, Optional.of(slug));
    }

    @Override
    public SectionHit with(Expanded found) {
        return new SectionHit(scope, folder, document, slug, createdAt, fields, token, omitted, Optional.of(found));
    }

    private static Instant micros(Instant instant) {
        return instant.truncatedTo(ChronoUnit.MICROS);
    }
}
