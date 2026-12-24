/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import ai.kumbuka.documents.repository.AttachmentRepository;
import io.quarkus.security.PermissionsAllowed;
import jakarta.enterprise.context.ApplicationScoped;

import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * The attachment store of the scopes (REA-0001 S11, A2, A4; the sections
 * concept, section 21): a pure sink beside the documents and no second store
 * of content. Each scope has one bucket, named after its internal identity
 * ({@link AttachmentLocation}); an object lies there under its kind and its
 * digest, so that the same bytes uploaded twice into one scope under the same
 * kind are one object. The kind follows the declared media type: the same
 * bytes declared once as {@code image/png} and once as
 * {@code application/pdf} are two objects, an image and a file.
 * The metadata of an object -- its media type, its original file name, its
 * size, who uploaded it and when -- stand on the object alone; the service
 * keeps no table of them.
 *
 * <p>The gate of the two calls on the store: an upload under
 * {@code documents.attachment.upload}, a write, and the lookup of a delivery
 * under {@code documents.content.read}, each checked by the security layer
 * against the scope the call addresses before its body runs. The class is not
 * transactional: its bodies touch no table of the service, the permission
 * check reads the platform's read contract in a transaction of its own, and
 * an upload holds no database connection while the bytes travel to the
 * store.
 */
@ApplicationScoped
public class AttachmentService {

    /** The key of the metadata the original file name is kept under, percent-encoded. */
    public static final String FILE_NAME = "file-name";

    /** The key of the metadata the number of bytes is kept under. */
    public static final String SIZE = "size";

    /** The key of the metadata the subject of the uploading call is kept under, percent-encoded. */
    public static final String UPLOADED_BY = "uploaded-by";

    /** The key of the metadata the time of the upload is kept under, as an ISO 8601 instant in UTC. */
    public static final String UPLOADED_AT = "uploaded-at";

    /** The media type of an object whose store keeps none, which the service never guesses beyond. */
    static final String UNKNOWN_TYPE = "application/octet-stream";

    private final AttachmentRepository objects;
    private final Clock clock;

    public AttachmentService(AttachmentRepository objects, Clock clock) {
        this.objects = objects;
        this.clock = clock;
    }

    /**
     * Uploads {@code upload} into the bucket of the scope of identity
     * {@code scopeId}, as {@code uploader}. Where its object stands already,
     * nothing is written and the object answers as it stands, its metadata
     * those of the first upload; else the bucket is laid down where it is
     * absent, and the bytes are written with their SHA-256 as their S3
     * checksum and with their metadata, on the condition that no object
     * stands at their key, so that of two uploads of the same bytes at the
     * same moment the first stands and the second finds it.
     */
    @PermissionsAllowed(value = DocumentService.PERMISSION_ATTACHMENT_UPLOAD, permission = ScopePermission.class,
        params = "scope")
    public Uploaded upload(String scope, UUID scopeId, String uploader, AttachmentUpload upload) {
        AttachmentLocation location = AttachmentLocation.of(scopeId, upload.kind(), upload.sha256());
        Optional<AttachmentView> standing = stored(location, upload.kind(), upload.sha256());
        if (standing.isPresent()) {
            return new Uploaded(standing.get(), false);
        }
        objects.createBucket(location.bucket());
        if (!objects.put(location, upload.bytes(), checksum(upload.sha256()), upload.contentType(),
                metadata(upload, uploader))) {
            return new Uploaded(stored(location, upload.kind(), upload.sha256()).orElseThrow(() ->
                new IllegalStateException("the store refused the write because an object stood at its key, and "
                    + "answers none there")), false);
        }
        return new Uploaded(new AttachmentView(upload.kind(), upload.sha256(), upload.size(), upload.contentType(),
            upload.fileName(), objects.target(location)), true);
    }

    /**
     * The object of {@code kind} and digest {@code sha256} in the bucket of
     * the scope of identity {@code scopeId}, read with one metadata request;
     * empty where the bucket or the object is absent.
     */
    @PermissionsAllowed(value = DocumentService.PERMISSION_READ, permission = ScopePermission.class,
        params = "scope")
    public Optional<AttachmentView> locate(String scope, UUID scopeId, AttachmentKind kind, String sha256) {
        return stored(AttachmentLocation.of(scopeId, kind, sha256), kind, sha256);
    }

    private Optional<AttachmentView> stored(AttachmentLocation location, AttachmentKind kind, String sha256) {
        return objects.head(location).map(head -> new AttachmentView(kind, sha256, head.size(),
            head.contentType() == null || head.contentType().isBlank() ? UNKNOWN_TYPE : head.contentType(),
            Optional.ofNullable(head.metadata().get(FILE_NAME)).flatMap(PercentEncoding::decode),
            objects.target(location)));
    }

    /** The metadata of a new object: its file name where it has one, its size, its uploader and the time. */
    private Map<String, String> metadata(AttachmentUpload upload, String uploader) {
        Map<String, String> metadata = new LinkedHashMap<>();
        upload.fileName().ifPresent(name -> metadata.put(FILE_NAME, PercentEncoding.encode(name)));
        metadata.put(SIZE, Long.toString(upload.size()));
        metadata.put(UPLOADED_BY, PercentEncoding.encode(uploader));
        metadata.put(UPLOADED_AT, Instant.now(clock).toString());
        return metadata;
    }

    /** The Base64 of the digest {@code sha256}, as the S3 checksum carries it. */
    static String checksum(String sha256) {
        return Base64.getEncoder().encodeToString(HexFormat.of().parseHex(sha256));
    }
}
