/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.adapter.payload;

import ai.kumbuka.documents.domain.AttachmentView;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * The answer of an upload into the attachment store (REA-0001 S11): the path
 * a section body names the object by, written into a section of its scope
 * unchanged ({@link AttachmentForm#path}), its kind, its digest, its size and
 * its media type, those of the object as it stands where it stood already. It
 * names no next call and carries no conflict token: an object of the store
 * does not change.
 *
 * @param path        the attachment path of the object
 * @param kind        {@code image} or {@code file}
 * @param sha256      its SHA-256, 64 lower-case hexadecimal digits
 * @param size        its number of bytes
 * @param contentType its media type
 */
public record UploadedPayload(@JsonProperty("path") String path, @JsonProperty("kind") String kind,
                              @JsonProperty("sha256") String sha256, @JsonProperty("size") long size,
                              @JsonProperty("content_type") String contentType) {

    /** The payload of the object {@code attachment} of the scope named {@code scope}. */
    public static UploadedPayload of(String scope, AttachmentView attachment) {
        return new UploadedPayload(AttachmentForm.path(scope, attachment.kind(), attachment.sha256(),
            attachment.fileName()), attachment.kind().spelled(), attachment.sha256(), attachment.size(),
            attachment.contentType());
    }
}
