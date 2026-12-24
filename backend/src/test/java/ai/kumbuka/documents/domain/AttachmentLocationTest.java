/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import org.junit.jupiter.api.Test;

import java.util.HexFormat;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Where an object of the attachment store lies (REA-0001 S11): the bucket of a
 * scope named after its internal identity, {@code scope-} and the identity in
 * lower case, a valid S3 bucket name of 42 characters, and the key of the kind
 * and the digest. The expected names are written here from REA-0001 S11 and
 * the naming rules of S3 buckets, not taken from the class.
 */
class AttachmentLocationTest {

    private static final String DIGEST = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";

    @Test
    void the_bucket_is_named_after_the_identity_of_the_scope_in_lower_case() {
        UUID scope = new UUID(0x00000000ABCD4000L, 0x8000FEDCBA987654L);

        String bucket = AttachmentLocation.bucket(scope);

        assertThat(bucket).isEqualTo("scope-00000000-abcd-4000-8000-fedcba987654");
        assertThat(bucket).hasSize(42);
        assertThat(bucket).as("an S3 bucket name: 3 to 63 lower-case letters, digits, dots and hyphens, "
            + "a letter or a digit at both ends").matches("[a-z0-9][a-z0-9.-]{1,61}[a-z0-9]");
    }

    @Test
    void the_key_is_the_kind_and_the_digest() {
        UUID scope = UUID.fromString("00000000-0000-4000-8000-000000000010");

        assertThat(AttachmentLocation.of(scope, AttachmentKind.IMAGE, DIGEST))
            .isEqualTo(new AttachmentLocation("scope-00000000-0000-4000-8000-000000000010", "image/" + DIGEST));
        assertThat(AttachmentLocation.of(scope, AttachmentKind.FILE, DIGEST).key()).isEqualTo("file/" + DIGEST);
    }

    @Test
    void the_checksum_of_an_object_is_the_base64_of_its_digest() {
        // SHA-256 of "abc" (FIPS 180-2, appendix B.1) and its Base64.
        assertThat(AttachmentService.checksum(DIGEST)).isEqualTo("ungWv48Bz+pBQUDeXa4iI7ADYaOWF3qctBD/YfIAFa0=");
        assertThat(HexFormat.of().parseHex(DIGEST)).hasSize(32);
    }
}
