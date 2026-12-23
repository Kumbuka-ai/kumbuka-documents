/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * A document as a query of the target {@code document} shows it (REA-0001
 * S8; the concept of the documents, section 6, "The query surface", and
 * section 7, "The hit and the answer"), outside the transaction (C1.5): the
 * members of {@code fields} its selection chose ({@link Choice.Chosen}), in
 * the order of {@link DocumentMember}, each with the value of the complete
 * object -- the members a read with {@code include=meta} shows for it, by the
 * one mapping of {@link DocumentView#fields}, without {@code derived}, with
 * the state of its machine-maintained summary under
 * {@value SummaryState#MEMBER} and the sums over its sections under
 * {@code totals}, by the one rule of the outline ({@link OutlineTotals}) --,
 * and the names of the members its selection left out, which its answer
 * carries under {@code omitted} beside {@code fields}.
 *
 * @param scope     the slug of the scope the document lies in
 * @param folder    the folder it lies in
 * @param slug      its slug
 * @param createdAt when it was laid down, at the microsecond, which the cursor of the next page carries
 * @param fields    the content of {@code fields}, in its order
 * @param token     its conflict token, as the answer carries it
 * @param omitted   the names of the members its selection left out, in the order of {@link DocumentMember}
 *                  ({@link Choice.Chosen#omitted}); empty where it left out none
 * @param expanded  what the expansion of the query found from it ({@link Expanded}); empty without
 *                  {@code expand}, and on the last level of an expansion
 */
public record DocumentHit(String scope, String folder, String slug, Instant createdAt, Map<String, Object> fields,
                          String token, List<String> omitted, Optional<Expanded> expanded) implements Hit {

    public DocumentHit {
        fields = Collections.unmodifiableMap(new LinkedHashMap<>(fields));
        omitted = List.copyOf(omitted);
    }

    /**
     * The document {@code view} as a query shows it under {@code chosen}: the
     * view carries the tokens of the document and the state of its
     * machine-maintained summary where the selection chose them, and
     * {@code totals} are the sums over its sections where it chose them.
     */
    static DocumentHit of(DocumentView view, Optional<OutlineTotals> totals, Choice.Chosen chosen) {
        Map<String, Object> complete = new LinkedHashMap<>(view.fields());
        totals.ifPresent(sums -> complete.put(DocumentMember.TOTALS.member(), sums.fields()));
        return new DocumentHit(view.scope(), view.folder(), view.slug(), view.createdAt(), chosen.shown(complete),
            view.token(), chosen.omitted(), Optional.empty());
    }

    @Override
    public DocumentPath path() {
        return new DocumentPath(folder, slug, Optional.empty());
    }

    @Override
    public DocumentHit with(Expanded found) {
        return new DocumentHit(scope, folder, slug, createdAt, fields, token, omitted, Optional.of(found));
    }
}
