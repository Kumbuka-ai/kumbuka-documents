/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.adapter.payload;

import ai.kumbuka.documents.domain.Page;
import ai.kumbuka.documents.domain.UnreferencedObject;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;
import java.util.Optional;

/**
 * A page of the unreferenced objects of the attachment store of a scope
 * (REA-0001 S11): exactly {@code {objects, next_cursor}} (C9.2), each object
 * as the listing of the store names it, without a metadata request, so with
 * neither its media type nor its original file name.
 *
 * @param objects    the objects of the page, in the order of their keys
 * @param nextCursor the cursor of the next page; absent once the bucket is read to its end
 */
public record UnreferencedPayload(@JsonProperty("objects") List<ObjectPayload> objects,
                                  @JsonProperty("next_cursor") Optional<String> nextCursor) {

    /** The payload of the page {@code page} of the scope named {@code scope}. */
    public static UnreferencedPayload of(String scope, Page<UnreferencedObject> page) {
        return new UnreferencedPayload(page.objects().stream().map(object -> new ObjectPayload(
            AttachmentForm.path(scope, object.kind(), object.sha256(), Optional.empty()), object.kind().spelled(),
            object.sha256(), object.size(), object.lastModified().toString())).toList(), page.nextCursor());
    }

    /**
     * An object of the page.
     *
     * @param path         the attachment path a section body names it by,
     *                     {@code /attachments/<scope>/<kind>/<sha256>}
     * @param kind         {@code image} or {@code file}
     * @param sha256       its SHA-256, 64 lower-case hexadecimal digits
     * @param size         its number of bytes, as the store lists it
     * @param lastModified when the store last wrote it, as the store lists it, ISO 8601 in UTC
     */
    public record ObjectPayload(@JsonProperty("path") String path, @JsonProperty("kind") String kind,
                                @JsonProperty("sha256") String sha256, @JsonProperty("size") long size,
                                @JsonProperty("last_modified") String lastModified) {
    }
}
