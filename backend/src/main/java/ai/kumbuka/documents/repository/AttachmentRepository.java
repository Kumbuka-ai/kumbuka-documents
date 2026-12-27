/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.repository;

import ai.kumbuka.documents.domain.AttachmentLocation;
import jakarta.annotation.PreDestroy;
import jakarta.enterprise.context.ApplicationScoped;
import org.jspecify.annotations.Nullable;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.ResponseInputStream;
import software.amazon.awssdk.core.checksums.RequestChecksumCalculation;
import software.amazon.awssdk.core.checksums.ResponseChecksumValidation;
import software.amazon.awssdk.core.exception.ApiCallTimeoutException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.BucketAlreadyExistsException;
import software.amazon.awssdk.services.s3.model.BucketAlreadyOwnedByYouException;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Response;
import software.amazon.awssdk.services.s3.model.S3Exception;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The attachment store, reached through its S3 API alone (REA-0001 S11): one
 * client of the AWS SDK for Java v2, path-style, since SeaweedFS keeps no
 * virtual host per bucket, signed with the one identity of the service
 * ({@link StoreSettings}). The SDK computes no checksum of its own and checks
 * none it is not asked to; the checksum of an object is the SHA-256 the
 * service computed while it spooled the bytes, sent with the object, and the
 * store checks the bytes against it.
 *
 * <p>The store is no part of the readiness of the service: the client opens
 * no connection before a call needs one, and a store that is down fails the
 * calls that reach it with the exception of the SDK, which the adapter
 * answers as an unexpected failure.
 */
@ApplicationScoped
public class AttachmentRepository {

    /** The most keys one listing of a bucket answers, the most S3 answers with one {@code ListObjectsV2}. */
    public static final int LISTING_MAXIMUM = 1000;

    /** The shortest bound a request of the export is sent with: one millisecond, the unit of the SDK's timer. */
    public static final Duration SHORTEST = Duration.ofMillis(1);

    private static final int ABSENT = 404;
    private static final int STANDING = 412;
    private static final Duration CONNECT = Duration.ofSeconds(3);
    private static final Duration READ = Duration.ofSeconds(60);

    private final S3Client client;
    private final String readUrl;

