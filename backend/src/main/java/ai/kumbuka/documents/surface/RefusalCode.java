/*
 * Copyright (c) 2026-2027 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.surface;

import ai.kumbuka.documents.domain.DocumentsException;

/**
 * The catalogue of the codes the service answers with, each with its HTTP
 * status (C8.5): the rows of the shared table of C8.7 whose condition the
 * service has, and the ten codes of its own beside the table, declared by the
 * service (C8.7): {@code BODY_OVERSIZE}, {@code BODY_MALFORMED} and
 * {@code REFERENCE_MALFORMED}, the refusals of a section body,
 * {@code ADDRESS_MOVED}, the refusal of a change on a former address
 * (REA-0001 A1, A3), {@code VALUE_WITHDRAWN}, the refusal of a
 * {@code tag_attach} of a tag the platform has withdrawn (ADR-0054 C11 to
 * C13), 422 as the decisions against the vocabulary of a visible scope are
 * (C8.7), and {@code ATTACHMENT_REFERENCED}, the refusal of an erasure of an
 * object of the attachment store that sections still name, 409 (REA-0001
 * A3), and {@code EXPORT_RUNNING}, the refusal of the start of an export in a
 * scope where a job waits or runs, 409, which names the read of that job under
 * {@code next} (REA-0001 S13, A3), and {@code DECLARATION_CONFLICT}, the
 * refusal of a folder declaration that changes a property a schema version
 * fixed, names an inverse whose name is occupied, or renames a folder after
 * its first document, 409, to which the caller answers with a field of
 * another name (REA-0002 S1, S2, S7), and the two refusals of a target of a
 * field of type {@code ref}, to which the caller answers by choosing another
 * target: {@code REFERENCE_UNRESOLVED}, 422, a target the field does not take
 * -- an address of another scope of this service, an address of another
 * service at a field that binds its targets to this one, a target outside the
 * target folders, a target where no live object stands under the resolution
 * obligation --, and {@code RELATION_CYCLE}, 409, a target that is the owner
 * of the value itself, a cycle of length one, or, at a field with
 * {@code acyclic}, a target that leads back to the owner over the edges of
 * that field, a longer ring, which it names under {@code addresses}. {@code VALUE_UNDECLARED} is the row of
 * the shared table a token the scope does not declare, a target folder a
 * declaration names that the scope has not declared, and a name outside the
 * values of a choice a value of a declared field names (REA-0002 S3), answer.
 * {@code ARGUMENT_UNKNOWN}, {@code ARGUMENT_MISSING} and
 * {@code ARGUMENT_INVALID} answer the other refusals of such a value. {@code SELECTOR_UNDECLARED} and
 * {@code SELECTOR_WITHDRAWN} are the rows of the shared table a folder the
 * scope has not declared answers on a create and a query, and a folder it has
 * withdrawn on a create (REA-0002 S1). {@code ACTOR_DELEGATED} is the row of the shared table
 * the reserved path of the administration surface answers (REA-0001 S9,
 * C8.7). {@code PREDICATE_UNKNOWN} is the row of the shared table a filter of
 * {@code query} on a field the model does not know answers (REA-0001 A3). A domain reason maps to its code by one exhaustive switch.
 */
public enum RefusalCode {
    PAYLOAD_MALFORMED,
    ADDRESS_MALFORMED,
    ADDRESS_TRUNCATED,
    ARGUMENT_UNKNOWN,
    ARGUMENT_MISSING,
    ARGUMENT_INVALID,
    BODY_OVERSIZE,
    BODY_MALFORMED,
    REFERENCE_MALFORMED,
    HEADER_INVALID,
    SELECTOR_UNDECLARED,
    SELECTOR_WITHDRAWN,
    VERB_NOT_CARRIED,
    CONFLICT_TOKEN_MISSING,
    CONFLICT_TOKEN_STALE,
    ADDRESS_OCCUPIED,
    ADDRESS_MOVED,
    IDEMPOTENCY_KEY_REUSED,
    TRANSITION_REFUSED,
    ATTACHMENT_REFERENCED,
    EXPORT_RUNNING,
    DECLARATION_CONFLICT,
    REFERENCE_UNRESOLVED,
    RELATION_CYCLE,
    SCOPE_READ_ONLY,
    ACTOR_DELEGATED,
    SCOPE_LOCKED,
    VALUE_UNDECLARED,
    VALUE_WITHDRAWN,
    PREDICATE_UNKNOWN,
    PAGE_SIZE_REJECTED,
    CURSOR_FOREIGN,
    CURSOR_MALFORMED,
    SORT_UNDECLARED,
    NOT_FOUND,
    UNEXPECTED_FAILURE;

