/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.adapter.rest;

import ai.kumbuka.documents.adapter.payload.AttachmentForm;
import ai.kumbuka.documents.domain.RasterFormat;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileAttribute;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Set;

/**
 * The bytes of an upload, read from the body of the request into a
 * temporary file of the service, readable and writable by its own user alone,
 * and never whole into its memory: each block
 * as it arrives is written to the file and added to the SHA-256, and the first
 * bytes are kept for the signature of a raster format. Beyond the bound
 * nothing more is written; the rest of the body is read and dropped, so that
 * the refusal reaches a caller still sending, and the spooled answer says that
 * the body exceeded the bound. The HTTP layer bounds what it reads at all
 * ({@code quarkus.http.limits.max-body-size}).
 *
 * <p>The file is the caller's to delete, in every exit, once the spooled
 * answer is in its hands; where reading the body fails, the file is deleted
 * here before the failure leaves.
 */
final class Spool {

    private static final int BLOCK = 64 * 1024;

    /** The file is the service's alone: read and written by its own user, by no other. */
    private static final FileAttribute<Set<PosixFilePermission>> OWNER_ONLY =
        PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------"));

    private Spool() {
    }

    /** Spools {@code body} into a fresh temporary file, writing at most {@code bound} bytes. */
    static AttachmentForm.Spooled read(InputStream body, long bound) throws IOException {
        Path file = Files.createTempFile("documents-attachment-", ".part", OWNER_ONLY);
        boolean spooled = false;
        try {
            AttachmentForm.Spooled answer = into(file, body, bound);
            spooled = true;
            return answer;
        } finally {
            if (!spooled) {
                Files.deleteIfExists(file);
            }
        }
    }

    private static AttachmentForm.Spooled into(Path file, InputStream body, long bound) throws IOException {
        MessageDigest digest = sha256();
        byte[] head = new byte[RasterFormat.HEAD];
        int headLength = 0;
        long size = 0;
        boolean oversize = false;
        byte[] block = new byte[BLOCK];
        try (OutputStream out = Files.newOutputStream(file)) {
            for (int read = body.read(block); read >= 0; read = body.read(block)) {
                if (oversize || size + read > bound) {
                    oversize = true;
                    continue;
                }
                out.write(block, 0, read);
                digest.update(block, 0, read);
                int kept = Math.min(read, head.length - headLength);
                System.arraycopy(block, 0, head, headLength, kept);
                headLength += kept;
                size += read;
            }
        }
        return new AttachmentForm.Spooled(file, size, HexFormat.of().formatHex(digest.digest()),
            Arrays.copyOf(head, headLength), oversize);
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException absent) {
            throw new IllegalStateException("the runtime offers no SHA-256, which every Java runtime must", absent);
        }
    }
}
