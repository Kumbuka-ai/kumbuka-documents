/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.contract;

import ai.kumbuka.documents.DatabaseResource;
import ai.kumbuka.documents.ObjectStoreResource;
import ai.kumbuka.documents.WithoutRealm;
import ai.kumbuka.documents.domain.AttachmentLocation;
import ai.kumbuka.documents.repository.AttachmentRepository;
import ai.kumbuka.documents.repository.StoreSettings;
import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.services.s3.model.S3Exception;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The identity of operation (REA-0001 S11): an identity that reads, writes and
 * lists the buckets of the scopes and holds no administration right writes
 * through the service's repository into a bucket that stands: the call that
 * lays a bucket down where it is absent passes without a failure, the object
 * is written with its checksum and read back with one {@code HEAD}, listed
 * as the query of the unreferenced objects lists a bucket, and deleted as an
 * erasure deletes an object, the bucket standing on. The same identity is
 * refused where a bucket would have to be laid down, which shows that it
 * holds no {@code Admin}. Against SeaweedFS; the digest of {@code abc}
 * and its Base64 are those of FIPS 180-2, appendix B.1, written here.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@WithTestResource(ObjectStoreResource.class)
@TestProfile(WithoutRealm.class)
class StoreIdentityIT {

    private static final String ABC = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";
    private static final String ABC_BASE64 = "ungWv48Bz+pBQUDeXa4iI7ADYaOWF3qctBD/YfIAFa0=";

    @Test
    void an_identity_without_admin_writes_into_a_bucket_that_stands_and_cannot_lay_one_down() throws IOException {
        String bucket = "scope-" + UUID.randomUUID();
        ObjectStoreResource.lay(bucket, "file/seed", "seed".getBytes(StandardCharsets.US_ASCII), "text/plain");
        AttachmentRepository plain = new AttachmentRepository(plainSettings());
        AttachmentLocation location = new AttachmentLocation(bucket, "file/" + ABC);
        Path bytes = Files.createTempFile("identity-", ".part");
        try {
            Files.writeString(bytes, "abc", StandardCharsets.US_ASCII);

            plain.createBucket(bucket);
            assertThat(plain.put(location, bytes, ABC_BASE64, "text/plain", Map.of("size", "3"))).isTrue();
            assertThat(plain.head(location)).hasValueSatisfying(head -> {
                assertThat(head.size()).isEqualTo(3);
                assertThat(head.contentType()).isEqualTo("text/plain");
                assertThat(head.metadata()).containsEntry("size", "3");
            });
            assertThat(ObjectStoreResource.bytes(bucket, location.key())).containsExactly('a', 'b', 'c');
            assertThat(plain.list(bucket, "file/", Optional.empty())).hasValueSatisfying(listing -> {
                assertThat(listing.objects()).extracting(AttachmentRepository.Listed::key)
                    .containsExactly(location.key(), "file/seed");
                assertThat(listing.truncated()).isFalse();
            });
            assertThat(plain.list(bucket, "file/", Optional.of(location.key()))).hasValueSatisfying(listing ->
                assertThat(listing.objects()).extracting(AttachmentRepository.Listed::key)
                    .as("the listing goes on after a key").containsExactly("file/seed"));
            plain.delete(location);
            assertThat(ObjectStoreResource.keys(bucket)).as("the object is erased, its bucket stands on")
                .containsExactly("file/seed");
            assertThat(ObjectStoreResource.stands(bucket)).isTrue();

            String absent = "scope-" + UUID.randomUUID();
            assertThatThrownBy(() -> plain.createBucket(absent)).as("the identity holds no Admin")
                .isInstanceOfSatisfying(S3Exception.class, refused -> assertThat(refused.statusCode()).isEqualTo(403));
        } finally {
            Files.deleteIfExists(bytes);
        }
    }

    private static StoreSettings plainSettings() {
        return new StoreSettings() {
            @Override
            public URI endpoint() {
                return URI.create(ObjectStoreResource.endpoint());
            }

            @Override
            public String region() {
                return ObjectStoreResource.REGION;
            }

            @Override
            public String accessKey() {
                return ObjectStoreResource.PLAIN_ACCESS_KEY;
            }

            @Override
            public String secretKey() {
                return ObjectStoreResource.PLAIN_SECRET_KEY;
            }

            @Override
            public String readUrl() {
                return ObjectStoreResource.endpoint();
            }
        };
    }
}