    public AttachmentRepository(StoreSettings settings) {
        this.client = S3Client.builder()
            .endpointOverride(settings.endpoint())
            .region(Region.of(settings.region()))
            .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create(settings.accessKey(),
                settings.secretKey())))
            .forcePathStyle(true)
            .requestChecksumCalculation(RequestChecksumCalculation.WHEN_REQUIRED)
            .responseChecksumValidation(ResponseChecksumValidation.WHEN_REQUIRED)
            .httpClient(UrlConnectionHttpClient.builder().connectionTimeout(CONNECT).socketTimeout(READ).build())
            .build();
        this.readUrl = settings.readUrl().endsWith("/")
            ? settings.readUrl().substring(0, settings.readUrl().length() - 1) : settings.readUrl();
    }

    @PreDestroy
    void close() {
        client.close();
    }

    /**
     * The object at {@code location} as the store keeps it, read with one
     * metadata request ({@code HEAD}); empty where its bucket or the object
     * is absent.
     */
    public Optional<Head> head(AttachmentLocation location) {
        try {
            HeadObjectResponse head = client.headObject(request -> request.bucket(location.bucket())
                .key(location.key()));
            return Optional.of(new Head(head.contentType(), head.contentLength(), head.metadata()));
        } catch (S3Exception failed) {
            if (failed.statusCode() == ABSENT) {
                return Optional.empty();
            }
            throw failed;
        }
    }

    /**
     * Lays down {@code bucket} where it is absent. A bucket that stands, or
     * that a second upload into the same scope lays down at the same moment,
     * is no failure.
     */
    public void createBucket(String bucket) {
        if (stands(bucket)) {
            return;
        }
        try {
            client.createBucket(request -> request.bucket(bucket));
        } catch (BucketAlreadyOwnedByYouException | BucketAlreadyExistsException laidDownMeanwhile) {
            // Another upload into the scope laid it down at the same moment: it stands, as asked.
        }
    }

    /** Whether {@code bucket} stands, asked with one {@code HEAD}. */
    private boolean stands(String bucket) {
        try {
            client.headBucket(request -> request.bucket(bucket));
            return true;
        } catch (S3Exception failed) {
            if (failed.statusCode() == ABSENT) {
                return false;
            }
            throw failed;
        }
    }

    /**
     * Writes the bytes of {@code bytes} to {@code location} where no object
     * stands there ({@code If-None-Match: *}), with {@code sha256}, the
     * Base64 of their SHA-256, as their S3 checksum, which the store checks
     * the bytes against ({@code x-amz-checksum-sha256}), and with
     * {@code contentType} and {@code metadata}. Answers whether it wrote
     * them: false where an object stood at the location already, which then
     * keeps its bytes and its metadata.
     */
    public boolean put(AttachmentLocation location, Path bytes, String sha256, String contentType,
                       Map<String, String> metadata) {
        try {
            client.putObject(request -> request.bucket(location.bucket()).key(location.key()).ifNoneMatch("*")
                .checksumSHA256(sha256).contentType(contentType).metadata(metadata), RequestBody.fromFile(bytes));
            return true;
        } catch (S3Exception refused) {
            if (refused.statusCode() == STANDING) {
                return false;
            }
            throw refused;
        }
    }

    /**
     * Lays down {@code bucket} where it is absent, as
     * {@link #createBucket(String)} does, its requests -- the {@code HEAD}
     * and, where the bucket is absent, the {@code CreateBucket} -- cut off
     * together once {@code within} has passed ({@code apiCallTimeout}, each
     * request bounded by what is left of it); for the archive of an export
     * alone. Answers {@link Bounded#WRITTEN} where the bucket stands, and
     * {@link Bounded#OVERDUE} where a request was cut off or what was left was
     * shorter than {@link #SHORTEST} and no request was sent.
     */
    public Bounded createBucket(String bucket, Duration within) {
        long end = System.nanoTime() + within.toNanos();
        try {
            if (spent(within)) {
                return Bounded.OVERDUE;
            }
            if (standsWithin(bucket, within)) {
                return Bounded.WRITTEN;
            }
            Duration left = Duration.ofNanos(end - System.nanoTime());
            if (spent(left)) {
                return Bounded.OVERDUE;
            }
            client.createBucket(request -> request.bucket(bucket)
                .overrideConfiguration(call -> call.apiCallTimeout(left)));
            return Bounded.WRITTEN;
        } catch (BucketAlreadyOwnedByYouException | BucketAlreadyExistsException laidDownMeanwhile) {
            return Bounded.WRITTEN;
        } catch (ApiCallTimeoutException cutOff) {
            return Bounded.OVERDUE;
        }
    }

    /** Whether {@code bucket} stands, asked with one {@code HEAD} cut off once {@code within} has passed. */
    private boolean standsWithin(String bucket, Duration within) {
        try {
            client.headBucket(request -> request.bucket(bucket)
                .overrideConfiguration(call -> call.apiCallTimeout(within)));
            return true;
        } catch (S3Exception failed) {
            if (failed.statusCode() == ABSENT) {
                return false;
            }
            throw failed;
        }
    }

    /**
     * Whether {@code within} is too short to bound a request: shorter than
     * {@link #SHORTEST}. The SDK cuts {@code apiCallTimeout} to whole
     * milliseconds and runs no timer at all for a bound of none, so a bound
     * below one millisecond would leave the request unbounded; it counts as
     * passed instead, and is never rounded up.
     */
    private static boolean spent(Duration within) {
        return within.compareTo(SHORTEST) < 0;
    }

    /**
     * Writes the bytes of {@code bytes} to {@code location} as {@link #put}
     * does, without metadata, the whole request -- its connection, the
     * transfer of its bytes and every retry -- cut off once {@code within}
     * has passed ({@code apiCallTimeout}); for the archive of an export alone,
     * the attachments keep {@link #put}. Answers {@link Bounded#WRITTEN},
     * {@link Bounded#STANDING} where an object stood at the location already,
     * or {@link Bounded#OVERDUE} where the request was cut off, or
     * {@code within} was shorter than {@link #SHORTEST} and no request was
     * sent; a request cut off leaves open whether the store wrote the object.
     */
    public Bounded put(AttachmentLocation location, Path bytes, String sha256, String contentType, Duration within) {
        if (spent(within)) {
            return Bounded.OVERDUE;
        }
        try {
            client.putObject(request -> request.bucket(location.bucket()).key(location.key()).ifNoneMatch("*")
                .checksumSHA256(sha256).contentType(contentType)
                .overrideConfiguration(call -> call.apiCallTimeout(within)), RequestBody.fromFile(bytes));
            return Bounded.WRITTEN;
        } catch (ApiCallTimeoutException cutOff) {
            return Bounded.OVERDUE;
        } catch (S3Exception refused) {
            if (refused.statusCode() == STANDING) {
                return Bounded.STANDING;
            }
            throw refused;
        }
    }

    /**
     * Deletes the object at {@code location} as {@link #delete(AttachmentLocation)}
     * does, the whole request cut off once {@code within} has passed
     * ({@code apiCallTimeout}), which fails it with the exception of the SDK;
     * for the archive of an export alone. Where {@code within} is shorter
     * than {@link #SHORTEST}, no request is sent and nothing is deleted.
     */
    public void delete(AttachmentLocation location, Duration within) {
        if (spent(within)) {
            return;
        }
        client.deleteObject(request -> request.bucket(location.bucket()).key(location.key())
            .overrideConfiguration(call -> call.apiCallTimeout(within)));
    }

    /**
     * One listing of {@code bucket} ({@code ListObjectsV2}): at most
     * {@value #LISTING_MAXIMUM} keys that begin with {@code prefix}, in the
     * order of the store, the order of their bytes in UTF-8, each after
     * {@code startAfter} where one is given, with the size and the time of the
     * last change the store lists for each; empty where the bucket is absent,
     * which is not laid down.
     */
    public Optional<Listing> list(String bucket, String prefix, Optional<String> startAfter) {
        try {
            ListObjectsV2Response listed = client.listObjectsV2(request -> {
                request.bucket(bucket).prefix(prefix).maxKeys(LISTING_MAXIMUM);
                startAfter.ifPresent(request::startAfter);
            });
            return Optional.of(new Listing(listed.contents().stream()
                .map(object -> new Listed(object.key(), object.size(), object.lastModified())).toList(),
                Boolean.TRUE.equals(listed.isTruncated())));
        } catch (S3Exception failed) {
            if (failed.statusCode() == ABSENT) {
                return Optional.empty();
            }
            throw failed;
        }
    }

    /**
     * One listing of {@code bucket} as {@link #list(String, String, Optional)}
     * reads it, the whole request -- its connection, its answer and every
     * retry -- cut off once {@code within} has passed ({@code apiCallTimeout}),
     * which fails it with the exception of the SDK; for the deletion of the
     * archive of an export job alone. Where {@code within} is shorter than
     * {@link #SHORTEST}, no request is sent and it fails the same way, so that
     * a listing never sent is never taken for an absent bucket.
     */
    public Optional<Listing> list(String bucket, String prefix, Optional<String> startAfter, Duration within) {
        if (spent(within)) {
            throw ApiCallTimeoutException.create(within.toMillis());
        }
        try {
            ListObjectsV2Response listed = client.listObjectsV2(request -> {
                request.bucket(bucket).prefix(prefix).maxKeys(LISTING_MAXIMUM)
                    .overrideConfiguration(call -> call.apiCallTimeout(within));
                startAfter.ifPresent(request::startAfter);
            });
            return Optional.of(new Listing(listed.contents().stream()
                .map(object -> new Listed(object.key(), object.size(), object.lastModified())).toList(),
                Boolean.TRUE.equals(listed.isTruncated())));
        } catch (S3Exception failed) {
            if (failed.statusCode() == ABSENT) {
                return Optional.empty();
            }
            throw failed;
        }
    }

    /**
     * Opens the object at {@code location} for reading ({@code GetObject}):
     * its bytes as the store sends them and their number, as the store
     * answered it; empty where its bucket or the object is absent. The
     * request is cut off once {@code within} has passed until the store has
     * answered ({@code apiCallTimeout}), which fails it with the exception of
     * the SDK, as it does where {@code within} is shorter than
     * {@link #SHORTEST}; the bytes are then read without a bound of their
     * whole, each read bounded by the socket timeout of the client (60
     * seconds). For the fetch of the archive of an export alone: the
     * attachments are delivered through the redirect ({@link #target}).
     */
    public Optional<Opened> open(AttachmentLocation location, Duration within) {
        if (spent(within)) {
            throw ApiCallTimeoutException.create(within.toMillis());
        }
        try {
            ResponseInputStream<GetObjectResponse> stream = client.getObject(request -> request
                .bucket(location.bucket()).key(location.key())
                .overrideConfiguration(call -> call.apiCallTimeout(within)));
            return Optional.of(opened(stream));
        } catch (S3Exception failed) {
            if (failed.statusCode() == ABSENT) {
                return Optional.empty();
            }
            throw failed;
        }
    }

    /**
     * The object {@code stream} answers, with the number of bytes the store
     * answered for it; where the store answered none, the connection is
     * dropped and the stream closed, also where dropping it fails, and the
     * opening fails.
     *
     * @throws IllegalStateException where the answer carries no number of bytes
     */
    static Opened opened(ResponseInputStream<GetObjectResponse> stream) {
        Long size = stream.response().contentLength();
        if (size == null) {
            try {
                stream.abort();
            } finally {
                try {
                    stream.close();
                } catch (IOException unclosed) {
                    // The answer without its number of bytes is the failure reported.
                }
            }
            throw new IllegalStateException("the store answered an object without its number of bytes");
        }
        return new Opened(stream, size);
    }

    /** Deletes the object at {@code location} ({@code DeleteObject}); its bucket stays. */
    public void delete(AttachmentLocation location) {
        client.deleteObject(request -> request.bucket(location.bucket()).key(location.key()));
    }

    /** Where the read access of the store serves the object at {@code location}: its base URL, the bucket, the key. */
    public URI target(AttachmentLocation location) {
        return URI.create(readUrl + "/" + location.bucket() + "/" + location.key());
    }

    /** What became of a write of the archive of an export whose whole request is bounded in time. */
    public enum Bounded {
        /** The store wrote the object. */
        WRITTEN,
        /** An object stood at the location already, which keeps its bytes. */
        STANDING,
        /** The request was cut off at its bound, or never sent: whether the store wrote the object is open. */
        OVERDUE
    }

    /**
     * An object opened for reading: its bytes, read once, and their number.
     * Read to its end, {@link #content} is closed; a read that ends before
     * calls {@link #abort} first, which drops the connection instead of
     * reading the rest of the bytes, and closes it after.
     */
    public static final class Opened {

        private final ResponseInputStream<GetObjectResponse> stream;
        private final long size;

        Opened(ResponseInputStream<GetObjectResponse> stream, long size) {
            this.stream = stream;
            this.size = size;
        }

        /** The bytes of the object as the store sends them. */
        public InputStream content() {
            return stream;
        }

        /** Their number, as the store answered it ({@code Content-Length}). */
        public long size() {
            return size;
        }

        /** Drops the connection of a read that ends before the end of the bytes. */
        public void abort() {
            stream.abort();
        }
    }

    /**
     * The metadata of an object as the store keeps them.
     *
     * @param contentType its media type; null where the store keeps none
     * @param size        its number of bytes
     * @param metadata    its user metadata, the keys in lower case without {@code x-amz-meta-}
     */
    public record Head(@Nullable String contentType, long size, Map<String, String> metadata) {

        public Head {
            metadata = Map.copyOf(metadata);
        }
    }

    /**
     * One listing of a bucket.
     *
     * @param objects   the keys listed, in the order of the store
     * @param truncated whether the store holds further keys of the prefix after the last one listed
     */
    public record Listing(List<Listed> objects, boolean truncated) {

        public Listing {
            objects = List.copyOf(objects);
        }
    }

    /**
     * A key as a listing names it.
     *
     * @param key          the key in the bucket
     * @param size         the number of bytes of its object
     * @param lastModified when the store last wrote it
     */
    public record Listed(String key, long size, Instant lastModified) {
    }
}
