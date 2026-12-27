/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Where an object of the attachment store lies (REA-0001 S11): the bucket of
 * its scope and its key there. The bucket is named after the internal identity
 * of the scope, which never changes, and never after its name, which a caller
 * chose: {@code scope-} and the identity in lower case, 42 characters, a valid
 * S3 bucket name. The key is the kind and the digest, {@code image/<sha256>}
 * or {@code file/<sha256>}. The objects of an export lie in the same bucket
 * under {@code export/<job>/}, which the service forms by {@link #export}: {@code export}
 * is no kind, and {@link #object} reads such a key as no object.
 *
 * @param bucket the bucket of the scope
 * @param key    the key of the object in it
 */
public record AttachmentLocation(String bucket, String key) {

    /** What the name of every bucket of a scope begins with. */
    public static final String BUCKET_PREFIX = "scope-";

    /** What the key of every object of the archive of an export begins with. */
    public static final String EXPORT_PREFIX = "export/";

    /** The form of a digest in a key: 64 lower-case hexadecimal digits. */
    private static final Pattern DIGEST = Pattern.compile("[0-9a-f]{64}");

    /** The location of the object of {@code kind} and digest {@code sha256} in the scope of identity {@code scope}. */
    public static AttachmentLocation of(UUID scope, AttachmentKind kind, String sha256) {
        return new AttachmentLocation(bucket(scope), kind.spelled() + "/" + sha256);
    }

    /**
     * The location of the object {@code name} of the archive of the export job
     * {@code job} in the bucket of the scope of identity {@code scope}:
     * {@code export/<job>/<name>} (REA-0001 S13), {@code name} a part
     * {@code part-<n>.zip} or the manifest {@code manifest.json}.
     */
    public static AttachmentLocation export(UUID scope, UUID job, String name) {
        return new AttachmentLocation(bucket(scope), exportPrefix(job) + name);
    }

    /**
     * What the key of every object of the archive of the export job
     * {@code job} begins with, and of no object of another job:
     * {@code export/<job>/}, the slash closing the identity.
     */
    public static String exportPrefix(UUID job) {
        return EXPORT_PREFIX + job.toString().toLowerCase(Locale.ROOT) + "/";
    }

    /**
     * The object the key {@code key} names: its kind and its digest, where the
     * key is exactly a kind, a slash and 64 lower-case hexadecimal digits;
     * empty for every other key, {@code export/...} among them.
     */
    public static Optional<AttachmentObject> object(String key) {
        int slash = key.indexOf('/');
        if (slash < 0 || !DIGEST.matcher(key.substring(slash + 1)).matches()) {
            return Optional.empty();
        }
        return AttachmentKind.parse(key.substring(0, slash))
            .map(kind -> new AttachmentObject(kind.spelled(), key.substring(slash + 1)));
    }

    /** The bucket of the scope of identity {@code scope}. */
    public static String bucket(UUID scope) {
        return BUCKET_PREFIX + scope.toString().toLowerCase(Locale.ROOT);
    }
}
