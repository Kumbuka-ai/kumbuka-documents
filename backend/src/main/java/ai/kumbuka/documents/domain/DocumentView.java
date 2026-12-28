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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * A document as a caller reads it with {@code include=meta}, outside the
 * transaction (C1.5): the one mapping of the document to the content of
 * {@code fields} (C7.1), its tags among them, and its conflict token, the
 * moment of its last change at the microsecond, as ISO-8601 text (C10.1).
 *
 * @param scope         the slug of the scope the document lies in
 * @param folder        the folder it lies in
 * @param slug          its slug, frozen at creation
 * @param id            its internal identity, which a log line names and no address does
 * @param title         its title
 * @param purpose       its purpose
 * @param language      its language
 * @param summary       its summary; empty where it has none
 * @param existence     its existence, {@code live} or {@code trashed}
 * @param trashedBy     who moved it into the trash; empty while it is live
 * @param trashedAt     when it was moved into the trash; empty while it is live
 * @param version       its version
 * @param createdAt     when it was laid down
 * @param updatedAt     when it last changed
 * @param creator       who laid it down; empty where it was laid down before V7
 * @param contributor   who made the last change of this service that set {@code updatedAt}, which a
 *                      write of the image before V7 leaves standing ({@link Document}, {@link Section});
 *                      empty where no change since V7 set it
 * @param conflictToken the moment its conflict token names
 * @param tags          the tokens attached to the document itself, by {@link TagAttachment#BYTE_ORDER}
 * @param derived       its machine-maintained fields, where the answer reads them: a read with
 *                      {@code include=meta} and a derive; empty otherwise, and for every other answer
 * @param summaryState  the state of its machine-maintained summary ({@link SummaryState}), where the answer
 *                      shows it: a query alone; empty for every other answer
 * @param valued        its schema version and the values of its declared fields, where the answer shows them:
 *                      every answer that shows the document as a read with {@code include=meta} does -- the
 *                      read itself, its outline and its full document, the answers of create, edit, raise,
 *                      remove, trash, restore, and of tag_attach, tag_detach and derive on the document, the object a
 *                      repeated idempotency key answers, and the document a refusal
 *                      {@code CONFLICT_TOKEN_STALE} carries; empty for an object of a query, an entry of the
 *                      catalogue and a document the emptying of the trash answers
 */
public record DocumentView(String scope, String folder, String slug, UUID id, String title, String purpose,
                           String language, Optional<String> summary, String existence,
                           Optional<String> trashedBy, Optional<Instant> trashedAt, long version,
                           Instant createdAt, Instant updatedAt, Optional<String> creator,
                           Optional<String> contributor, Instant conflictToken, List<String> tags,
                           List<DerivedField> derived, Optional<String> summaryState,
                           Optional<FieldValuesView> valued)
    implements Tagged, Derived {

    public DocumentView {
        tags = List.copyOf(tags);
        derived = List.copyOf(derived);
    }

    /** The document as a caller reads it, with the tokens attached to it, {@code tags}, in any order. */
    static DocumentView of(String scope, Document document, List<String> tags) {
        return new DocumentView(scope, document.folder(), document.slug(), document.id(), document.title(),
            document.purpose(), document.language(), document.summary(), document.existence(), document.trashedBy(),
            document.trashedAt().map(DocumentView::micros), document.version(), micros(document.createdAt()),
            micros(document.updatedAt()), document.creator(), document.contributor(), conflictTokenOf(document),
            TagAttachment.inByteOrder(tags), List.of(), Optional.empty(), Optional.empty());
    }

    /** The document as this view shows it, with {@code fields} as its machine-maintained fields. */
    DocumentView withDerived(List<DerivedField> fields) {
        return new DocumentView(scope, folder, slug, id, title, purpose, language, summary, existence, trashedBy,
            trashedAt, version, createdAt, updatedAt, creator, contributor, conflictToken, tags, fields, summaryState,
            valued);
    }

    /** The document as this view shows it, with {@code state} as the state of its machine-maintained summary. */
    DocumentView withSummaryState(String state) {
        return new DocumentView(scope, folder, slug, id, title, purpose, language, summary, existence, trashedBy,
            trashedAt, version, createdAt, updatedAt, creator, contributor, conflictToken, tags, derived,
            Optional.of(state), valued);
    }

    /** The document as this view shows it, with {@code values} as its schema version and its values. */
    DocumentView withValues(FieldValuesView values) {
        return new DocumentView(scope, folder, slug, id, title, purpose, language, summary, existence, trashedBy,
            trashedAt, version, createdAt, updatedAt, creator, contributor, conflictToken, tags, derived, summaryState,
            Optional.of(values));
    }

    /** The moment the conflict token of {@code document} names, as a view of it carries it. */
    static Instant conflictTokenOf(Document document) {
        return micros(document.conflictToken());
    }

    /** The conflict token, as the answer carries it. */
    public String token() {
        return conflictToken.toString();
    }

    /**
     * The content of {@code fields}, in its order; a member without a value is
     * absent (C7.2): {@code creator} and {@code contributor} where the
     * document carries none, {@code derived} where the view carries machine-maintained
     * fields, {@value SummaryState#MEMBER} where it carries the state of its
     * machine-maintained summary, as a query shows it. Where the view carries
     * the values of the declared fields, {@code schema_version} names the
     * number of the schema version the document carries, absent where it
     * carries none, and {@code values} holds the values, the empty object
     * where it holds none. The authored {@code summary} and a derived summary
     * are two members, and neither stands in for the other.
     */
    public Map<String, Object> fields() {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("title", title);
        fields.put("purpose", purpose);
        fields.put("language", language);
        summary.ifPresent(text -> fields.put("summary", text));
        fields.put("existence", existence);
        trashedBy.ifPresent(subject -> fields.put("trashed_by", subject));
        trashedAt.ifPresent(at -> fields.put("trashed_at", at));
        fields.put("version", version);
        fields.put("created_at", createdAt);
        fields.put("updated_at", updatedAt);
        creator.ifPresent(subject -> fields.put("creator", subject));
        contributor.ifPresent(subject -> fields.put("contributor", subject));
        fields.put("tags", tags);
        valued.ifPresent(shown -> {
            shown.schemaVersion().ifPresent(number -> fields.put("schema_version", number));
            fields.put(SentValues.ARGUMENT, shown.values());
        });
        summaryState.ifPresent(state -> fields.put(SummaryState.MEMBER, state));
        if (!derived.isEmpty()) {
            fields.put("derived", DerivedField.shown(derived));
        }
        return fields;
    }

    /**
     * The content of {@code fields} as the catalogue of a scope shows the
     * document (REA-0001 S8): its title, its purpose and its tags, in this
     * order, and no other member; the other fields are read with {@code read}.
     */
    public Map<String, Object> catalogued() {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("title", title);
        fields.put("purpose", purpose);
        fields.put("tags", tags);
        return fields;
    }

    private static Instant micros(Instant instant) {
        return instant.truncatedTo(ChronoUnit.MICROS);
    }
}
