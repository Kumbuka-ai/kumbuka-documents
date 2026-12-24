/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import java.util.Locale;
import java.util.UUID;

/**
 * Where an object of the attachment store lies (REA-0001 S11): the bucket of
 * its scope and its key there. The bucket is named after the internal identity
 * of the scope, which never changes, and never after its name, which a caller
 * chose: {@code scope-} and the identity in lower case, 42 characters, a valid
 * S3 bucket name. The key is the kind and the digest, {@code image/<sha256>}
 * or {@code file/<sha256>}; the key {@code export/...} of the export is no
 * kind and is never formed here.
 *
 * @param bucket the bucket of the scope
 * @param key    the key of the object in it
 */
public record AttachmentLocation(String bucket, String key) {

    /** What the name of every bucket of a scope begins with. */
    public static final String BUCKET_PREFIX = "scope-";

    /** The location of the object of {@code kind} and digest {@code sha256} in the scope of identity {@code scope}. */
    public static AttachmentLocation of(UUID scope, AttachmentKind kind, String sha256) {
        return new AttachmentLocation(bucket(scope), kind.spelled() + "/" + sha256);
    }

    /** The bucket of the scope of identity {@code scope}. */
    public static String bucket(UUID scope) {
        return BUCKET_PREFIX + scope.toString().toLowerCase(Locale.ROOT);
    }
}
