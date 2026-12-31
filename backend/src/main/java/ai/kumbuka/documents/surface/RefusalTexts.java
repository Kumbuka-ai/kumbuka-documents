/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.surface;

import ai.kumbuka.documents.domain.AttachmentUpload;
import ai.kumbuka.documents.domain.SectionWrite;
import jakarta.enterprise.context.ApplicationScoped;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The message and the remedy of every code of the catalogue, rendered from the
 * bundles by one exhaustive switch each, so that a code added to the catalogue
 * does not compile without its texts (C8.5).
 */
@ApplicationScoped
public class RefusalTexts {

    /** The hard bound of a body, as the texts of {@code BODY_OVERSIZE} name it. */
    private static final Bound BODY_MAXIMUM = Bound.of(SectionWrite.BODY_MAXIMUM);

    /** The hard bound of an object of the attachment store, as the message of its {@code BODY_OVERSIZE} names it. */
    private static final Bound ATTACHMENT_MAXIMUM = Bound.of(AttachmentUpload.MAXIMUM);

    private final RefusalMessages messages;
    private final RefusalRemedies remedies;

    public RefusalTexts(RefusalMessages messages, RefusalRemedies remedies) {
        this.messages = messages;
        this.remedies = remedies;
    }

    /** The key of a code's message and remedy in the bundles: its name in lower camel case. */
    public static String key(RefusalCode code) {
        StringBuilder key = new StringBuilder();
        for (String part : code.name().toLowerCase(Locale.ROOT).split("_")) {
            key.append(key.isEmpty() ? part : Character.toUpperCase(part.charAt(0)) + part.substring(1));
        }
        return key.toString();
    }

    /** What went wrong. */
    public String message(RefusalCode code) {
        return switch (code) {
            case PAYLOAD_MALFORMED -> messages.payloadMalformed();
            case ADDRESS_MALFORMED -> messages.addressMalformed();
            case ADDRESS_TRUNCATED -> messages.addressTruncated();
            case ARGUMENT_UNKNOWN -> messages.argumentUnknown();
            case ARGUMENT_MISSING -> messages.argumentMissing();
            case ARGUMENT_INVALID -> messages.argumentInvalid();
            case BODY_OVERSIZE -> messages.bodyOversize(BODY_MAXIMUM);
            case BODY_MALFORMED -> message(BodyViolation.HTML_BLOCK);
            case REFERENCE_MALFORMED -> messages.referenceMalformed(ReferencePosition.DECLARED);
            case HEADER_INVALID -> messages.headerInvalid();
            case SELECTOR_UNDECLARED -> messages.selectorUndeclared();
            case SELECTOR_WITHDRAWN -> messages.selectorWithdrawn();
            case VERB_NOT_CARRIED -> messages.verbNotCarried();
            case CONFLICT_TOKEN_MISSING -> messages.conflictTokenMissing();
            case CONFLICT_TOKEN_STALE -> messages.conflictTokenStale();
            case ADDRESS_OCCUPIED -> messages.addressOccupied();
            case ADDRESS_MOVED -> messages.addressMoved();
            case IDEMPOTENCY_KEY_REUSED -> messages.idempotencyKeyReused();
            case TRANSITION_REFUSED -> messages.transitionRefused();
            case ATTACHMENT_REFERENCED -> messages.attachmentReferenced();
            case EXPORT_RUNNING -> messages.exportRunning();
            case DECLARATION_CONFLICT -> messages.declarationConflict();
            case REFERENCE_UNRESOLVED -> messages.referenceUnresolved();
            case RELATION_CYCLE -> messages.relationCycle();
            case SCOPE_READ_ONLY -> messages.scopeReadOnly();
            case ACTOR_DELEGATED -> messages.actorDelegated();
            case SCOPE_LOCKED -> messages.scopeLocked();
            case VALUE_UNDECLARED -> messages.valueUndeclared();
            case VALUE_WITHDRAWN -> messages.valueWithdrawn();
            case PREDICATE_UNKNOWN -> messages.predicateUnknown();
            case PAGE_SIZE_REJECTED -> messages.pageSizeRejected();
            case CURSOR_FOREIGN -> messages.cursorForeign();
            case CURSOR_MALFORMED -> messages.cursorMalformed();
            case SORT_UNDECLARED -> messages.sortUndeclared();
            case NOT_FOUND -> messages.notFound();
            case UNEXPECTED_FAILURE -> messages.unexpectedFailure();
        };
    }

    /**
     * The message of {@code BODY_MALFORMED} that states {@code violation}; the
     * one of a block of raw HTML is the first message of the code.
     */
    public String message(BodyViolation violation) {
        return switch (violation) {
            case HTML_BLOCK -> messages.bodyMalformed();
            case HTML_INLINE -> messages.bodyMalformedHtmlInline();
            case CONTROL_CHARACTER -> messages.bodyMalformedControlCharacter();
        };
    }

    /** The message of {@code REFERENCE_MALFORMED} that states where the first malformed reference begins. */
    public String message(ReferencePosition position) {
        return messages.referenceMalformed(position);
    }

    /** The message of the refusal of an upload into the attachment store that states {@code violation}. */
    public String message(AttachmentViolation violation) {
        return switch (violation) {
            case CONTENT_TYPE -> messages.headerInvalidContentType();
            case FILE_NAME -> messages.headerInvalidFileName();
            case EMPTY -> messages.argumentInvalidEmpty();
            case SIGNATURE -> messages.argumentInvalidSignature();
            case OVERSIZE -> messages.bodyOversizeAttachment(ATTACHMENT_MAXIMUM);
        };
    }

