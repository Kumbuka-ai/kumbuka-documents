/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import ai.kumbuka.documents.repository.AttachmentRepository;
import ai.kumbuka.documents.repository.EdgeRepository;
import ai.kumbuka.documents.repository.ScopeAccessRepository;
import ai.kumbuka.documents.tenancy.TenantContext;
import io.quarkus.security.PermissionsAllowed;
import jakarta.enterprise.context.ApplicationScoped;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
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
 * <p>The gate of the four calls on the store: an upload under
 * {@code documents.attachment.upload}, a write; the lookup of a delivery
 * under {@code documents.content.read}; the query of the unreferenced objects
 * and the erasure of one, both under {@code documents.attachment.erase}, of
 * the class destroy, and both reserved for a person acting directly by the
 * one rule of the reserved path ({@link DocumentService#requireDirect}), held
 * first in their bodies. Each permission is checked by the security layer
 * against the scope the call addresses before the body runs. The class is not
 * transactional: the permission check reads the platform's read contract in a
 * transaction of its own, and every read of a table -- the lock of the scope,
 * the reference index -- is a short transaction of its own that ends before
 * the next request to the store, so that no call holds a database connection
 * while it waits for the store.
 *
 * <p><strong>The unreferenced objects.</strong> The query reads the keys of
 * the bucket of the scope under {@code file/} and under {@code image/}, in
 * this order and each in the order of the store, through listings of at most
 * {@value AttachmentRepository#LISTING_MAXIMUM} keys; a key under
 * {@code export/}, and a key that is not exactly a kind and a digest, is
 * never shown ({@link AttachmentLocation#object}). For each listing it asks
 * the reference index once which of the listed objects a section of the scope
 * names -- one statement for the listing, none for a listing without an
 * object -- and shows the others, without a metadata request per object.
 * A call reads at most {@value #LISTINGS} listings: where it has read them
 * and its page is not full, it answers the objects it found, none among them,
 * and a cursor. It answers no cursor only where it has read the bucket to its
 * end; an absent bucket is an empty last page, and is not laid down. The one
 * exception: where its ten listings hold nothing but keys outside the form,
 * all of them before the first key an object can have, no cursor can be
 * written ({@link #floor} finds none) and the call fails; the service writes
 * no such key.
 *
 * <p><strong>The erasure.</strong> After the permission and the reserved
 * path, an erasure decides the lock and the retirement of the scope
 * ({@code SCOPE_LOCKED}), then the object ({@code NOT_FOUND} where the bucket
 * or the object is absent), then the references: the sections of the scope
 * that name the object, read in a transaction of their own right before the
 * object is deleted, refuse the erasure with {@code ATTACHMENT_REFERENCED},
 * whatever the state of their document. Nothing holds a write of a section
 * back meanwhile (REA-0001 S11; the sections concept, section 21): a
 * reference committed before that read refuses the erasure, and a reference
 * committed after it names an absent object, as a reference written after
 * the erasure would. The bucket stays, empty or not.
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

    /** The most listings of the store one query of the unreferenced objects reads (REA-0001 S11). */
    public static final int LISTINGS = 10;

    /** The media type of an object whose store keeps none, which the service never guesses beyond. */
    static final String UNKNOWN_TYPE = "application/octet-stream";

    /** The kinds in the order of their keys in the store, {@code file/} before {@code image/}. */
    private static final List<AttachmentKind> KEY_ORDER = List.of(AttachmentKind.FILE, AttachmentKind.IMAGE);

    /** The digits of a digest in a key, in their order. */
    private static final String DIGITS = "0123456789abcdef";

    /** The length of a digest in a key. */
    private static final int DIGEST_LENGTH = 64;

    private final AttachmentRepository objects;
    private final EdgeRepository references;
    private final ScopeAccessRepository scopes;
    private final TenantContext tenants;
    private final Clock clock;

    public AttachmentService(AttachmentRepository objects, EdgeRepository references, ScopeAccessRepository scopes,
                             TenantContext tenants, Clock clock) {
        this.objects = objects;
        this.references = references;
        this.scopes = scopes;
        this.tenants = tenants;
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

    /**
     * One page of the objects of the bucket of the scope of identity
     * {@code scopeId} that no section of that scope names, in the order of
     * their keys, after the key the cursor of {@code request} carries, and
     * the cursor of the next page where the call has not read the bucket to
     * its end. The facts of the call are held against the reserved path first.
     *
     * @param scope   the slug of the scope, as the call addresses it, which the cursor binds
     * @param scopeId the technical identity of that scope, as the directory resolved it
     * @param request the page asked for
     * @param facts   the facts of the call, where they could be established
     */
    @PermissionsAllowed(value = DocumentService.PERMISSION_ATTACHMENT_ERASE, permission = ScopePermission.class,
        params = "scope")
    public Page<UnreferencedObject> unreferenced(String scope, UUID scopeId, UnreferencedRequest request,
                                                 Optional<CallFacts> facts) {
        DocumentService.requireDirect(facts);
        Walk walk = new Walk(scope, scopeId, request);
        for (AttachmentKind kind : KEY_ORDER) {
            Optional<Page<UnreferencedObject>> answered = walk.through(kind);
            if (answered.isPresent()) {
                return answered.get();
            }
        }
        return new Page<>(walk.found, Optional.empty());
    }

    /**
     * One query of the unreferenced objects on its way through the bucket:
     * the last key it considered, the objects it found and the listings it
     * read so far.
     */
    private final class Walk {

        private final String scope;
        private final UUID scopeId;
        private final String bucket;
        private final UnreferencedRequest request;
        private final List<UnreferencedObject> found = new ArrayList<>();
        private Optional<String> position;
        private int listings;

        Walk(String scope, UUID scopeId, UnreferencedRequest request) {
            this.scope = scope;
            this.scopeId = scopeId;
            this.bucket = AttachmentLocation.bucket(scopeId);
            this.request = request;
            this.position = request.after().map(UnreferencedCursor::lastKey);
        }

        /**
         * Reads the keys of {@code kind} after the position, listing by
         * listing; answers the page where the call ends within them, empty
         * where it goes on with the next kind.
         */
        Optional<Page<UnreferencedObject>> through(AttachmentKind kind) {
            String prefix = kind.spelled() + "/";
            if (position.filter(key -> !key.startsWith(prefix) && key.compareTo(prefix) > 0).isPresent()) {
                return Optional.empty();
            }
            Optional<String> after = position.filter(key -> key.startsWith(prefix));
            boolean more = true;
            while (more) {
                if (listings == LISTINGS) {
                    return Optional.of(new Page<>(found, Optional.of(cursor(scope, position.orElseThrow()))));
                }
                listings++;
                Optional<AttachmentRepository.Listing> listing = objects.list(bucket, prefix, after);
                if (listing.isEmpty()) {
                    return Optional.of(new Page<>(found, Optional.empty()));
                }
                Optional<Page<UnreferencedObject>> full = considered(kind, listing.get());
                if (full.isPresent()) {
                    return full;
                }
                more = listing.get().truncated() && !listing.get().objects().isEmpty();
                after = position;
            }
            return Optional.empty();
        }

        /**
         * Considers the keys of {@code listing} in their order, matched
         * against the reference index with one statement; answers the page
         * where it fills, with the cursor where the bucket goes on.
         */
        private Optional<Page<UnreferencedObject>> considered(AttachmentKind kind,
                                                              AttachmentRepository.Listing listing) {
            List<AttachmentRepository.Listed> keys = listing.objects();
            List<AttachmentObject> listed = keys.stream()
                .flatMap(key -> AttachmentLocation.object(key.key()).stream()).toList();
            Set<AttachmentObject> named = listed.isEmpty() ? Set.of() : references.referenced(scopeId, listed);
            for (int at = 0; at < keys.size(); at++) {
                AttachmentRepository.Listed key = keys.get(at);
                position = Optional.of(key.key());
                Optional<AttachmentObject> object = AttachmentLocation.object(key.key())
                    .filter(standing -> !named.contains(standing));
                if (object.isPresent()) {
                    found.add(new UnreferencedObject(kind, object.get().sha256(), key.size(), key.lastModified()));
                }
                if (object.isPresent() && found.size() == request.size()) {
                    boolean end = at == keys.size() - 1 && !listing.truncated()
                        && kind == KEY_ORDER.get(KEY_ORDER.size() - 1);
                    return Optional.of(new Page<>(found, end ? Optional.empty()
                        : Optional.of(cursor(scope, key.key()))));
                }
            }
            return Optional.empty();
        }
    }

    /**
     * Erases the object of {@code kind} and digest {@code sha256} from the
     * bucket of the scope of identity {@code scopeId}, in the order of the
     * class: the reserved path, the lock of the scope, the object, the
     * references (see the class). Answers the object erased.
     *
     * @param scope   the slug of the scope, as the call addresses it
     * @param scopeId the technical identity of that scope, as the directory resolved it
     * @param caller  the acting subject, for whom the lock of the scope is read
     * @param object  the kind and the digest of the object
     * @param prefix  the address of the scope, {@code <scheme>://<scope>/}, which the address of each of its
     *                sections begins with
     * @param facts   the facts of the call, where they could be established
     * @throws DocumentsException {@code ATTACHMENT_REFERENCED} with the complete addresses of the sections that
     *                            name the object, each once, in the order of their code points
     */
    @PermissionsAllowed(value = DocumentService.PERMISSION_ATTACHMENT_ERASE, permission = ScopePermission.class,
        params = "scope")
    public AttachmentObject erase(String scope, UUID scopeId, String caller, AttachmentObject object, String prefix,
                                  Optional<CallFacts> facts) {
        DocumentService.requireDirect(facts);
        Scope target = scopes.findAs(caller, scope)
            .orElseThrow(() -> new DocumentsException(DocumentsException.Reason.NOT_FOUND));
        if (target.locked() || target.archived()) {
            throw new DocumentsException(DocumentsException.Reason.SCOPE_LOCKED);
        }
        AttachmentKind kind = AttachmentKind.parse(object.kind()).orElseThrow(() ->
            new IllegalArgumentException("an erasure names a kind of the store"));
        AttachmentLocation location = AttachmentLocation.of(scopeId, kind, object.sha256());
        if (objects.head(location).isEmpty()) {
            throw new DocumentsException(DocumentsException.Reason.NOT_FOUND);
        }
        List<String> naming = references.naming(scopeId, object).stream().map(path -> prefix + path).distinct()
            .sorted(AttachmentService::byCodePoint).toList();
        if (!naming.isEmpty()) {
            throw DocumentsException.referenced(naming);
        }
        objects.delete(location);
        return object;
    }

    /**
     * The cursor that goes on after {@code key}, the last key considered: the
     * key itself where it names an object, else the greatest key of an object
     * at or before it ({@link #floor}), so that the cursor never carries a key
     * outside the form and the next listing hands out no object twice and
     * loses none.
     */
    private String cursor(String scope, String key) {
        return new UnreferencedCursor(tenants.current(), scope, floor(key).orElseThrow(() ->
            new IllegalStateException("the bucket holds more keys before its first object than a call reads")))
            .write();
    }

    /**
     * The greatest key of the form of an object, a kind and 64 digits, that is
     * at or before {@code key} in the order of the store; empty where none is.
     * Every key of the store this query reads begins with a kind and a slash.
     */
    static Optional<String> floor(String key) {
        int slash = key.indexOf('/');
        AttachmentKind kind = AttachmentKind.parse(key.substring(0, slash)).orElseThrow(() ->
            new IllegalArgumentException("the key lies under no kind"));
        Optional<String> within = floorDigest(key.substring(slash + 1)).map(digest -> kind.spelled() + "/" + digest);
        if (within.isPresent() || KEY_ORDER.indexOf(kind) == 0) {
            return within;
        }
        return Optional.of(KEY_ORDER.get(KEY_ORDER.indexOf(kind) - 1).spelled() + "/"
            + "f".repeat(DIGEST_LENGTH));
    }

    /** The greatest text of 64 digits that is at or before {@code text} in the order of characters. */
    private static Optional<String> floorDigest(String text) {
        int digits = 0;
        while (digits < Math.min(text.length(), DIGEST_LENGTH) && DIGITS.indexOf(text.charAt(digits)) >= 0) {
            digits++;
        }
        if (digits == DIGEST_LENGTH) {
            return Optional.of(text.substring(0, DIGEST_LENGTH));
        }
        if (digits < text.length()) {
            Optional<Character> below = below(text.charAt(digits));
            if (below.isPresent()) {
                return Optional.of(text.substring(0, digits) + below.get() + "f".repeat(DIGEST_LENGTH - digits - 1));
            }
        }
        for (int at = digits - 1; at >= 0; at--) {
            Optional<Character> below = below(text.charAt(at));
            if (below.isPresent()) {
                return Optional.of(text.substring(0, at) + below.get() + "f".repeat(DIGEST_LENGTH - at - 1));
            }
        }
        return Optional.empty();
    }

    /** The greatest digit that comes before the character {@code character}; empty where none does. */
    private static Optional<Character> below(char character) {
        for (int at = DIGITS.length() - 1; at >= 0; at--) {
            if (DIGITS.charAt(at) < character) {
                return Optional.of(DIGITS.charAt(at));
            }
        }
        return Optional.empty();
    }

    /** The order of two addresses by their code points. */
    private static int byCodePoint(String first, String second) {
        return Arrays.compare(first.codePoints().toArray(), second.codePoints().toArray());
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
