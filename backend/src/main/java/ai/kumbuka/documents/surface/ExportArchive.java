/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.surface;

import ai.kumbuka.documents.domain.ExportUnit;
import org.jspecify.annotations.Nullable;

import java.io.BufferedOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileAttribute;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * The archive of one export job as it is written (REA-0001 S13): ZIP parts of
 * units, each unit a document in the canonical form of RFC 8785
 * ({@link CanonicalJson}), and the manifest that names them.
 *
 * <p><strong>A part</strong> is written into a temporary file of its own and
 * hashed with SHA-256 on the way. It is closed as soon as the units written
 * into it reach the threshold in bytes before compression, 64 MiB in the
 * service ({@link #PART_MAXIMUM}); a unit is never split, so a part may end
 * above the threshold by its last unit. The parts are numbered from 1,
 * {@code part-<n>.zip}; the entry of a unit is {@code <folder>/<slug>.json},
 * and every entry carries the one time the archive was begun, not the time it
 * was written. A part that fails to close deletes its file. At most one unit
 * is held in memory, as its canonical bytes, while it is written.
 *
 * <p><strong>The manifest</strong> is canonical JSON as well:
 * {@code format} ({@value #FORMAT}), {@code scope} (its name), {@code job},
 * {@code filter} (as the start was sent it, absent without one),
 * {@code trash_included}, {@code created_at} (of the job), {@code finished_at}
 * (of the archive), and {@code parts}, each with its {@code name}, its
 * {@code size} in bytes, its {@code sha256} and its {@code units}, each with
 * the {@code address} of its document, its {@code entry} and the
 * {@code sha256} of its canonical bytes. It carries no sum and no number of
 * documents, sections or parts. An archive without a unit has a manifest
 * without a part.
 *
 * <p>The temporary file of a part is the caller's to delete once the part is
 * closed and stored; the file of a part still open is deleted by
 * {@link #discard}, which the caller calls in every exit.
 */
final class ExportArchive {

    /** The bytes of units before compression at which a part is closed: 64 MiB (REA-0001 A4, provisional). */
    static final long PART_MAXIMUM = 64L * 1024 * 1024;

    /** The format the manifest names. */
    static final String FORMAT = "kumbuka-documents-export/1";

    /** The name of the manifest in the archive, stored last. */
    static final String MANIFEST_NAME = "manifest.json";

    /** The permissions of a temporary file of the run: its owner reads and writes it, nobody else. */
    private static final FileAttribute<Set<PosixFilePermission>> OWNER_ONLY =
        PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------"));

    private final long threshold;
    private final FileTime begun;
    private int parts;
    private @Nullable Writing open;

    /**
     * An archive whose parts close at {@code threshold} bytes of units before
     * compression, its entries carrying the time {@code begun}.
     */
    ExportArchive(long threshold, Instant begun) {
        if (threshold < 1) {
            throw new IllegalArgumentException("a part closes at a positive number of bytes");
        }
        this.threshold = threshold;
        this.begun = FileTime.from(begun);
    }

    /**
     * Writes {@code unit} into the part that is open, a new one where none
     * is; answers that part, closed, where its units have reached the
     * threshold with this one, and nothing otherwise.
     */
    Optional<Part> add(ExportUnit unit) throws IOException {
        byte[] bytes = canonical(unit);
        Writing writing = open;
        if (writing == null) {
            writing = begin();
        }
        writing.write(unit, bytes, begun);
        if (writing.units < threshold) {
            return Optional.empty();
        }
        open = null;
        return Optional.of(writing.close());
    }

    /** Closes the part that is open and answers it; nothing where no part is open. */
    Optional<Part> finish() throws IOException {
        if (open == null) {
            return Optional.empty();
        }
        Writing writing = open;
        open = null;
        return Optional.of(writing.close());
    }

    /** Closes the part that is open, where one is, and deletes its file. */
    void discard() throws IOException {
        if (open == null) {
            return;
        }
        Writing writing = open;
        open = null;
        try {
            writing.zip.close();
        } finally {
            Files.deleteIfExists(writing.file);
        }
    }

    private Writing begin() throws IOException {
        parts++;
        Path file = temporary(".zip");
        Writing writing;
        try {
            writing = new Writing("part-" + parts + ".zip", file);
        } catch (IOException unopened) {
            Files.deleteIfExists(file);
            throw unopened;
        }
        open = writing;
        return writing;
    }

    /**
     * A new temporary file of the run, {@code kumbuka-export-*}, that its
     * owner alone reads and writes: it holds content of a scope.
     */
    static Path temporary(String suffix) throws IOException {
        return Files.createTempFile("kumbuka-export-", suffix, OWNER_ONLY);
    }

    /** The canonical bytes of {@code unit}, in UTF-8: what its entry holds. */
    static byte[] canonical(ExportUnit unit) {
        return CanonicalJson.write(unit.content()).getBytes(StandardCharsets.UTF_8);
    }

    /**
     * The canonical bytes of the manifest of the archive of the job
     * {@code job} of the scope named {@code scope}, with the parts
     * {@code parts} in their order.
     *
     * @param scope         the name of the scope
     * @param job           the job
     * @param filter        the filter as the start was sent it; empty without one
     * @param trashIncluded whether the filter takes documents in the trash
     * @param createdAt     when the job was started
     * @param finishedAt    when the archive was finished
     * @param parts         the parts, in their order
     */
    static byte[] manifest(String scope, UUID job, Optional<String> filter, boolean trashIncluded,
                           Instant createdAt, Instant finishedAt, List<Part> parts) {
        Map<String, Object> manifest = new LinkedHashMap<>();
        manifest.put("format", FORMAT);
        manifest.put("scope", scope);
        manifest.put("job", job.toString());
        filter.ifPresent(text -> manifest.put("filter", text));
        manifest.put("trash_included", trashIncluded);
        manifest.put("created_at", micros(createdAt));
        manifest.put("finished_at", micros(finishedAt));
        List<Object> listed = new ArrayList<>();
        for (Part part : parts) {
            Map<String, Object> member = new LinkedHashMap<>();
            member.put("name", part.name());
            member.put("size", part.size());
            member.put("sha256", part.sha256());
            member.put("units", part.units().stream().map(unit -> {
                Map<String, Object> entry = new LinkedHashMap<>();
                entry.put("address", unit.address());
                entry.put("entry", unit.entry());
                entry.put("sha256", unit.sha256());
                return entry;
            }).toList());
            listed.add(member);
        }
        manifest.put("parts", listed);
        return CanonicalJson.write(manifest).getBytes(StandardCharsets.UTF_8);
    }

    /** The SHA-256 of {@code bytes}, 64 lower-case hexadecimal digits. */
    static String sha256(byte[] bytes) {
        return HexFormat.of().formatHex(digest().digest(bytes));
    }

    private static String micros(Instant at) {
        return at.truncatedTo(ChronoUnit.MICROS).toString();
    }

    private static MessageDigest digest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException absent) {
            throw new IllegalStateException("every Java runtime carries SHA-256", absent);
        }
    }

    /**
     * A closed part of the archive.
     *
     * @param name   {@code part-<n>.zip}
     * @param file   the temporary file that holds it
     * @param size   its bytes
     * @param sha256 the SHA-256 of its bytes, 64 lower-case hexadecimal digits
     * @param units  its units, in the order they were written
     */
    record Part(String name, Path file, long size, String sha256, List<Unit> units) {

        Part {
            units = List.copyOf(units);
        }
    }

    /**
     * A unit as the manifest names it.
     *
     * @param address the complete address of its document
     * @param entry   its entry in the part
     * @param sha256  the SHA-256 of its canonical bytes
     */
    record Unit(String address, String entry, String sha256) {
    }

    /** The part being written: its file, its digest on the way, its units and their bytes before compression. */
    private static final class Writing {

        private final String name;
        private final Path file;
        private final DigestOutputStream hashed;
        private final ZipOutputStream zip;
        private final List<Unit> written = new ArrayList<>();
        private long units;

        Writing(String name, Path file) throws IOException {
            this.name = name;
            this.file = file;
            this.hashed = new DigestOutputStream(new BufferedOutputStream(Files.newOutputStream(file)), digest());
            this.zip = new ZipOutputStream(hashed, StandardCharsets.UTF_8);
        }

        void write(ExportUnit unit, byte[] bytes, FileTime begun) throws IOException {
            ZipEntry entry = new ZipEntry(unit.entry());
            entry.setLastModifiedTime(begun);
            zip.putNextEntry(entry);
            zip.write(bytes);
            zip.closeEntry();
            written.add(new Unit(unit.address(), unit.entry(), sha256(bytes)));
            units += bytes.length;
        }

        /** Closes the part and answers it; a part that fails to close deletes its file before it fails. */
        Part close() throws IOException {
            try {
                zip.close();
                return new Part(name, file, Files.size(file),
                    HexFormat.of().formatHex(hashed.getMessageDigest().digest()), written);
            } catch (IOException unclosed) {
                Files.deleteIfExists(file);
                throw unclosed;
            }
        }
    }
}
