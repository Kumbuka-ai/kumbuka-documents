/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.architecture;

import ai.kumbuka.documents.DatabaseResource;
import ai.kumbuka.documents.ObjectStoreResource;
import ai.kumbuka.documents.WithoutRealm;
import ai.kumbuka.documents.domain.AttachmentLocation;
import ai.kumbuka.documents.repository.AttachmentRepository;
import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.services.s3.model.S3Exception;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The guard of the integrity of the attachment store (REA-0001 S11: the
 * upload sends its checksum to the store), observed red on every build: the
 * store takes the bytes of an object only with the SHA-256 the service sends
 * as their S3 checksum. A write through the service's repository whose
 * checksum is not the digest of its bytes -- the defect of a digest computed
 * over other bytes than those sent -- is refused by the store, and nothing
 * stands at the key; the same write with the digest of its bytes is taken.
 * The digests are those of {@code abc} and of the empty text (FIPS 180-2,
 * appendix B.1), in Base64, written here.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@WithTestResource(ObjectStoreResource.class)
@TestProfile(WithoutRealm.class)
class AttachmentChecksumGuardIT {

    private static final String ABC = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";
    private static final String ABC_BASE64 = "ungWv48Bz+pBQUDeXa4iI7ADYaOWF3qctBD/YfIAFa0=";
    private static final String EMPTY_BASE64 = "47DEQpj8HBSa+/TImW+5JCeuQeRkm5NMpJWZG3hSuFU=";

    @Inject
    AttachmentRepository objects;

    @Test
    void the_store_takes_the_bytes_of_an_object_only_with_their_digest_as_checksum() throws IOException {
        String bucket = "scope-" + DatabaseResource.VISIBLE_ID;
        AttachmentLocation location = new AttachmentLocation(bucket, "file/" + ABC);
        Path bytes = Files.createTempFile("guard-", ".part");
        try {
            Files.writeString(bytes, "abc", StandardCharsets.US_ASCII);
            objects.createBucket(bucket);

            assertThatThrownBy(() -> objects.put(location, bytes, EMPTY_BASE64, "text/plain", Map.of()))
                .as("RED STATE, observed: a write whose checksum is the digest of other bytes is refused by the store")
                .isInstanceOfSatisfying(S3Exception.class, refused ->
                    assertThat(refused.statusCode()).as(refused.getMessage()).isEqualTo(400));
            assertThat(ObjectStoreResource.head(bucket, location.key())).as("nothing stands at the key").isEmpty();

            assertThat(objects.put(location, bytes, ABC_BASE64, "text/plain", Map.of())).isTrue();
            assertThat(ObjectStoreResource.bytes(bucket, location.key())).containsExactly('a', 'b', 'c');
            assertThat(objects.put(location, bytes, ABC_BASE64, "text/plain", Map.of()))
                .as("a second write at a key that stands is not taken").isFalse();
        } finally {
            Files.deleteIfExists(bytes);
        }
    }
}
