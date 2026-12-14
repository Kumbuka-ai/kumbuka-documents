/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.surface;

import ai.kumbuka.documents.domain.DocumentDraft;
import ai.kumbuka.documents.domain.DocumentEdit;
import ai.kumbuka.documents.domain.PageRequest;

import java.util.Optional;

/**
 * The arguments of a call, closed against the declaration and in their
 * declared form: what the adapters hand the verb surface once the form checks
 * have passed (C1.2).
 *
 * @param scope          the slug of the scope the call addresses
 * @param address        the address of the document, for a read and an edit
 * @param draft          what a create lays down
 * @param edit           what an edit changes
 * @param conflictToken  the conflict token an edit presents, where it sends one (C10.3)
 * @param idempotencyKey the idempotency key, where a create or an edit sends one (C10.4)
 * @param listing        what a query lists
 */
public record Arguments(String scope, Optional<AddressParser.Address> address, Optional<DocumentDraft> draft,
                        Optional<DocumentEdit> edit, Optional<String> conflictToken, Optional<String> idempotencyKey,
                        Optional<Query> listing) {

    /**
     * What a query lists.
     *
     * @param folder the folder listed
     * @param page   the page asked for
     */
    public record Query(String folder, PageRequest page) {
    }

    /** The arguments of a create. */
    public static Arguments create(String scope, DocumentDraft draft, Optional<String> idempotencyKey) {
        return new Arguments(scope, Optional.empty(), Optional.of(draft), Optional.empty(), Optional.empty(),
            idempotencyKey, Optional.empty());
    }

    /** The arguments of a read. */
    public static Arguments read(AddressParser.Address address) {
        return new Arguments(address.scope(), Optional.of(address), Optional.empty(), Optional.empty(),
            Optional.empty(), Optional.empty(), Optional.empty());
    }

    /** The arguments of an edit. */
    public static Arguments edit(AddressParser.Address address, Optional<String> conflictToken, DocumentEdit edit,
                                 Optional<String> idempotencyKey) {
        return new Arguments(address.scope(), Optional.of(address), Optional.empty(), Optional.of(edit),
            conflictToken, idempotencyKey, Optional.empty());
    }

    /** The arguments of a query. */
    public static Arguments query(String scope, String folder, PageRequest page) {
        return new Arguments(scope, Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(),
            Optional.empty(), Optional.of(new Query(folder, page)));
    }

    /** The address a read or an edit names. */
    public AddressParser.Address target() {
        return address.orElseThrow(() -> new IllegalStateException("the call addresses no document"));
    }

    /** What a create lays down. */
    public DocumentDraft laid() {
        return draft.orElseThrow(() -> new IllegalStateException("the call lays down no document"));
    }

    /** What an edit changes. */
    public DocumentEdit changed() {
        return edit.orElseThrow(() -> new IllegalStateException("the call changes no document"));
    }

    /** What a query lists. */
    public Query listed() {
        return listing.orElseThrow(() -> new IllegalStateException("the call lists nothing"));
    }
}
