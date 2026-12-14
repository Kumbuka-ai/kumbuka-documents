/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.surface;

import ai.kumbuka.documents.domain.DocumentDraft;

import java.util.Optional;

/**
 * The arguments of a call, closed against the declaration and in their
 * declared form: what the adapters hand the verb surface once the form checks
 * have passed (C1.2).
 *
 * @param scope          the slug of the scope the call addresses
 * @param address        the address of the document, for a read
 * @param draft          what a create lays down
 * @param idempotencyKey the idempotency key, where a create sends one (C10.4)
 */
public record Arguments(String scope, Optional<AddressParser.Address> address, Optional<DocumentDraft> draft,
                        Optional<String> idempotencyKey) {

    /** The arguments of a create. */
    public static Arguments create(String scope, DocumentDraft draft, Optional<String> idempotencyKey) {
        return new Arguments(scope, Optional.empty(), Optional.of(draft), idempotencyKey);
    }

    /** The arguments of a read. */
    public static Arguments read(AddressParser.Address address) {
        return new Arguments(address.scope(), Optional.of(address), Optional.empty(), Optional.empty());
    }

    /** The address a read names. */
    public AddressParser.Address target() {
        return address.orElseThrow(() -> new IllegalStateException("the call addresses no document"));
    }

    /** What a create lays down. */
    public DocumentDraft laid() {
        return draft.orElseThrow(() -> new IllegalStateException("the call lays down no document"));
    }
}
