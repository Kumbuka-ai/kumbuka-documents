/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * A section as a caller reads it, outside the transaction (C1.5): the one
 * mapping of the section to the content of {@code fields} (C7.1), its body
 * only where the call asks for it, and its conflict token, the moment of its
 * last change at the microsecond, as ISO-8601 text (C10.1), and its own tags,
 * never those of its document (ADR-0054 C9). A section of a
 * document in the trash reports the state of its document as its existence
 * (REA-0001 A5), and its availability as {@link Availability} computes it at
 * the time of the read, {@code expired} among the values (REA-0001 S10).
 *
 * @param scope             the slug of the scope its document lies in
 * @param folder            the folder of its document
 * @param document          the slug of its document
 * @param slug              its slug
 * @param id                its internal identity, which a log line names and no address does
 * @param title             its title
 * @param body              its body; empty where the view was read without it, as a query reads it
 * @param size              the size of its body, in bytes of UTF-8
 * @param ordinal           its place in the outline of its document, ascending; not dense
 * @param languageEffective the language it is written in
 * @param availability      its availability at the time of the read: as stored, or {@code expired}
 * @param validFrom         the start of its validity window; empty where it has none
 * @param validUntil        the end of its validity window; empty where it has none
 * @param guarded           whether it is protected
 * @param existence         its existence, or {@code trashed} where its document lies in the trash (REA-0001 A5)
 * @param version           its version
 * @param createdAt         when it was laid down
 * @param updatedAt         when it last changed
 * @param creator           who laid it down; empty where it was laid down before V7
 * @param contributor       who made the last change of this service that set {@code updatedAt}, which a
 *                          write of the image before V7 leaves standing ({@link Document}, {@link Section});
 *                          empty where no change since V7 set it
 * @param conflictToken     the moment its conflict token names
 * @param tags              the tokens attached to the section itself, by {@link TagAttachment#BYTE_ORDER}
 * @param derived           its own machine-maintained fields, where the answer reads them: a read with
 *                          {@code include=meta} or {@code body} and a derive; empty otherwise
 * @param values            the values of its declared fields as a reader is shown them, where the answer shows
 *                          them: every answer of the domain service that shows a section -- its read, the answers
 *                          of write, curate, protect, tag_attach, tag_detach and derive on it, and the section a
 *                          repeated idempotency key or a refusal {@code CONFLICT_TOKEN_STALE} carries --, the
 *                          empty object for a section that holds none ({@link FieldValues#shown(Document, Section)});
 *                          empty for an object of a query, which shows no value
 */
public record SectionView(String scope, String folder, String document, String slug, UUID id, String title,
                          String body, long size, long ordinal, String languageEffective, String availability,
                          Optional<Instant> validFrom, Optional<Instant> validUntil, boolean guarded,
                          String existence, long version, Instant createdAt, Instant updatedAt,
                          Optional<String> creator, Optional<String> contributor, Instant conflictToken,
                          List<String> tags, List<DerivedField> derived, Optional<Map<String, Object>> values)
    implements Tagged, Derived {

    public SectionView {
        tags = List.copyOf(tags);
        derived = List.copyOf(derived);
        values = values.map(shown -> Collections.unmodifiableMap(new LinkedHashMap<>(shown)));
    }

    /**
     * The section as a caller reads it at {@code now}, the time of the service
     * clock at the read, with the tokens attached to it, {@code tags}, in any
     * order.
     */
    static SectionView of(String scope, Document document, Section section, List<String> tags, Instant now) {
        return new SectionView(scope, document.folder(), document.slug(), section.slug(), section.id(),
            section.title(), section.body(), section.body().getBytes(StandardCharsets.UTF_8).length,
            section.ordinal(), section.languageEffective(),
            Availability.at(section.availability(), section.validUntil(), now),
            section.validFrom().map(SectionView::micros), section.validUntil().map(SectionView::micros),
            section.guarded(), document.trashed() ? Document.TRASHED : section.existence(), section.version(),
            micros(section.createdAt()), micros(section.updatedAt()), section.creator(), section.contributor(),
            micros(section.conflictToken()), TagAttachment.inByteOrder(tags), List.of(), Optional.empty());
    }

    /** The section as this view shows it, with {@code fields} as its machine-maintained fields. */
    SectionView withDerived(List<DerivedField> fields) {
        return new SectionView(scope, folder, document, slug, id, title, body, size, ordinal, languageEffective,
            availability, validFrom, validUntil, guarded, existence, version, createdAt, updatedAt, creator,
            contributor, conflictToken, tags, fields, values);
    }

    /** The section as this view shows it, with {@code shown} as the values of its declared fields. */
    SectionView withValues(Map<String, Object> shown) {
        return new SectionView(scope, folder, document, slug, id, title, body, size, ordinal, languageEffective,
            availability, validFrom, validUntil, guarded, existence, version, createdAt, updatedAt, creator,
            contributor, conflictToken, tags, derived, Optional.of(shown));
    }

    /** The conflict token, as the answer carries it. */
    public String token() {
        return conflictToken.toString();
    }

    /**
     * The content of {@code fields}, in its order, the body where
     * {@code withBody} asks for it; a member without a value is absent (C7.2):
     * {@code creator} and {@code contributor} where the section carries none,
     * {@code derived} where the view carries machine-maintained fields, and
     * {@code values} where the view carries the values of the declared
     * fields, the empty object where the section holds none.
     */
    public Map<String, Object> fields(boolean withBody) {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("slug", slug);
        fields.put("title", title);
        fields.put("ordinal", ordinal);
        fields.put("size", size);
        fields.put("language_effective", languageEffective);
        fields.put("availability", availability);
        validFrom.ifPresent(at -> fields.put("valid_from", at));
        validUntil.ifPresent(at -> fields.put("valid_until", at));
        fields.put("protected", guarded);
        fields.put("existence", existence);
        fields.put("version", version);
        fields.put("created_at", createdAt);
        fields.put("updated_at", updatedAt);
        creator.ifPresent(subject -> fields.put("creator", subject));
        contributor.ifPresent(subject -> fields.put("contributor", subject));
        fields.put("tags", tags);
        values.ifPresent(shown -> fields.put(SentValues.ARGUMENT, shown));
        if (!derived.isEmpty()) {
            fields.put("derived", DerivedField.shown(derived));
        }
        if (withBody) {
            fields.put("body", body);
        }
        return fields;
    }

    private static Instant micros(Instant instant) {
        return instant.truncatedTo(ChronoUnit.MICROS);
    }
}
