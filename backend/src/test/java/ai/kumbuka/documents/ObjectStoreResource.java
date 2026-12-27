/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents;

import io.quarkus.test.common.QuarkusTestResourceLifecycleManager;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.images.builder.Transferable;
import org.testcontainers.utility.DockerImageName;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.awscore.retry.AwsRetryStrategy;
import software.amazon.awssdk.core.checksums.RequestChecksumCalculation;
import software.amazon.awssdk.core.checksums.ResponseChecksumValidation;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.retries.api.RetryStrategy;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.model.S3Object;

import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * SeaweedFS in a container for the integration tests of the attachment store
 * (REA-0001 S11), its image pinned, reached through its S3 API alone, as the
 * service reaches it.
 *
 * <p><strong>The identities.</strong> The service reaches the store with one
 * identity, with the test credentials below, which are no secret. It holds
 * no administration right over the store: neither over its configuration nor
 * over any bucket but the buckets of the scopes, {@code scope-*}. SeaweedFS
 * 4.58 lays down a bucket only for an identity that holds {@code Admin} over
 * it (weed/s3api/s3api_server.go, the route of {@code PUT} on a bucket), and
 * the service lays down the bucket of a scope at the first upload into it, so
 * the identity holds {@code Admin} limited to the buckets {@code scope-*}
 * besides reading, writing and listing them; that limit is the narrowest the
 * store admits for laying down a bucket. The tests read the store with the
 * same identity. A second identity, {@link #PLAIN_ACCESS_KEY}, reads, writes
 * and lists the buckets {@code scope-*} and holds no {@code Admin} at all:
 * the identity of a deployment whose buckets stand before the first upload
 * (REA-0001 S11), which a test drives the service's repository with.
 *
 * <p><strong>Volumes.</strong> SeaweedFS keeps every bucket as a collection
 * of volumes of its own and grows several volumes for a new one; with 16
 * volume slots, the first write into a bucket laid down once the slots were
 * taken was refused with {@code 500 InternalError} ("No writable volumes and
 * no free volumes left", measured against 4.58). Measured against 4.58 as
 * well: ten buckets took seven volumes each. The container has 400 slots of
 * 64 MB, which are not preallocated, for the scopes the tests write in: with
 * 200, the tests of the export, each run of which lays the bucket of its scope
 * down, took the last slots, and the next write into a new bucket was refused
 * with {@code 500 InternalError} (measured in the checks of the pull request
 * that added them).
 *
 * <p><strong>Readiness.</strong> The container is ready once its S3 API
 * answers a write: an object is laid down in a bucket of its own before the
 * first test, its requests retried by the SDK with backoff, since the volumes
 * of the store are allocated only after the API is up.
 */
public class ObjectStoreResource implements QuarkusTestResourceLifecycleManager {

    /** The image of the store, pinned to one release. */
    public static final String IMAGE = "chrislusf/seaweedfs:4.58";

    /** The region the requests are signed for. */
    public static final String REGION = "us-east-1";

    /** The access key of the one identity; a test value, plainly no key of a deployment. */
    public static final String ACCESS_KEY = "documents-test-identity";

    /** Its secret; a test value, plainly no secret of a deployment. */
    public static final String SECRET_KEY = "test-only-not-a-secret";

    /** The access key of the identity without any administration right; a test value. */
    public static final String PLAIN_ACCESS_KEY = "documents-test-plain";

    /** Its secret; a test value, plainly no secret of a deployment. */
    public static final String PLAIN_SECRET_KEY = "test-only-plain-not-a-secret";

    private static final int S3_PORT = 8333;
    private static final String CONFIG = "/etc/seaweedfs/s3.json";
    private static final String IDENTITIES = "{\"identities\":[{\"name\":\"documents\",\"credentials\":[{"
        + "\"accessKey\":\"" + ACCESS_KEY + "\",\"secretKey\":\"" + SECRET_KEY + "\"}],\"actions\":["
        + "\"Read:scope-*\",\"Write:scope-*\",\"List:scope-*\",\"Admin:scope-*\"]},{\"name\":\"plain\","
        + "\"credentials\":[{\"accessKey\":\"" + PLAIN_ACCESS_KEY + "\",\"secretKey\":\"" + PLAIN_SECRET_KEY
        + "\"}],\"actions\":[\"Read:scope-*\",\"Write:scope-*\",\"List:scope-*\"]}]}";
    private static final String WARM_UP = "scope-store-warm-up";
    private static final Duration READY = Duration.ofSeconds(90);
    private static final int WARM_UP_ATTEMPTS = 20;

    private static GenericContainer<?> store;
    private static S3Client client;
    private static String endpoint;

    @Override
    public Map<String, String> start() {
        store = new GenericContainer<>(DockerImageName.parse(IMAGE))
            .withCommand("server", "-s3", "-s3.port=" + S3_PORT, "-s3.config=" + CONFIG, "-volume.max=400",
                "-master.volumeSizeLimitMB=64")
            .withCopyToContainer(Transferable.of(IDENTITIES), CONFIG)
            .withExposedPorts(S3_PORT)
            .waitingFor(Wait.forLogMessage(".*Start Seaweed S3 API Server.*", 1).withStartupTimeout(READY));
        store.start();
        endpoint = "http://" + store.getHost() + ":" + store.getMappedPort(S3_PORT);
        warmUp();
        client = client(AwsRetryStrategy.standardRetryStrategy());
        return Map.of(
            "documents.store.endpoint", endpoint,
            "documents.store.region", REGION,
            "documents.store.access-key", ACCESS_KEY,
            "documents.store.secret-key", SECRET_KEY,
            "documents.store.read-url", endpoint);
    }

    /**
     * Writes one object, through a client whose requests the SDK retries with
     * backoff while the store answers a failure of its own or no connection,
     * up to {@link #WARM_UP_ATTEMPTS} attempts.
     */
    private static void warmUp() {
        try (S3Client patient = client(AwsRetryStrategy.standardRetryStrategy().toBuilder()
                .maxAttempts(WARM_UP_ATTEMPTS).build())) {
            patient.createBucket(request -> request.bucket(WARM_UP));
            patient.putObject(request -> request.bucket(WARM_UP).key("ready"), RequestBody.fromString("ready"));
        }
    }

    private static S3Client client(RetryStrategy retries) {
        return S3Client.builder().endpointOverride(URI.create(endpoint)).region(Region.of(REGION))
            .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create(ACCESS_KEY, SECRET_KEY)))
            .forcePathStyle(true)
            .requestChecksumCalculation(RequestChecksumCalculation.WHEN_REQUIRED)
            .responseChecksumValidation(ResponseChecksumValidation.WHEN_REQUIRED)
            .overrideConfiguration(configuration -> configuration.retryStrategy(retries))
            .httpClient(UrlConnectionHttpClient.create()).build();
    }

    @Override
    public void stop() {
        if (client != null) {
            client.close();
        }
        if (store != null) {
            store.stop();
        }
    }

    /** The endpoint of the store's S3 API, which is the base URL of its read access in the tests as well. */
    public static String endpoint() {
        return endpoint;
    }

    /** The bucket of the scope of identity {@code scopeId}, as REA-0001 S11 names it: {@code scope-<uuid>}. */
    public static String bucket(String scopeId) {
        return "scope-" + scopeId;
    }

    /** The keys of the objects in {@code bucket}; none where the bucket is absent. */
    public static List<String> keys(String bucket) {
        try {
            return client.listObjectsV2(request -> request.bucket(bucket)).contents().stream().map(S3Object::key)
                .toList();
        } catch (S3Exception absent) {
            if (absent.statusCode() == 404) {
                return List.of();
            }
            throw absent;
        }
    }

    /** Whether {@code bucket} stands, asked with one HEAD on the bucket. */
    public static boolean stands(String bucket) {
        try {
            client.headBucket(request -> request.bucket(bucket));
            return true;
        } catch (S3Exception absent) {
            if (absent.statusCode() == 404) {
                return false;
            }
            throw absent;
        }
    }

    /** The object at {@code key} in {@code bucket} as the store keeps it, read with HEAD; empty where it is absent. */
    public static Optional<HeadObjectResponse> head(String bucket, String key) {
        try {
            return Optional.of(client.headObject(request -> request.bucket(bucket).key(key)));
        } catch (S3Exception absent) {
            if (absent.statusCode() == 404) {
                return Optional.empty();
            }
            throw absent;
        }
    }

    /** The bytes of the object at {@code key} in {@code bucket}. */
    public static byte[] bytes(String bucket, String key) {
        return client.getObjectAsBytes(request -> request.bucket(bucket).key(key)).asByteArray();
    }

    /** The bytes the read access serves at {@code target}, a URL below {@link #endpoint()}: its bucket and its key. */
    public static byte[] served(String target) {
        if (!target.startsWith(endpoint + "/")) {
            throw new IllegalStateException("the target " + target + " lies outside the store " + endpoint);
        }
        String path = target.substring(endpoint.length() + 1);
        int slash = path.indexOf('/');
        return bytes(path.substring(0, slash), path.substring(slash + 1));
    }

    /**
     * Lays down {@code bytes} of {@code contentType} at {@code key} in
     * {@code bucket}, the bucket first where it is absent, past the service:
     * for a test whose caller may not upload.
     */
    public static void lay(String bucket, String key, byte[] bytes, String contentType) {
        try {
            client.createBucket(request -> request.bucket(bucket));
        } catch (S3Exception standing) {
            if (standing.statusCode() != 409) {
                throw standing;
            }
        }
        client.putObject(request -> request.bucket(bucket).key(key).contentType(contentType),
            RequestBody.fromBytes(bytes));
    }

    /** Deletes the object at {@code key} in {@code bucket}, past the service: for a test that needs it gone. */
    public static void remove(String bucket, String key) {
        client.deleteObject(request -> request.bucket(bucket).key(key));
    }

    /** Writes {@code bytes} to {@code key} in {@code bucket} with {@code checksum} as their SHA-256 checksum. */
    public static void put(String bucket, String key, byte[] bytes, String checksum) {
        client.putObject(request -> request.bucket(bucket).key(key).checksumSHA256(checksum),
            RequestBody.fromBytes(bytes));
    }
}
