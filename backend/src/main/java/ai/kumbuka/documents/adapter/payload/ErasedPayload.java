/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.adapter.payload;

import ai.kumbuka.documents.domain.AttachmentKind;
import ai.kumbuka.documents.domain.AttachmentObject;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.Optional;

/**
 * The answer of an erasure of an object of the attachment store (REA-0001
 * S11): exactly {@code {path, kind, sha256}} of the erased object. It is no
 * answer about an object that stands (C6.1): nothing stands at the path any
 * more, so it carries no size, no media type and no next call.
 *
 * @param path   the attachment path of the erased object, {@code /attachments/<scope>/<kind>/<sha256>}
 * @param kind   {@code image} or {@code file}
 * @param sha256 its SHA-256, 64 lower-case hexadecimal digits
 */
public record ErasedPayload(@JsonProperty("path") String path, @JsonProperty("kind") String kind,
                            @JsonProperty("sha256") String sha256) {

    /** The payload of the object {@code erased} of the scope named {@code scope}. */
    public static ErasedPayload of(String scope, AttachmentObject erased) {
        AttachmentKind kind = AttachmentKind.parse(erased.kind()).orElseThrow(() ->
            new IllegalStateException("an erased object has a kind of the store"));
        return new ErasedPayload(AttachmentForm.path(scope, kind, erased.sha256(), Optional.empty()),
            kind.spelled(), erased.sha256());
    }
}