    /** The message of {@code ARGUMENT_INVALID} on a filter the parser does not take, stating where it stopped. */
    public String message(FilterPosition position) {
        return messages.argumentInvalidFilter(position);
    }

    /**
     * Every message of a code, its key in the bundle and its text, the first
     * message first, as the declaration lists them (C5.3): one for every code
     * but {@code BODY_MALFORMED}, which has one per violation,
     * {@code ARGUMENT_INVALID}, which has a second for a filter the parser
     * does not take, and the codes an upload into the attachment store is
     * refused with, which have one more per violation of an upload
     * ({@link AttachmentViolation}).
     */
    public Map<String, String> messages(RefusalCode code) {
        Map<String, String> texts = new LinkedHashMap<>();
        texts.put(key(code), message(code));
        if (code == RefusalCode.BODY_MALFORMED) {
            for (BodyViolation violation : List.of(BodyViolation.HTML_INLINE, BodyViolation.CONTROL_CHARACTER)) {
                texts.put(key(code) + key(violation), message(violation));
            }
        }
        if (code == RefusalCode.ARGUMENT_INVALID) {
            texts.put(key(code) + "Filter", message(FilterPosition.DECLARED));
        }
        for (AttachmentViolation violation : AttachmentViolation.values()) {
            if (violation.code() == code) {
                texts.put(key(violation), message(violation));
            }
        }
        return texts;
    }

    /**
     * The key of the message of a violation of an upload: the key of its
     * code, then its name in upper camel case, {@code OVERSIZE} as
     * {@code Attachment}.
     */
    private static String key(AttachmentViolation violation) {
        String part = violation == AttachmentViolation.OVERSIZE ? "attachment"
            : violation.name().toLowerCase(Locale.ROOT).replace('_', ' ');
        StringBuilder key = new StringBuilder(key(violation.code()));
        for (String word : part.split(" ")) {
            key.append(Character.toUpperCase(word.charAt(0))).append(word.substring(1));
        }
        return key.toString();
    }

    /** The part a violation adds to the key of its message: its name in upper camel case. */
    private static String key(BodyViolation violation) {
        StringBuilder key = new StringBuilder();
        for (String part : violation.name().toLowerCase(Locale.ROOT).split("_")) {
            key.append(Character.toUpperCase(part.charAt(0))).append(part.substring(1));
        }
        return key.toString();
    }

    /** What the caller does next. */
    public String remedy(RefusalCode code) {
        return switch (code) {
            case PAYLOAD_MALFORMED -> remedies.payloadMalformed();
            case ADDRESS_MALFORMED -> remedies.addressMalformed();
            case ADDRESS_TRUNCATED -> remedies.addressTruncated();
            case ARGUMENT_UNKNOWN -> remedies.argumentUnknown();
            case ARGUMENT_MISSING -> remedies.argumentMissing();
            case ARGUMENT_INVALID -> remedies.argumentInvalid();
            case BODY_OVERSIZE -> remedies.bodyOversize(BODY_MAXIMUM);
            case BODY_MALFORMED -> remedies.bodyMalformed();
            case REFERENCE_MALFORMED -> remedies.referenceMalformed();
            case HEADER_INVALID -> remedies.headerInvalid();
            case SELECTOR_UNDECLARED -> remedies.selectorUndeclared();
            case SELECTOR_WITHDRAWN -> remedies.selectorWithdrawn();
            case VERB_NOT_CARRIED -> remedies.verbNotCarried();
            case CONFLICT_TOKEN_MISSING -> remedies.conflictTokenMissing();
            case CONFLICT_TOKEN_STALE -> remedies.conflictTokenStale();
            case ADDRESS_OCCUPIED -> remedies.addressOccupied();
            case ADDRESS_MOVED -> remedies.addressMoved();
            case IDEMPOTENCY_KEY_REUSED -> remedies.idempotencyKeyReused();
            case TRANSITION_REFUSED -> remedies.transitionRefused();
            case ATTACHMENT_REFERENCED -> remedies.attachmentReferenced();
            case EXPORT_RUNNING -> remedies.exportRunning();
            case DECLARATION_CONFLICT -> remedies.declarationConflict();
            case REFERENCE_UNRESOLVED -> remedies.referenceUnresolved();
            case RELATION_CYCLE -> remedies.relationCycle();
            case SCOPE_READ_ONLY -> remedies.scopeReadOnly();
            case ACTOR_DELEGATED -> remedies.actorDelegated();
            case SCOPE_LOCKED -> remedies.scopeLocked();
            case VALUE_UNDECLARED -> remedies.valueUndeclared();
            case VALUE_WITHDRAWN -> remedies.valueWithdrawn();
            case PREDICATE_UNKNOWN -> remedies.predicateUnknown();
            case PAGE_SIZE_REJECTED -> remedies.pageSizeRejected();
            case CURSOR_FOREIGN -> remedies.cursorForeign();
            case CURSOR_MALFORMED -> remedies.cursorMalformed();
            case SORT_UNDECLARED -> remedies.sortUndeclared();
            case NOT_FOUND -> remedies.notFound();
            case UNEXPECTED_FAILURE -> remedies.unexpectedFailure();
        };
    }
}