    /**
     * The HTTP status the code answers with, by one exhaustive switch: the
     * constants carry no value, so that a log line may name them (C13.2).
     */
    public int status() {
        return switch (this) {
            case PAYLOAD_MALFORMED, ADDRESS_MALFORMED, ARGUMENT_UNKNOWN, ARGUMENT_MISSING, ARGUMENT_INVALID,
                BODY_OVERSIZE, BODY_MALFORMED, REFERENCE_MALFORMED, HEADER_INVALID, PAGE_SIZE_REJECTED, CURSOR_FOREIGN, CURSOR_MALFORMED,
                SORT_UNDECLARED -> 400;
            case SCOPE_READ_ONLY, ACTOR_DELEGATED -> 403;
            case NOT_FOUND -> 404;
            case SELECTOR_UNDECLARED, SELECTOR_WITHDRAWN, VALUE_UNDECLARED, VALUE_WITHDRAWN,
                PREDICATE_UNKNOWN, REFERENCE_UNRESOLVED -> 422;
            case ADDRESS_TRUNCATED, VERB_NOT_CARRIED -> 405;
            case ADDRESS_OCCUPIED, ADDRESS_MOVED, IDEMPOTENCY_KEY_REUSED, TRANSITION_REFUSED, ATTACHMENT_REFERENCED,
                EXPORT_RUNNING, DECLARATION_CONFLICT, RELATION_CYCLE, SCOPE_LOCKED -> 409;
            case CONFLICT_TOKEN_STALE -> 412;
            case CONFLICT_TOKEN_MISSING -> 428;
            case UNEXPECTED_FAILURE -> 500;
        };
    }

    /** The code of a domain reason. */
    public static RefusalCode of(DocumentsException.Reason reason) {
        return switch (reason) {
            case NOT_FOUND -> NOT_FOUND;
            case ARGUMENT_UNKNOWN -> ARGUMENT_UNKNOWN;
            case SELECTOR_UNDECLARED -> SELECTOR_UNDECLARED;
            case SELECTOR_WITHDRAWN -> SELECTOR_WITHDRAWN;
            case SCOPE_READ_ONLY -> SCOPE_READ_ONLY;
            case SCOPE_LOCKED -> SCOPE_LOCKED;
            case ADDRESS_OCCUPIED -> ADDRESS_OCCUPIED;
            case IDEMPOTENCY_KEY_REUSED -> IDEMPOTENCY_KEY_REUSED;
            case CONFLICT_TOKEN_MISSING -> CONFLICT_TOKEN_MISSING;
            case CONFLICT_TOKEN_STALE -> CONFLICT_TOKEN_STALE;
            case TRANSITION_REFUSED -> TRANSITION_REFUSED;
            case ATTACHMENT_REFERENCED -> ATTACHMENT_REFERENCED;
            case ARGUMENT_MISSING -> ARGUMENT_MISSING;
            case ARGUMENT_INVALID -> ARGUMENT_INVALID;
            case CURSOR_FOREIGN -> CURSOR_FOREIGN;
            case ADDRESS_MOVED -> ADDRESS_MOVED;
            case ACTOR_DELEGATED -> ACTOR_DELEGATED;
            case VALUE_UNDECLARED -> VALUE_UNDECLARED;
            case VALUE_WITHDRAWN -> VALUE_WITHDRAWN;
            case PREDICATE_UNKNOWN -> PREDICATE_UNKNOWN;
            case EXPORT_RUNNING -> EXPORT_RUNNING;
            case DECLARATION_CONFLICT -> DECLARATION_CONFLICT;
            case REFERENCE_UNRESOLVED -> REFERENCE_UNRESOLVED;
            case RELATION_CYCLE -> RELATION_CYCLE;
        };
    }
}
